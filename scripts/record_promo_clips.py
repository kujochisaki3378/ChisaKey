#!/usr/bin/env python3
"""Automated 60fps promo clip recorder for ChisaKey on a connected Android tablet.

Features:
- Supports `--serial` (auto-detects connected ADB device if omitted)
- Dynamically queries real display viewport (`wm size` / `dumpsys window displays` / `wm density`)
- Dynamically locates buttons, switches, chips, and input fields via `uiautomator dump` (no hardcoded blind pixels)
- Purifies status bar via Android SystemUI Demo Mode (12:00, 100% battery, full signal, hidden notification clutter)
- `try/finally` + signal handlers guarantee 100% restoration of SystemUI status bar, `show_touches`, IME & settings
- Executes continuous keystrokes and 60fps ease-in-out / micro-trackpad `motionevent` sequences inside a single
  on-device `adb shell "sh -c '...'"` invocation (65ms key cadence) to eliminate Windows per-process ADB spawn jitter
- Records high-bitrate (`--bit-rate 20000000`) MP4 clips and pulls them into `captures/promo_clips/`:
  1. `clip1_chem_and_radical.mp4` (`show_touches=0`)
  2. `clip2_micro_trackpad.mp4` (`show_touches=1`)
  3. `clip3_theme_switch.mp4` (`show_touches=1`)
  4. `clip4_lexicon_packs.mp4` (`show_touches=1`)
"""

from __future__ import annotations

import argparse
import math
import os
import re
import shutil
import signal
import subprocess
import sys
import tempfile
import time
import xml.etree.ElementTree as ET
from dataclasses import dataclass
from pathlib import Path

PACKAGE = "com.padkeyext"
MAIN_ACTIVITY = f"{PACKAGE}/.ui.MainActivity"
IME_ID = f"{PACKAGE}/.ime.PadKeyImeService"

# Android KeyEvent keycodes for a-z, 0-9, and symbols
KEYCODES: dict[str, str] = {
    **{chr(ord("a") + i): str(29 + i) for i in range(26)},
    **{chr(ord("0") + i): str(7 + i) for i in range(10)},
    "+": "81",   # KEYCODE_PLUS
    "-": "69",   # KEYCODE_MINUS
    "=": "70",   # KEYCODE_EQUALS
    " ": "62",   # KEYCODE_SPACE
    "\n": "66",  # KEYCODE_ENTER
}


@dataclass(frozen=True)
class Bounds:
    x1: int
    y1: int
    x2: int
    y2: int

    @property
    def cx(self) -> int:
        return (self.x1 + self.x2) // 2

    @property
    def cy(self) -> int:
        return (self.y1 + self.y2) // 2

    @property
    def width(self) -> int:
        return max(0, self.x2 - self.x1)

    @property
    def height(self) -> int:
        return max(0, self.y2 - self.y1)


@dataclass(frozen=True)
class UiNode:
    cls: str
    pkg: str
    text: str
    desc: str
    checkable: bool
    checked: bool
    clickable: bool
    bounds: Bounds


def resolve_adb_binary() -> str:
    local_app_data = os.environ.get("LOCALAPPDATA", "")
    sdk_candidates = [
        Path(local_app_data) / "Android" / "Sdk" / "platform-tools" / "adb.exe",
        Path(r"C:\Users\kaoruko\AppData\Local\Android\Sdk\platform-tools\adb.exe"),
    ]
    for candidate in sdk_candidates:
        if candidate.is_file():
            return str(candidate)
    which_adb = shutil.which("adb")
    if which_adb:
        return which_adb
    raise FileNotFoundError("Could not find `adb` in Android SDK platform-tools or PATH.")


