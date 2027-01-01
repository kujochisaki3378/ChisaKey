#!/usr/bin/env python3
"""Offline ECDSA P-256 (SHA256withECDSA / ES256) signing & verification tool for ChisaKey manifests.

Zero external pip dependencies (Python 3.10+ standard library only). Produces standard
PKCS#8 private keys, X.509 SubjectPublicKeyInfo (SPKI) public keys, and ASN.1 DER
ECDSA signatures 100% interoperable with Java/Android `Signature.getInstance("SHA256withECDSA")`.

Examples:
  # 1. Generate a local key pair (keep private key OUTSIDE Git!)
  py scripts/sign_manifest.py --keygen D:\\chisakey-secrets

  # 2. Sign docs/latest_version.json (optionally computing APK sha256 & setting version_code)
  py scripts/sign_manifest.py --sign --key D:\\chisakey-secrets\\manifest_signing_key.pem ^
      --manifest docs/latest_version.json --apk app/build/outputs/apk/release/app-release.apk --version-code 24

  # 3. Verify a signed manifest using SPKI Base64 or PEM public key
  py scripts/sign_manifest.py --verify --manifest docs/latest_version.json --pub-b64 <SPKI_BASE64>
"""

from __future__ import annotations

import argparse
import base64
import hashlib
import hmac
import json
import os
import secrets
import sys
from pathlib import Path
from typing import Any

# NIST P-256 (secp256r1 / prime256v1) domain parameters (FIPS 186-4)
_P = 0xFFFFFFFF00000001000000000000000000000000FFFFFFFFFFFFFFFFFFFFFFFF
_A = _P - 3
_B = 0x5AC635D8AA3A93E7B3EBBD55769886BC651D06B0CC53B0F63BCE3C3E27D2604B
_N = 0xFFFFFFFF00000000FFFFFFFFFFFFFFFFBCE6FAADA7179E84F3B9CAC2FC632551
_GX = 0x6B17D1F2E12C4247F8BCE6E563A440F277037D812DEB33A0F4A13945D898C296
_GY = 0x4FE342E2FE1A7F9B8EE7EB4A7C0F9E162BCE33576B315ECECBB6406837BF51F5
_G = (_GX, _GY)

# X.509 SPKI DER prefix for EC public key on prime256v1 (26 bytes before uncompressed 0x04||X||Y)
_SPKI_PREFIX = bytes.fromhex("3059301306072a8648ce3d020106082a8648ce3d030107034200")
_ALG_ID_EC_P256 = bytes.fromhex("301306072a8648ce3d020106082a8648ce3d030107")

EXCLUDED_SIGNATURE_KEYS = frozenset({"signature", "sig_alg"})


# ---------------------------------------------------------------------------
# Elliptic-curve arithmetic on NIST P-256 (pure Python stdlib)
# ---------------------------------------------------------------------------


def _is_on_curve(pt: tuple[int, int] | None) -> bool:
    if pt is None:
        return False
    x, y = pt
    if not (0 <= x < _P and 0 <= y < _P):
        return False
    return (y * y - (x * x * x + _A * x + _B)) % _P == 0


def _point_add(p1: tuple[int, int] | None, p2: tuple[int, int] | None) -> tuple[int, int] | None:
    if p1 is None:
        return p2
    if p2 is None:
        return p1
    x1, y1 = p1
    x2, y2 = p2
    if x1 == x2:
        if (y1 + y2) % _P == 0:
            return None
        lam = ((3 * x1 * x1 + _A) * pow(2 * y1, -1, _P)) % _P
    else:
        lam = ((y2 - y1) * pow(x2 - x1, -1, _P)) % _P
    x3 = (lam * lam - x1 - x2) % _P
    y3 = (lam * (x1 - x3) - y1) % _P
    return (x3, y3)


def _scalar_mult(k: int, point: tuple[int, int]) -> tuple[int, int] | None:
    if k % _N == 0 or point is None:
        return None
    result: tuple[int, int] | None = None
    addend: tuple[int, int] | None = point
    k_rem = k % _N
    while k_rem:
        if k_rem & 1:
            result = _point_add(result, addend)
        addend = _point_add(addend, addend)
        k_rem >>= 1
    return result


# ---------------------------------------------------------------------------
# Minimal ASN.1 DER encoding / decoding (PKCS#8, SEC1, X.509 SPKI, ECDSA-Sig)
# ---------------------------------------------------------------------------