class AdbDevice:
    def __init__(self, adb_bin: str, serial: str | None) -> None:
        self.adb_bin = adb_bin
        self.serial = serial or self._detect_serial()

    def _detect_serial(self) -> str:
        res = subprocess.run(
            [self.adb_bin, "devices"],
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
            check=True,
        )
        devices: list[str] = []
        for line in res.stdout.splitlines()[1:]:
            parts = line.strip().split()
            if len(parts) >= 2 and parts[1] == "device":
                devices.append(parts[0])
        if not devices:
            raise RuntimeError("No online ADB device detected. Connect tablet or pass --serial.")
        return devices[0]

    def cmd_prefix(self) -> list[str]:
        return [self.adb_bin, "-s", self.serial]

    def run(self, *args: str, check: bool = True, timeout: float = 30.0) -> subprocess.CompletedProcess[str]:
        return subprocess.run(
            [*self.cmd_prefix(), *args],
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
            check=check,
            timeout=timeout,
        )

    def shell(self, cmd: str, check: bool = True, timeout: float = 30.0) -> str:
        return self.run("shell", cmd, check=check, timeout=timeout).stdout.strip()

    def shell_sh(self, script: str, timeout: float = 60.0) -> str:
        """Execute a compound POSIX sh script inside a single on-device `sh -c '...'` invocation."""
        escaped = script.replace("'", "'\"'\"'")
        return self.shell(f"sh -c '{escaped}'", timeout=timeout)

    def pull(self, remote: str, local: Path) -> None:
        local.parent.mkdir(parents=True, exist_ok=True)
        self.run("pull", remote, str(local), timeout=60.0)

    def get_viewport_and_density(self) -> tuple[int, int, float]:
        disp_out = self.shell("dumpsys window displays")
        m_cur = re.search(r"cur=(\d+)x(\d+)", disp_out)
        if m_cur:
            width, height = int(m_cur.group(1)), int(m_cur.group(2))
        else:
            wm_out = self.shell("wm size")
            m_wm = re.findall(r"(\d+)x(\d+)", wm_out)
            if not m_wm:
                raise RuntimeError(f"Unable to parse screen resolution from: {wm_out}")
            width, height = int(m_wm[-1][0]), int(m_wm[-1][1])

        dens_out = self.shell("wm density")
        m_dens = re.findall(r"(\d+)", dens_out)
        dpi = int(m_dens[-1]) if m_dens else 320
        return width, height, dpi / 160.0

    def get_ime_frame(self) -> Bounds | None:
        out = self.shell("dumpsys window InputMethod", check=False)
        for line in out.splitlines():
            if "Frames:" in line and "frame=" in line:
                m = re.search(r"frame=\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]", line)
                if m:
                    b = Bounds(*map(int, m.groups()))
                    if b.width > 0 and b.height > 0:
                        return b
        return None

    def dump_ui(self, tmp_dir: Path, tag: str = "ui") -> list[UiNode]:
        remote_xml = "/sdcard/chisakey_promo_uidump.xml"
        local_xml = tmp_dir / f"uidump_{tag}.xml"
        for attempt in range(3):
            self.shell(f"uiautomator dump {remote_xml}", check=False)
            self.run("pull", remote_xml, str(local_xml), check=False)
            if local_xml.is_file() and local_xml.stat().st_size > 200:
                try:
                    root = ET.parse(local_xml).getroot()
                    nodes: list[UiNode] = []
                    for elem in root.iter("node"):
                        nums = re.findall(r"-?\d+", elem.attrib.get("bounds", ""))
                        if len(nums) != 4:
                            continue
                        nodes.append(
                            UiNode(
                                cls=elem.attrib.get("class", ""),
                                pkg=elem.attrib.get("package", ""),
                                text=elem.attrib.get("text", ""),
                                desc=elem.attrib.get("content-desc", ""),
                                checkable=elem.attrib.get("checkable") == "true",
                                checked=elem.attrib.get("checked") == "true",
                                clickable=elem.attrib.get("clickable") == "true",
                                bounds=Bounds(*map(int, nums)),
                            )
                        )
                    if nodes:
                        return nodes
                except ET.ParseError:
                    pass
            time.sleep(0.35 * (attempt + 1))
        raise RuntimeError(f"Failed to obtain valid uiautomator dump ({tag})")


class ScreenRecorder:
    """Manages on-device `screenrecord --bit-rate 20000000` with graceful SIGINT MP4 finalization."""

    def __init__(self, dev: AdbDevice, remote_name: str, local_path: Path, bitrate: int = 20_000_000) -> None:
        self.dev = dev
        self.remote_path = f"/sdcard/{remote_name}"
        self.local_path = local_path
        self.bitrate = bitrate
        self.proc: subprocess.Popen[str] | None = None

    def start(self) -> None:
        self.dev.shell(f"rm -f {self.remote_path}", check=False)
        self.proc = subprocess.Popen(
            [
                *self.dev.cmd_prefix(),
                "shell",
                f"screenrecord --bit-rate {self.bitrate} --time-limit 120 {self.remote_path}",
            ],
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            text=True,
        )
        # Allow screenrecord encoder to spin up so the opening action is never clipped
        time.sleep(0.65)

    def stop_and_pull(self) -> Path:
        if self.proc is not None:
            # Send SIGINT on device so screenrecord writes MP4 moov atom cleanly
            self.dev.shell("pkill -SIGINT screenrecord || killall -2 screenrecord", check=False)
            try:
                self.proc.wait(timeout=8.0)
            except subprocess.TimeoutExpired:
                self.proc.terminate()
                self.proc.wait(timeout=3.0)
            self.proc = None

        # Wait briefly for file flush on /sdcard
        for _ in range(12):
            stat_out = self.dev.shell(f"ls -l {self.remote_path}", check=False)
            if stat_out and "No such file" not in stat_out:
                break
            time.sleep(0.15)
        time.sleep(0.35)

        if self.local_path.exists():
            self.local_path.unlink()
        self.dev.pull(self.remote_path, self.local_path)
        self.dev.shell(f"rm -f {self.remote_path}", check=False)

        if not self.local_path.is_file() or self.local_path.stat().st_size < 10_000:
            raise RuntimeError(f"Recorded clip is missing or unexpectedly small: {self.local_path}")
        size_mb = self.local_path.stat().st_size / (1024 * 1024)
        print(f"  [SAVED] {self.local_path.name} ({size_mb:.2f} MB)")
        return self.local_path

    def abort(self) -> None:
        if self.proc is not None:
            self.dev.shell("pkill -SIGINT screenrecord || killall -2 screenrecord", check=False)
            try:
                self.proc.wait(timeout=3.0)
            except subprocess.TimeoutExpired:
                self.proc.kill()
            self.proc = None
        self.dev.shell(f"rm -f {self.remote_path}", check=False)


def find_node(
    nodes: list[UiNode],
    *,
    exact_text: str | None = None,
    contains_text: str | None = None,
    cls_contains: str | None = None,
    min_x: int | None = None,
    max_x: int | None = None,
) -> UiNode | None:
    for n in nodes:
        if exact_text is not None and n.text != exact_text and n.desc != exact_text:
            continue
        if contains_text is not None and contains_text not in n.text and contains_text not in n.desc:
            continue
        if cls_contains is not None and cls_contains not in n.cls:
            continue
        if min_x is not None and n.bounds.cx < min_x:
            continue
        if max_x is not None and n.bounds.cx > max_x:
            continue
        return n
    return None


def build_keystroke_sh(text: str, interval_s: float = 0.065) -> str:
    """Compile a string into an on-device POSIX sh snippet with fixed `interval_s` spacing per key."""
    cmds: list[str] = []
    # Coalesce consecutive keyevent tokens into `for k in ...; do` loops for compact shell commands
    pending_codes: list[str] = []

    def flush_codes() -> None:
        if not pending_codes:
            return
        joined = " ".join(pending_codes)
        cmds.append(f"for k in {joined}; do input keyevent $k; sleep {interval_s:.3f}; done")
        pending_codes.clear()

    for ch in text:
        code = KEYCODES.get(ch.lower()) if ch.isalpha() else KEYCODES.get(ch)
        if code is not None:
            pending_codes.append(code)
        elif ch == ">":
            flush_codes()
            cmds.append(f'input text ">"; sleep {interval_s:.3f}')
        else:
            flush_codes()
            safe_ch = ch.replace('"', '\\"')
            cmds.append(f'input text "{safe_ch}"; sleep {interval_s:.3f}')
    flush_codes()
    return "; ".join(cmds)


def build_smooth_scroll_sh(x: int, y_start: int, y_end: int, steps: int = 34, step_delay_s: float = 0.016) -> str:
    """Build a 60fps sinusoidal ease-in-out `input motionevent` drag with zero fling overshoot."""
    parts = [f"input motionevent DOWN {x} {y_start}", f"sleep {step_delay_s:.3f}"]
    for i in range(1, steps + 1):
        t = i / steps
        eased = 0.5 * (1.0 - math.cos(math.pi * t))
        y = round(y_start + (y_end - y_start) * eased)
        parts.append(f"input motionevent MOVE {x} {y}")
        parts.append(f"sleep {step_delay_s:.3f}")
    # Hold stationary briefly before UP so ScrollView velocity settles to 0 (no uncontrollable fling)
    parts.append("sleep 0.065")
    parts.append(f"input motionevent UP {x} {y_end}")
    return "; ".join(parts)


def enter_demo_mode(dev: AdbDevice) -> None:
    dev.shell_sh(
        "settings put global sysui_demo_allowed 1; "
        "am broadcast -a com.android.systemui.demo -e command enter >/dev/null; "
        "am broadcast -a com.android.systemui.demo -e command clock -e hhmm 1200 >/dev/null; "
        "am broadcast -a com.android.systemui.demo -e command battery -e level 100 -e plugged false >/dev/null; "
        "am broadcast -a com.android.systemui.demo -e command network -e wifi show -e level 4 "
        "-e mobile show -e datatype none -e level 4 >/dev/null; "
        "am broadcast -a com.android.systemui.demo -e command notifications -e visible false >/dev/null; "
        "am broadcast -a com.android.systemui.demo -e command status "
        "-e volume hide -e bluetooth hide -e location hide -e alarm hide "
        "-e sync hide -e tty hide -e eri hide -e mute hide -e speakerphone hide >/dev/null"
    )


def exit_demo_mode(dev: AdbDevice, orig_demo_allowed: str) -> None:
    restore_flag = "1" if orig_demo_allowed.strip() == "1" else "0"
    dev.shell_sh(
        "am broadcast -a com.android.systemui.demo -e command exit >/dev/null 2>&1 || true; "
        f"settings put global sysui_demo_allowed {restore_flag}"
    )


def set_show_touches(dev: AdbDevice, enabled: bool) -> None:
    val = "1" if enabled else "0"
    dev.shell(f"settings put system show_touches {val}")


def ensure_chisakey_active(dev: AdbDevice, tmp_dir: Path) -> None:
    """Ensure ChisaKey is enabled and active; handles Xiaomi HyperOS picker dialog if `ime set` needs UI confirmation."""
    dev.shell(f"ime enable {IME_ID}; ime set {IME_ID}", check=False)
    cur = dev.shell("settings get secure default_input_method", check=False).strip()
    if cur == IME_ID:
        return

    dev.shell(f"am start --activity-clear-task -W -n {MAIN_ACTIVITY} --es extra_start_page home")
    time.sleep(1.0)
    nodes = dev.dump_ui(tmp_dir, "ime_activate")
    btn = find_node(nodes, contains_text="设为默认")
    if btn is not None:
        dev.shell(f"input tap {btn.bounds.cx} {btn.bounds.cy}")
        time.sleep(0.8)
        dlg_nodes = dev.dump_ui(tmp_dir, "ime_picker")
        chisa_opt = find_node(dlg_nodes, contains_text="ChisaKey")
        ok_btn = find_node(dlg_nodes, exact_text="确定")
        if chisa_opt is not None:
            dev.shell(f"input tap {chisa_opt.bounds.cx} {chisa_opt.bounds.cy}")
            time.sleep(0.3)
        if ok_btn is not None:
            dev.shell(f"input tap {ok_btn.bounds.cx} {ok_btn.bounds.cy}")
            time.sleep(0.6)

    cur = dev.shell("settings get secure default_input_method", check=False).strip()
    if cur != IME_ID:
        raise RuntimeError(f"ChisaKey is not active default IME (current={cur!r}).")