def _der_len(n: int) -> bytes:
    if n < 0x80:
        return bytes([n])
    raw = n.to_bytes((n.bit_length() + 7) // 8, "big")
    return bytes([0x80 | len(raw)]) + raw


def _der_tlv(tag: int, value: bytes) -> bytes:
    return bytes([tag]) + _der_len(len(value)) + value


def _der_int(n: int) -> bytes:
    if n < 0:
        raise ValueError("DER integer must be non-negative")
    if n == 0:
        raw = b"\x00"
    else:
        raw = n.to_bytes((n.bit_length() + 7) // 8, "big")
        if raw[0] & 0x80:
            raw = b"\x00" + raw
    return _der_tlv(0x02, raw)


def _read_der_tlv(buf: bytes, offset: int = 0) -> tuple[int, bytes, int]:
    if offset >= len(buf):
        raise ValueError("Truncated DER structure")
    tag = buf[offset]
    offset += 1
    if offset >= len(buf):
        raise ValueError("Truncated DER length")
    first = buf[offset]
    offset += 1
    if first < 0x80:
        length = first
    else:
        num_bytes = first & 0x7F
        if num_bytes == 0 or offset + num_bytes > len(buf):
            raise ValueError("Invalid DER length encoding")
        length = int.from_bytes(buf[offset : offset + num_bytes], "big")
        offset += num_bytes
    if offset + length > len(buf):
        raise ValueError("DER value exceeds buffer")
    return tag, buf[offset : offset + length], offset + length


def _pem_encode(label: str, der: bytes) -> str:
    b64 = base64.b64encode(der).decode("ascii")
    lines = [b64[i : i + 64] for i in range(0, len(b64), 64)]
    return f"-----BEGIN {label}-----\n" + "\n".join(lines) + f"\n-----END {label}-----\n"


def _pem_decode(pem_text: str) -> tuple[str, bytes]:
    lines = [ln.strip() for ln in pem_text.strip().splitlines() if ln.strip()]
    if len(lines) < 3 or not lines[0].startswith("-----BEGIN ") or not lines[-1].startswith("-----END "):
        raise ValueError("Invalid PEM format")
    label = lines[0][len("-----BEGIN ") : -len("-----")]
    body = "".join(lines[1:-1])
    return label, base64.b64decode(body)


def encode_public_spki_der(pub: tuple[int, int]) -> bytes:
    if not _is_on_curve(pub):
        raise ValueError("Public point is not on NIST P-256")
    x, y = pub
    return _SPKI_PREFIX + b"\x04" + x.to_bytes(32, "big") + y.to_bytes(32, "big")


def decode_public_spki_der(der: bytes) -> tuple[int, int]:
    if len(der) != 91 or not der.startswith(_SPKI_PREFIX) or der[26] != 0x04:
        raise ValueError("Unsupported public key format (expected uncompressed NIST P-256 X.509 SPKI)")
    x = int.from_bytes(der[27:59], "big")
    y = int.from_bytes(der[59:91], "big")
    pt = (x, y)
    if not _is_on_curve(pt):
        raise ValueError("Decoded public key is not on NIST P-256")
    return pt


def encode_private_pkcs8_der(d: int, pub: tuple[int, int]) -> bytes:
    if not (1 <= d < _N):
        raise ValueError("Private scalar out of range")
    uncompressed = b"\x04" + pub[0].to_bytes(32, "big") + pub[1].to_bytes(32, "big")
    pub_bitstring = _der_tlv(0x03, b"\x00" + uncompressed)
    ec_priv = _der_tlv(
        0x30,
        _der_int(1) + _der_tlv(0x04, d.to_bytes(32, "big")) + _der_tlv(0xA1, pub_bitstring),
    )
    return _der_tlv(0x30, _der_int(0) + _ALG_ID_EC_P256 + _der_tlv(0x04, ec_priv))


def decode_private_pem(pem_text: str) -> int:
    label, der = _pem_decode(pem_text)
    if label == "PRIVATE KEY":
        tag, seq, end = _read_der_tlv(der, 0)
        if tag != 0x30 or end != len(der):
            raise ValueError("Invalid PKCS#8 outer SEQUENCE")
        t_ver, _, off = _read_der_tlv(seq, 0)
        if t_ver != 0x02:
            raise ValueError("Invalid PKCS#8 version")
        t_alg, alg_body, off = _read_der_tlv(seq, off)
        if t_alg != 0x30 or _der_tlv(0x30, alg_body) != _ALG_ID_EC_P256:
            raise ValueError("Private key is not EC NIST P-256 (prime256v1)")
        t_oct, inner_ec, _ = _read_der_tlv(seq, off)
        if t_oct != 0x04:
            raise ValueError("Invalid PKCS#8 privateKey OCTET STRING")
        ec_der = inner_ec
    elif label == "EC PRIVATE KEY":
        ec_der = der
    else:
        raise ValueError(f"Unsupported private key PEM label: {label}")

    tag, ec_seq, end = _read_der_tlv(ec_der, 0)
    if tag != 0x30 or end != len(ec_der):
        raise ValueError("Invalid ECPrivateKey SEQUENCE")
    t_ver, _, off = _read_der_tlv(ec_seq, 0)
    if t_ver != 0x02:
        raise ValueError("Invalid ECPrivateKey version")
    t_d, d_bytes, _ = _read_der_tlv(ec_seq, off)
    if t_d != 0x04 or not (1 <= len(d_bytes) <= 32):
        raise ValueError("Invalid ECPrivateKey scalar")
    d = int.from_bytes(d_bytes, "big")
    if not (1 <= d < _N):
        raise ValueError("ECPrivateKey scalar out of range")
    return d


# ---------------------------------------------------------------------------
# RFC 6979 deterministic SHA256withECDSA signing & verification
# ---------------------------------------------------------------------------


def _rfc6979_k(d: int, msg_hash: bytes) -> int:
    qlen = _N.bit_length()
    hlen = hashlib.sha256().digest_size
    bx = d.to_bytes(32, "big") + (int.from_bytes(msg_hash, "big") % _N).to_bytes(32, "big")
    v = b"\x01" * hlen
    k = b"\x00" * hlen
    k = hmac.new(k, v + b"\x00" + bx, hashlib.sha256).digest()
    v = hmac.new(k, v, hashlib.sha256).digest()
    k = hmac.new(k, v + b"\x01" + bx, hashlib.sha256).digest()
    v = hmac.new(k, v, hashlib.sha256).digest()
    while True:
        t = b""
        while len(t) * 8 < qlen:
            v = hmac.new(k, v, hashlib.sha256).digest()
            t += v
        cand = int.from_bytes(t[:32], "big")
        if 1 <= cand < _N:
            return cand
        k = hmac.new(k, v + b"\x00", hashlib.sha256).digest()
        v = hmac.new(k, v, hashlib.sha256).digest()


def sign_es256_der(d: int, payload_bytes: bytes) -> bytes:
    digest = hashlib.sha256(payload_bytes).digest()
    z = int.from_bytes(digest, "big")
    k = _rfc6979_k(d, digest)
    pt = _scalar_mult(k, _G)
    if pt is None:
        raise RuntimeError("Unexpected point at infinity during signing")
    r = pt[0] % _N
    if r == 0:
        raise RuntimeError("Unexpected zero r during signing")
    s = (pow(k, -1, _N) * (z + r * d)) % _N
    if s == 0:
        raise RuntimeError("Unexpected zero s during signing")
    # Canonical low-S normalization
    if s > _N // 2:
        s = _N - s
    return _der_tlv(0x30, _der_int(r) + _der_int(s))


def verify_es256_der(pub: tuple[int, int], payload_bytes: bytes, sig_der: bytes) -> bool:
    if not _is_on_curve(pub):
        return False
    try:
        tag, seq, end = _read_der_tlv(sig_der, 0)
        if tag != 0x30 or end != len(sig_der):
            return False
        t_r, r_bytes, off = _read_der_tlv(seq, 0)
        t_s, s_bytes, off2 = _read_der_tlv(seq, off)
        if t_r != 0x02 or t_s != 0x02 or off2 != len(seq):
            return False
        if not r_bytes or not s_bytes or (r_bytes[0] & 0x80) or (s_bytes[0] & 0x80):
            return False
        r = int.from_bytes(r_bytes, "big")
        s = int.from_bytes(s_bytes, "big")
    except ValueError:
        return False

    if not (1 <= r < _N and 1 <= s < _N):
        return False
    digest = hashlib.sha256(payload_bytes).digest()
    z = int.from_bytes(digest, "big")
    w = pow(s, -1, _N)
    u1 = (z * w) % _N
    u2 = (r * w) % _N
    pt = _point_add(_scalar_mult(u1, _G), _scalar_mult(u2, pub))
    if pt is None:
        return False
    return (pt[0] % _N) == r


# ---------------------------------------------------------------------------
# Manifest canonicalization & CLI commands
# ---------------------------------------------------------------------------


def canonical_manifest_payload(manifest: dict[str, Any]) -> bytes:
    """Builds the canonical UTF-8 JSON bytes signed by ES256.

    - Excludes `signature` and `sig_alg`.
    - Allows only flat top-level scalar fields (str, int, bool, None) so the Android
      client (`AppUpdateChecker.canonicalManifestPayload`) produces byte-identical output.
    - Keys sorted lexicographically, compact separators (`,`, `:`), raw UTF-8 (`ensure_ascii=False`).
    """
    filtered: dict[str, Any] = {}
    for key in sorted(manifest.keys()):
        if key in EXCLUDED_SIGNATURE_KEYS:
            continue
        val = manifest[key]
        if isinstance(val, (dict, list)) or isinstance(val, float):
            raise ValueError(
                f"Manifest field '{key}' has unsupported type {type(val).__name__}; "
                "signed manifests only allow flat string/integer/boolean/null fields."
            )
        filtered[key] = val
    return json.dumps(filtered, ensure_ascii=False, sort_keys=True, separators=(",", ":")).encode("utf-8")


def compute_sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def cmd_keygen(out_dir: Path) -> int:
    out_dir.mkdir(parents=True, exist_ok=True)
    priv_path = out_dir / "manifest_signing_key.pem"
    pub_path = out_dir / "manifest_signing_pub.pem"
    if priv_path.exists():
        print(f"ERROR: refusing to overwrite existing private key: {priv_path}", file=sys.stderr)
        return 1

    d = secrets.randbelow(_N - 1) + 1
    pub = _scalar_mult(d, _G)
    assert pub is not None
    priv_pem = _pem_encode("PRIVATE KEY", encode_private_pkcs8_der(d, pub))
    spki_der = encode_public_spki_der(pub)
    pub_pem = _pem_encode("PUBLIC KEY", spki_der)
    spki_b64 = base64.b64encode(spki_der).decode("ascii")

    priv_path.write_text(priv_pem, encoding="utf-8", newline="\n")
    try:
        os.chmod(priv_path, 0o600)
    except OSError:
        pass
    pub_path.write_text(pub_pem, encoding="utf-8", newline="\n")

    print(f"Generated ECDSA P-256 key pair in: {out_dir}")
    print(f"  Private key (KEEP SECRET, NEVER COMMIT): {priv_path}")
    print(f"  Public key PEM:                          {pub_path}")
    print()
    print("X.509 SPKI Base64 (paste into AppUpdateChecker.MANIFEST_PUBLIC_KEY_SPKI_B64):")
    print(spki_b64)
    return 0


def cmd_sign(key_path: Path, manifest_path: Path, apk_path: Path | None, version_code: int | None) -> int:
    if not key_path.is_file():
        print(f"ERROR: private key not found: {key_path}", file=sys.stderr)
        return 1
    if not manifest_path.is_file():
        print(f"ERROR: manifest not found: {manifest_path}", file=sys.stderr)
        return 1

    d = decode_private_pem(key_path.read_text(encoding="utf-8"))
    pub = _scalar_mult(d, _G)
    assert pub is not None

    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    if not isinstance(manifest, dict):
        print("ERROR: manifest JSON root must be an object", file=sys.stderr)
        return 1

    if version_code is not None:
        if version_code <= 0:
            print("ERROR: --version-code must be a positive integer", file=sys.stderr)
            return 1
        manifest["version_code"] = version_code
    elif "version_code" in manifest:
        if not isinstance(manifest["version_code"], int) or isinstance(manifest["version_code"], bool) or manifest["version_code"] <= 0:
            print("ERROR: existing version_code must be a positive integer", file=sys.stderr)
            return 1

    if apk_path is not None:
        if not apk_path.is_file():
            print(f"ERROR: APK file not found: {apk_path}", file=sys.stderr)
            return 1
        manifest["sha256"] = compute_sha256_file(apk_path)

    payload = canonical_manifest_payload(manifest)
    sig_der = sign_es256_der(d, payload)
    if not verify_es256_der(pub, payload, sig_der):
        print("ERROR: internal self-verification failed after signing", file=sys.stderr)
        return 1

    manifest["sig_alg"] = "ES256"
    manifest["signature"] = base64.b64encode(sig_der).decode("ascii")

    manifest_path.write_text(
        json.dumps(manifest, ensure_ascii=False, indent=2) + "\n",
        encoding="utf-8",
        newline="\n",
    )
    spki_b64 = base64.b64encode(encode_public_spki_der(pub)).decode("ascii")
    print(f"Signed {manifest_path} with ES256 (SHA256withECDSA).")
    if "sha256" in manifest:
        print(f"  sha256:       {manifest['sha256']}")
    if "version_code" in manifest:
        print(f"  version_code: {manifest['version_code']}")
    print(f"  sig_alg:      {manifest['sig_alg']}")
    print(f"  signature:    {manifest['signature'][:32]}... ({len(sig_der)} B DER)")
    print(f"  pub_spki_b64: {spki_b64}")
    print("Self-verification: PASSED")
    return 0


def cmd_verify(manifest_path: Path, pub_b64: str | None, pub_path: Path | None, key_path: Path | None) -> int:
    if not manifest_path.is_file():
        print(f"ERROR: manifest not found: {manifest_path}", file=sys.stderr)
        return 1

    if pub_b64:
        pub = decode_public_spki_der(base64.b64decode(pub_b64.strip()))
    elif pub_path:
        label, der = _pem_decode(pub_path.read_text(encoding="utf-8"))
        if label != "PUBLIC KEY":
            print(f"ERROR: expected PUBLIC KEY PEM, got {label}", file=sys.stderr)
            return 1
        pub = decode_public_spki_der(der)
    elif key_path:
        d = decode_private_pem(key_path.read_text(encoding="utf-8"))
        pub = _scalar_mult(d, _G)
        assert pub is not None
    else:
        print("ERROR: --verify requires one of --pub-b64, --pub, or --key", file=sys.stderr)
        return 1

    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    if not isinstance(manifest, dict):
        print("ERROR: manifest JSON root must be an object", file=sys.stderr)
        return 1

    sig_alg = manifest.get("sig_alg")
    sig_b64 = manifest.get("signature")
    if sig_alg != "ES256":
        print(f"ERROR: invalid or missing sig_alg (expected 'ES256', got {sig_alg!r})", file=sys.stderr)
        return 1
    if not isinstance(sig_b64, str) or not sig_b64.strip():
        print("ERROR: missing signature field", file=sys.stderr)
        return 1

    try:
        sig_der = base64.b64decode(sig_b64.strip(), validate=True)
    except Exception as exc:
        print(f"ERROR: invalid base64 signature: {exc}", file=sys.stderr)
        return 1

    payload = canonical_manifest_payload(manifest)
    if not verify_es256_der(pub, payload, sig_der):
        print("ERROR: ECDSA P-256 signature verification FAILED (manifest tampered or wrong key)", file=sys.stderr)
        return 1

    print(f"VERIFICATION PASSED: {manifest_path} (ES256 / SHA256withECDSA)")
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(description="ChisaKey ECDSA P-256 manifest signing tool")
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument("--keygen", type=Path, metavar="OUT_DIR", help="Generate ECDSA P-256 key pair in OUT_DIR")
    mode.add_argument("--sign", action="store_true", help="Sign a manifest JSON file")
    mode.add_argument("--verify", action="store_true", help="Verify a signed manifest JSON file")

    parser.add_argument("--key", type=Path, help="Path to PKCS#8/SEC1 ECDSA P-256 private key PEM")
    parser.add_argument("--pub", type=Path, help="Path to X.509 SPKI public key PEM (for --verify)")
    parser.add_argument("--pub-b64", type=str, help="X.509 SPKI public key Base64 string (for --verify)")
    parser.add_argument("--manifest", type=Path, help="Path to docs/latest_version.json")
    parser.add_argument("--apk", type=Path, help="Optional APK path to compute sha256 into manifest")
    parser.add_argument("--version-code", type=int, default=None, help="Optional integer version_code to embed")
    args = parser.parse_args()

    if args.keygen is not None:
        return cmd_keygen(args.keygen)
    if args.sign:
        if not args.key or not args.manifest:
            parser.error("--sign requires --key and --manifest")
        return cmd_sign(args.key, args.manifest, args.apk, args.version_code)
    if args.verify:
        if not args.manifest:
            parser.error("--verify requires --manifest")
        return cmd_verify(args.manifest, args.pub_b64, args.pub, args.key)
    return 1


if __name__ == "__main__":
    raise SystemExit(main())