def start_settings_page(dev: AdbDevice, page: str, force_stop: bool = False) -> None:
    """Open a ChisaKey settings page. When `-S` force-stops the package, immediately re-select ChisaKey IME."""
    if force_stop:
        dev.shell_sh(
            f"am start -S -W -n {MAIN_ACTIVITY} --es extra_start_page {page} >/dev/null; "
            f"ime enable {IME_ID} >/dev/null 2>&1; "
            f"ime set {IME_ID} >/dev/null 2>&1"
        )
    else:
        dev.shell_sh(
            f"ime set {IME_ID} >/dev/null 2>&1; "
            f"am start --activity-clear-task -W -n {MAIN_ACTIVITY} --es extra_start_page {page} >/dev/null"
        )
    time.sleep(1.1)


def set_force_soft_keyboard_switch(dev: AdbDevice, tmp_dir: Path, desired: bool) -> bool:
    """Navigate to `hardware` page, locate '始终使用软键盘（忽略物理键盘检测）' via uiautomator, and set switch state.
    Returns the previous checked boolean so `finally` can restore it.
    """
    start_settings_page(dev, "hardware", force_stop=False)
    nodes = dev.dump_ui(tmp_dir, "hw_switch")
    label = find_node(nodes, contains_text="始终使用软键盘")
    if label is None:
        # Scroll slightly down if needed
        w, h, _ = dev.get_viewport_and_density()
        dev.shell_sh(build_smooth_scroll_sh(int(w * 0.62), int(h * 0.72), int(h * 0.38), steps=20))
        time.sleep(0.5)
        nodes = dev.dump_ui(tmp_dir, "hw_switch_scrolled")
        label = find_node(nodes, contains_text="始终使用软键盘")
    if label is None:
        raise RuntimeError("Could not locate '始终使用软键盘' label on hardware page via uiautomator.")

    switch_candidates = [
        n for n in nodes
        if n.checkable and n.bounds.cx > label.bounds.x2 and abs(n.bounds.cy - label.bounds.cy) < 140
    ]
    if not switch_candidates:
        raise RuntimeError("Could not locate checkable Switch next to '始终使用软键盘'.")
    sw = min(switch_candidates, key=lambda n: abs(n.bounds.cy - label.bounds.cy))
    prev_checked = sw.checked
    if prev_checked != desired:
        dev.shell(f"input tap {sw.bounds.cx} {sw.bounds.cy}")
        time.sleep(0.45)
    return prev_checked


def prepare_clean_multiline_sandbox(
    dev: AdbDevice, tmp_dir: Path, w: int, h: int, verify_chinese: bool = True
) -> Bounds:
    """Open Home page fresh (sandboxText == ''), reveal & focus the clean multiline sandbox EditText,
    and scroll the content column after the soft keyboard opens so all lines sit clearly above the IME.
    """
    start_settings_page(dev, "home", force_stop=False)
    right_cx = int(w * 0.62)

    # Scroll down to bottom of Home until '打开试打验证输入框' or '在这里试打验证手感' is visible
    nodes: list[UiNode] = []
    for attempt in range(4):
        dev.shell(f"input swipe {right_cx} {int(h * 0.82)} {right_cx} {int(h * 0.18)} 260")
        time.sleep(0.55)
        nodes = dev.dump_ui(tmp_dir, f"home_sandbox_btn_{attempt}")
        open_btn = find_node(nodes, contains_text="打开试打验证输入框")
        existing_box = find_node(nodes, contains_text="在这里试打验证手感")
        if open_btn is not None:
            dev.shell(f"input tap {open_btn.bounds.cx} {open_btn.bounds.cy}")
            time.sleep(0.55)
            nodes = dev.dump_ui(tmp_dir, "home_sandbox_opened")
            break
        if existing_box is not None:
            break

    edit_nodes = [n for n in nodes if "EditText" in n.cls and n.bounds.cx > int(w * 0.20)]
    if not edit_nodes:
        raise RuntimeError("Could not find sandbox EditText on Home page via uiautomator.")
    sandbox = max(edit_nodes, key=lambda n: n.bounds.cy)
    dev.shell(f"input tap {sandbox.bounds.cx} {sandbox.bounds.cy}")
    time.sleep(0.95)

    # After soft keyboard opens (`adjustResize`), scroll the right pane up so the multiline EditText
    # has generous vertical room above the keyboard for 3+ lines without clipping!
    ime_frame = dev.get_ime_frame()
    visible_bottom = ime_frame.y1 if (ime_frame and ime_frame.y1 > 300) else int(h * 0.62)
    dev.shell(
        f"input swipe {right_cx} {int(visible_bottom * 0.82)} {right_cx} {int(visible_bottom * 0.25)} 260"
    )
    time.sleep(0.55)

    nodes_after = dev.dump_ui(tmp_dir, "home_sandbox_focused")
    edit_after = [n for n in nodes_after if "EditText" in n.cls and n.bounds.cx > int(w * 0.20)]
    if not edit_after:
        raise RuntimeError("Lost sandbox EditText after scrolling above IME.")
    sandbox = max(edit_after, key=lambda n: n.bounds.cy)
    dev.shell(f"input tap {sandbox.bounds.cx} {sandbox.bounds.cy}")
    time.sleep(0.45)

    if verify_chinese:
        # Probe `v`: in Chinese V-mode it stays in composing bar; in English mode it commits `'v'` into EditText
        dev.shell_sh("input keyevent 111; sleep 0.08; input keyevent 50; sleep 0.20")
        probe_nodes = dev.dump_ui(tmp_dir, "home_lang_probe")
        probe_edits = [n for n in probe_nodes if "EditText" in n.cls and n.bounds.cx > int(w * 0.20)]
        probe_text = max(probe_edits, key=lambda n: n.bounds.cy).text if probe_edits else ""
        if probe_text.strip().lower() == "v":
            # Tap '中/EN' or delete 'v' and reopen fresh Home after toggling
            dev.shell("input keyevent 67")
            ime_f = dev.get_ime_frame()
            if ime_f:
                # Tap '中/EN' key on bottom-right of soft keyboard or reload
                lang_x = ime_f.x2 - round(76.0 * (w / 1219.2))
                lang_y = ime_f.y2 - round(34.0 * (w / 1219.2))
                dev.shell(f"input tap {lang_x} {lang_y}")
                time.sleep(0.3)
        else:
            dev.shell("input keyevent 111")
        time.sleep(0.25)
    return sandbox


def resolve_radical_target_keycode(dev: AdbDevice, tmp_dir: Path, w: int, h: int) -> int:
    """Dynamically determine which candidate slot keycode (KEYCODE_1..5 = 8..12) commits 林/淋/霖 for `umuvlin`."""
    prepare_clean_multiline_sandbox(dev, tmp_dir, w, h, verify_chinese=True)
    seq_rad = build_keystroke_sh("umuvlin", interval_s=0.040)
    for keycode in (8, 9, 10, 11, 12):
        dev.shell_sh(f"input keyevent 111; sleep 0.08; {seq_rad}; sleep 0.30; input keyevent {keycode}; sleep 0.15")
        nodes = dev.dump_ui(tmp_dir, f"rad_slot_{keycode}")
        edits = [n for n in nodes if "EditText" in n.cls and n.bounds.cx > int(w * 0.20)]
        val = (max(edits, key=lambda n: n.bounds.cy).text if edits else "").strip()
        last_ch = val[-1:] if val else ""
        if last_ch in ("林", "淋", "霖"):
            return keycode
    return 8


def record_clip1_chem_and_radical(dev: AdbDevice, tmp_dir: Path, out_dir: Path, w: int, h: int) -> Path:
    print("\n[1/4] Recording clip1_chem_and_radical.mp4 (show_touches=0)...")
    set_show_touches(dev, False)
    rad_pick_keycode = resolve_radical_target_keycode(dev, tmp_dir, w, h)
    print(f"  [CALIB] umuvlin target candidate keycode={rad_pick_keycode}")
    # Re-open Home fresh so sandbox EditText starts 100% empty!
    prepare_clean_multiline_sandbox(dev, tmp_dir, w, h, verify_chinese=False)

    # Single on-device shell script (65ms per key):
    # 1) vc2h2+o2->2h2o -> Space (`2H₂ + O₂ ⟶ 2H₂O`)
    # 2) Enter -> vcso42- -> Space (`SO₄²⁻`)
    # 3) Enter -> umuvlin -> pause to showcase 「林 / 淋 / 霖」 -> select candidate (`林`/`淋`/`霖`)
    seq_eq = build_keystroke_sh("vc2h2+o2->2h2o", interval_s=0.065)
    seq_ion = build_keystroke_sh("vcso42-", interval_s=0.065)
    seq_rad = build_keystroke_sh("umuvlin", interval_s=0.065)

    full_script = (
        f"{seq_eq}; "
        "sleep 0.55; input keyevent 62; sleep 0.35; input keyevent 66; sleep 0.30; "
        f"{seq_ion}; "
        "sleep 0.55; input keyevent 62; sleep 0.35; input keyevent 66; sleep 0.30; "
        f"{seq_rad}; "
        f"sleep 0.95; input keyevent {rad_pick_keycode}"
    )

    rec = ScreenRecorder(dev, "chisakey_clip1.mp4", out_dir / "clip1_chem_and_radical.mp4")
    try:
        rec.start()
        dev.shell_sh(full_script, timeout=45.0)
        time.sleep(1.0)
        out_path = rec.stop_and_pull()
    except Exception:
        rec.abort()
        raise

    # Verify committed text via uiautomator dump
    nodes = dev.dump_ui(tmp_dir, "clip1_verify")
    edits = [n for n in nodes if "EditText" in n.cls and n.bounds.cx > int(w * 0.20)]
    committed = max(edits, key=lambda n: n.bounds.cy).text if edits else ""
    print(f"  [VERIFIED] EditText content: {committed!r}")
    if "2H₂" not in committed or "SO₄²⁻" not in committed or not any(c in committed for c in ("林", "淋", "霖")):
        raise RuntimeError(f"Clip 1 verification failed; unexpected EditText text: {committed!r}")
    return out_path


def compute_micro_trackpad_geometry(dev: AdbDevice, w: int, h: int, density: float) -> tuple[int, int, int]:
    """Derive exact live `CandidateMicroTrackpad` scrub coordinates from `dumpsys window InputMethod` + `wm density`.

    Layout contract (see `ImeSoftKeyboard.kt` & `ImeSoftTopBarAndBars.kt` & `ImeSoftCandidateMicroTrackpad.kt`):
    - `SoftTopBar` sits at top of `InputMethod` window (`6.dp` top padding, `38.dp` bar height -> center `imeTop + 25.dp`).
    - On the right edge (default right-side trackpad): `10.dp` outer margin + `~38.dp` expand pill (`⌄`) + `5.dp` gap
      + `156.dp` `CandidateMicroTrackpad`.
    - Inside `CandidateMicroTrackpad`: left `22.dp` is `‹` scroll zone, right `22.dp + 28.dp = 50.dp` is `›` + `✕`,
      center `[xLeft + 23.dp .. xRight - 53.dp]` is the continuous scrub-and-release-to-commit zone (`activeZone == 0`).
    """
    ime_frame = dev.get_ime_frame()
    if ime_frame is None or ime_frame.height < int(150 * density):
        raise RuntimeError(f"Split soft keyboard window is not visible (InputMethod frame={ime_frame}).")

    ime_right = ime_frame.x2 if ime_frame.x2 > 0 else w
    trackpad_y = round(ime_frame.y1 + 25.0 * density)
    trackpad_right = ime_right - round((10.0 + 43.0 + 5.0) * density)
    trackpad_left = trackpad_right - round(156.0 * density)

    scrub_x_start = trackpad_left + round(25.0 * density)
    scrub_x_end = trackpad_right - round(58.0 * density)
    if scrub_x_end <= scrub_x_start + 30:
        raise RuntimeError(f"Invalid micro-trackpad scrub range: [{scrub_x_start}, {scrub_x_end}]")
    return trackpad_y, scrub_x_start, scrub_x_end


def record_clip2_micro_trackpad(dev: AdbDevice, tmp_dir: Path, out_dir: Path, w: int, h: int, density: float) -> Path:
    print("\n[2/4] Recording clip2_micro_trackpad.mp4 (show_touches=1)...")
    set_show_touches(dev, True)
    prepare_clean_multiline_sandbox(dev, tmp_dir, w, h)

    trackpad_y, x_start, x_end = compute_micro_trackpad_geometry(dev, w, h, density)
    print(f"  [GEOM] Micro-trackpad scrub zone: x=[{x_start}..{x_end}], y={trackpad_y}")

    # Long pinyin sentence showcasing tablet split keyboard + right-side micro-trackpad
    seq_pinyin = build_keystroke_sh("pingbanfentidazichaojishufu", interval_s=0.065)

    # Smooth `input motionevent` gesture on the right-side CandidateMicroTrackpad:
    # DOWN -> 22 smooth MOVE steps right (sweeping across visible candidates 1 -> 2 -> 3 -> 4 -> 5)
    # -> short pause (0.45s) -> 18 smooth MOVE steps fine-tuning back left to candidate #1 -> short pause -> UP commit!
    gesture_parts = [
        f"input motionevent DOWN {x_start} {trackpad_y}",
        "sleep 0.120",
    ]
    forward_steps = 22
    for i in range(1, forward_steps + 1):
        t = i / forward_steps
        eased = 0.5 * (1.0 - math.cos(math.pi * t))
        x = round(x_start + (x_end - x_start) * eased)
        gesture_parts.append(f"input motionevent MOVE {x} {trackpad_y}")
        gesture_parts.append("sleep 0.028")

    # Short pause while holding finger down so viewer sees hovered candidate + touch indicator
    gesture_parts.append("sleep 0.480")

    # Fine-tune step-back to candidate #1 (`今晚的月色真美`)
    x_commit = x_start
    back_steps = 16
    for i in range(1, back_steps + 1):
        t = i / back_steps
        eased = 0.5 * (1.0 - math.cos(math.pi * t))
        x = round(x_end + (x_commit - x_end) * eased)
        gesture_parts.append(f"input motionevent MOVE {x} {trackpad_y}")
        gesture_parts.append("sleep 0.030")

    gesture_parts.append("sleep 0.350")
    gesture_parts.append(f"input motionevent UP {x_commit} {trackpad_y}")
    gesture_sh = "; ".join(gesture_parts)

    full_script = f"{seq_pinyin}; sleep 0.45; {gesture_sh}"

    rec = ScreenRecorder(dev, "chisakey_clip2.mp4", out_dir / "clip2_micro_trackpad.mp4")
    try:
        rec.start()
        dev.shell_sh(full_script, timeout=45.0)
        time.sleep(0.95)
        out_path = rec.stop_and_pull()
    except Exception:
        rec.abort()
        raise

    nodes = dev.dump_ui(tmp_dir, "clip2_verify")
    edits = [n for n in nodes if "EditText" in n.cls and n.bounds.cx > int(w * 0.20)]
    committed = max(edits, key=lambda n: n.bounds.cy).text if edits else ""
    print(f"  [VERIFIED] Micro-trackpad committed text: {committed!r}")
    if not committed.strip() or committed.strip().isascii():
        raise RuntimeError(f"Clip 2 verification failed; micro-trackpad did not commit Chinese candidate: {committed!r}")
    return out_path


def record_clip3_theme_switch(dev: AdbDevice, tmp_dir: Path, out_dir: Path, w: int, h: int) -> Path:
    print("\n[3/4] Recording clip3_theme_switch.mp4 (show_touches=1)...")
    set_show_touches(dev, True)

    # Launch Appearance page via exact required command (`am start -S ... --es extra_start_page appearance`)
    start_settings_page(dev, "appearance", force_stop=True)
    nodes = dev.dump_ui(tmp_dir, "clip3_appearance")

    # Verify Part 1 fix: bottom-left update card (`检查更新 ›`) is fully visible & uncompressed!
    update_card = find_node(nodes, contains_text="检查更新", max_x=int(w * 0.35))
    if update_card is None or update_card.bounds.y2 > h or update_card.bounds.height < 20:
        raise RuntimeError(f"Sidebar bottom update card check failed on appearance page: {update_card}")
    print(
        f"  [VERIFIED] Sidebar bottom update card fully visible: "
        f"text={update_card.text!r}, bounds=[{update_card.bounds.x1},{update_card.bounds.y1}]"
        f"[{update_card.bounds.x2},{update_card.bounds.y2}] within {w}x{h}"
    )

    theme_sequence = ["千纱炭灰", "千纱柔粉", "深海蓝", "极夜黑", "云雾白"]
    theme_coords: list[tuple[str, int, int]] = []
    for name in theme_sequence:
        node = find_node(nodes, exact_text=name, min_x=int(w * 0.20))
        if node is None:
            node = find_node(nodes, contains_text=name, min_x=int(w * 0.20))
        if node is None:
            raise RuntimeError(f"Could not locate theme chip {name!r} on appearance page via uiautomator.")
        theme_coords.append((name, node.bounds.cx, node.bounds.cy))

    # Pre-select '暖纸米' (or '跟随系统') before recording starts so the very first beat ('千纱炭灰') visibly changes color!
    pre_node = find_node(nodes, exact_text="暖纸米", min_x=int(w * 0.20)) or find_node(
        nodes, exact_text="跟随系统", min_x=int(w * 0.20)
    )
    if pre_node is not None:
        dev.shell(f"input tap {pre_node.bounds.cx} {pre_node.bounds.cy}")
        time.sleep(0.45)

    # Build strict 1.0-second fixed-beat tap sequence on device clock
    beat_cmds: list[str] = ["sleep 0.35"]
    for idx, (name, cx, cy) in enumerate(theme_coords):
        print(f"  [BEAT {idx + 1}] {name} -> ({cx}, {cy})")
        beat_cmds.append(f"input tap {cx} {cy}")
        beat_cmds.append("sleep 1.000")
    beat_cmds.append("sleep 0.25")
    beat_script = "; ".join(beat_cmds)

    rec = ScreenRecorder(dev, "chisakey_clip3.mp4", out_dir / "clip3_theme_switch.mp4")
    try:
        rec.start()
        dev.shell_sh(beat_script, timeout=30.0)
        out_path = rec.stop_and_pull()
    except Exception:
        rec.abort()
        raise

    # Restore default signature theme '千纱炭灰' cleanly after clip3
    chisa_dark = theme_coords[0]
    dev.shell(f"input tap {chisa_dark[1]} {chisa_dark[2]}")
    time.sleep(0.3)
    return out_path


def calibrate_scroll_for_target(
    dev: AdbDevice,
    tmp_dir: Path,
    page: str,
    target_text: str,
    w: int,
    h: int,
    desired_top_ratio: float = 0.16,
) -> list[tuple[int, int]]:
    """Dynamically calibrate 1 or 2 smooth scroll gestures via `uiautomator dump` so `target_text`
    lands cleanly in the upper-center viewport on any tablet screen size.
    """
    start_settings_page(dev, page, force_stop=True)
    scroll_x = int(w * 0.62)
    y_from = int(h * 0.80)
    gestures: list[tuple[int, int]] = []

    for step_idx in range(3):
        nodes = dev.dump_ui(tmp_dir, f"calib_{page}_{step_idx}")
        hit = find_node(nodes, contains_text=target_text, min_x=int(w * 0.20))
        desired_y = int(h * desired_top_ratio)
        if hit is not None:
            delta = hit.bounds.y1 - desired_y
            if delta <= int(h * 0.08):
                break
            drag = min(delta, int(h * 0.60))
            y_to = max(int(h * 0.16), y_from - drag)
            gestures.append((y_from, y_to))
            dev.shell_sh(build_smooth_scroll_sh(scroll_x, y_from, y_to, steps=28))
            time.sleep(0.5)
            break
        else:
            y_to = int(h * 0.20)
            gestures.append((y_from, y_to))
            dev.shell_sh(build_smooth_scroll_sh(scroll_x, y_from, y_to, steps=30))
            time.sleep(0.55)

    return gestures


def record_clip4_lexicon_packs(dev: AdbDevice, tmp_dir: Path, out_dir: Path, w: int, h: int) -> Path:
    print("\n[4/4] Recording clip4_lexicon_packs.mp4 (show_touches=1)...")
    set_show_touches(dev, True)
    scroll_x = int(w * 0.62)

    # Pre-calibrate exact scroll gestures via uiautomator dump for both `lexicon` and `symbols`!
    lex_gestures = calibrate_scroll_for_target(
        dev, tmp_dir, "lexicon", "高阶语言模型", w, h, desired_top_ratio=0.15
    )
    if not lex_gestures:
        lex_gestures = [(int(h * 0.72), int(h * 0.42))]

    sym_gestures = calibrate_scroll_for_target(
        dev, tmp_dir, "symbols", "Emoji 与符号扩展包", w, h, desired_top_ratio=0.14
    )
    if not sym_gestures:
        sym_gestures = [(int(h * 0.80), int(h * 0.20))]

    print(f"  [CALIB] lexicon scroll gestures={lex_gestures}, symbols scroll gestures={sym_gestures}")

    # Reset cleanly to `lexicon` top before starting recording
    start_settings_page(dev, "lexicon", force_stop=True)

    lex_scroll_sh = "; sleep 0.18; ".join(
        build_smooth_scroll_sh(scroll_x, y0, y1, steps=34, step_delay_s=0.016) for y0, y1 in lex_gestures
    )
    sym_scroll_sh = "; sleep 0.20; ".join(
        build_smooth_scroll_sh(scroll_x, y0, y1, steps=36, step_delay_s=0.016) for y0, y1 in sym_gestures
    )

    rec = ScreenRecorder(dev, "chisakey_clip4.mp4", out_dir / "clip4_lexicon_packs.mp4")
    try:
        rec.start()
        # Segment A: `--es extra_start_page lexicon` -> smooth scroll showcasing 60M / 130M high-order LM
        dev.shell_sh(f"sleep 0.55; {lex_scroll_sh}; sleep 1.55", timeout=30.0)

        # Segment B: `--es extra_start_page symbols` -> smooth scroll showcasing 4 proxy-free symbol/emoji packs
        dev.shell_sh(
            f"am start -S -W -n {MAIN_ACTIVITY} --es extra_start_page symbols >/dev/null; "
            f"ime set {IME_ID} >/dev/null 2>&1; "
            f"sleep 0.85; {sym_scroll_sh}; sleep 1.75",
            timeout=40.0,
        )
        out_path = rec.stop_and_pull()
    except Exception:
        rec.abort()
        raise

    nodes = dev.dump_ui(tmp_dir, "clip4_verify")
    pack_header = find_node(nodes, contains_text="Emoji 与符号扩展包")
    if pack_header is None:
        raise RuntimeError("Clip 4 verification failed: 'Emoji 与符号扩展包' card not visible at end of clip4.")
    print(f"  [VERIFIED] Symbol extension packs card centered at y={pack_header.bounds.y1}..{pack_header.bounds.y2}")
    return out_path


def main() -> int:
    repo_root = Path(__file__).resolve().parent.parent
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", type=str, default=None, help="Target ADB device serial (e.g. a9c5ce15)")
    parser.add_argument(
        "--out-dir",
        type=Path,
        default=repo_root / "captures" / "promo_clips",
        help="Output directory for recorded MP4 clips",
    )
    parser.add_argument(
        "--clips",
        type=str,
        default="clip1,clip2,clip3,clip4",
        help="Comma-separated subset of clips to record (clip1,clip2,clip3,clip4)",
    )
    args = parser.parse_args()

    adb_bin = resolve_adb_binary()
    dev = AdbDevice(adb_bin, args.serial)
    out_dir = args.out_dir.resolve()
    out_dir.mkdir(parents=True, exist_ok=True)
    selected = {c.strip() for c in args.clips.split(",") if c.strip()}

    # Wake screen if needed
    dev.shell("input keyevent 224", check=False)
    w, h, density = dev.get_viewport_and_density()
    print(f"Connected to tablet {dev.serial}: viewport={w}x{h}, density={density:.2f}x")

    # Snapshot original device state before modifying anything
    orig_show_touches = dev.shell("settings get system show_touches", check=False).strip()
    orig_demo_allowed = dev.shell("settings get global sysui_demo_allowed", check=False).strip()
    orig_force_soft_kb: bool | None = None

    def emergency_restore(signum: int, _frame: object) -> None:
        print(f"\n[SIGNAL {signum}] Restoring tablet status bar and touch settings...")
        raise KeyboardInterrupt(f"Interrupted by signal {signum}")

    signal.signal(signal.SIGINT, emergency_restore)
    if hasattr(signal, "SIGTERM"):
        signal.signal(signal.SIGTERM, emergency_restore)

    recorded: list[Path] = []
    with tempfile.TemporaryDirectory(prefix="chisakey_promo_") as tmp_str:
        tmp_dir = Path(tmp_str)
        try:
            ensure_chisakey_active(dev, tmp_dir)
            print("Enabling Android SystemUI Demo Mode (12:00, 100% battery, clean status bar)...")
            enter_demo_mode(dev)

            if "clip1" in selected or "clip2" in selected:
                # Ensure split soft keyboard stays visible even when a magnetic physical keyboard case is attached
                orig_force_soft_kb = set_force_soft_keyboard_switch(dev, tmp_dir, desired=True)

            if "clip1" in selected:
                recorded.append(record_clip1_chem_and_radical(dev, tmp_dir, out_dir, w, h))

            if "clip2" in selected:
                recorded.append(record_clip2_micro_trackpad(dev, tmp_dir, out_dir, w, h, density))

            if "clip3" in selected:
                recorded.append(record_clip3_theme_switch(dev, tmp_dir, out_dir, w, h))

            if "clip4" in selected:
                recorded.append(record_clip4_lexicon_packs(dev, tmp_dir, out_dir, w, h))

        finally:
            print("\nRestoring device status bar, show_touches, and ChisaKey settings...")
            try:
                dev.shell("pkill -SIGINT screenrecord || killall -2 screenrecord", check=False)
            except Exception:
                pass
            try:
                restore_touches = orig_show_touches == "1"
                set_show_touches(dev, restore_touches)
            except Exception as exc:
                print(f"  [WARN] Failed to restore show_touches: {exc}")
            try:
                exit_demo_mode(dev, orig_demo_allowed)
            except Exception as exc:
                print(f"  [WARN] Failed to exit SystemUI demo mode: {exc}")
            try:
                if orig_force_soft_kb is not None and orig_force_soft_kb is False:
                    set_force_soft_keyboard_switch(dev, tmp_dir, desired=False)
                dev.shell(f"ime set {IME_ID}", check=False)
            except Exception as exc:
                print(f"  [WARN] Failed to restore forceSoftKeyboard setting: {exc}")

    print("\nAll requested promo clips recorded successfully:")
    for p in recorded:
        print(f"  - {p} ({p.stat().st_size / (1024 * 1024):.2f} MB)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
