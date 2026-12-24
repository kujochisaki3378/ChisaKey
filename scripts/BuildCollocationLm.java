import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteOrder;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.util.Arrays;

/**
 * Builds zero-GC O(1) 3-wise Binary Fuse 16 Static Retrieval Collocation Language Models (`CKBF` v1)
 * from CC-BY-4.0 `wanxiang-lts-zh-hans.gram` (`Rime::Grammar/1.0`).
 *
 * Format (`CKBF` v1, 96-byte header + flat uint16 array):
 *   - Each 16-bit slot packs an 11-bit fingerprint (0.0488% FPR) + 5-bit per-stratum score (31 levels).
 *   - ~2.26 bytes/entry (2.8x smaller than Rime `.gram`, 1.8x denser than `CKLM v2`), O(1) 3-read XOR lookup.
 *
 * Presets:
 *   - `builtin` (default): 10.38M entries (~22.38 MB, bundled in APK `app/src/main/assets/pinyin_lm.bin`)
 *   - `60m`:               27.76M entries (~59.88 MB, optional download `chisakey-lm-wanxiang-60m.ckbf`)
 *   - `full`:              60.23M entries (~130.00 MB, 100% lossless `chisakey-lm-wanxiang-full.ckbf`)
 *
 * Run with:
 *   java -Xmx5g -Xss16m scripts/BuildCollocationLm.java <input.gram> <output.bin> [builtin|60m|full]
 */
public class BuildCollocationLm {

    private static final int MAGIC_CKBF = 0x46424B43; // "CKBF" LE
    private static final int VERSION = 1;
    private static final int HEADER_SIZE = 96;
    private static final int NUM_STRATA = 5; // 0:end*$, 1:len=2, 2:len=3, 3:len=4, 4:len=5
    private static final String[] STRATA_NAMES = {"end*$", "len=2", "len=3", "len=4", "len=5"};

    // Per-stratum quantization bounds (in score * 1000) -> 31 fine levels within each stratum's narrow band
    private static final int[] STRATUM_MIN_X1000 = {10_500, 10_500, 13_000, 16_000, 22_333};
    private static final int[] STRATUM_MAX_X1000 = {16_000, 11_700, 16_300, 19_000, 22_333};

    private static final class Stratum {
        long[] hashes;
        int[] scores;
        int size = 0;

        Stratum(int initCap) {
            hashes = new long[initCap];
            scores = new int[initCap];
        }

        void add(long h, int scoreX10000) {
            if (size == hashes.length) {
                int newCap = (int) Math.min((long) hashes.length * 2, Integer.MAX_VALUE - 8);
                hashes = Arrays.copyOf(hashes, newCap);
                scores = Arrays.copyOf(scores, newCap);
            }
            hashes[size] = h;
            scores[size] = scoreX10000;
            size++;
        }
    }

    private static final Stratum[] strata = {
        new Stratum(8_192),
        new Stratum(80_000),
        new Stratum(4_500_000),
        new Stratum(8_000_000),
        new Stratum(2_000_000)
    };

    private static int[] da;
    private static int daSize;
    private static final byte[] pathBuf = new byte[128];
    private static final char[] charBuf = new char[64];
    private static long totalLeaves = 0;

    private static boolean isBmpCjk(char ch) {
        return (ch >= 0x3400 && ch <= 0x9FFF) || (ch >= 0xF900 && ch <= 0xFAFF);
    }

    private static long fnv1a64WithDomain(char[] buf, int len, boolean isEnd) {
        long h = 0xCBF29CE484222325L;
        for (int i = 0; i < len; i++) {
            int c = buf[i];
            h = (h ^ (c & 0xFF)) * 1099511628211L;
            h = (h ^ ((c >>> 8) & 0xFF)) * 1099511628211L;
        }
        int domain = (isEnd ? 64 : 0) | (len & 0x3F);
        h = (h ^ domain) * 1099511628211L;
        return h;
    }

    private static long mix64(long k) {
        k = (k ^ (k >>> 33)) * 0xff51afd7ed558ccdL;
        k = (k ^ (k >>> 33)) * 0xc4ceb9fe1a85ec53L;
        return k ^ (k >>> 33);
    }

    private static int hashToH0(long hash, long sclLong) {
        long hi = (hash >>> 32) * sclLong;
        long lo = (hash & 0xFFFFFFFFL) * sclLong;
        return (int) ((hi + (lo >>> 32)) >>> 32);
    }

    private static void handleLeaf(int depth, int rawScore) {
        totalLeaves++;
        if (depth <= 0 || rawScore <= 0) return;
        int cLen = 0;
        int i = 0;
        while (i < depth) {
            int b = pathBuf[i] & 0xFF;
            if (b < 0x80) {
                if (cLen >= charBuf.length) return;
                charBuf[cLen++] = (char) b;
                i++;
            } else if (b <= 0xDF) {
                if (i + 1 >= depth || cLen >= charBuf.length) return;
                int b1 = pathBuf[i + 1] & 0xFF;
                charBuf[cLen++] = (char) (((b - 0x40) << 8) | b1);
                i += 2;
            } else if (b == 0xE1) {
                if (i + 1 >= depth || cLen >= charBuf.length) return;
                int b1 = pathBuf[i + 1] & 0xFF;
                charBuf[cLen++] = (char) ((b1 - 0x40) << 8);
                i += 2;
            } else {
                return;
            }
        }
        if (cLen < 2) return;
        boolean isEnd = (charBuf[cLen - 1] == '$');
        if (isEnd) {
            int prefixLen = cLen - 1;
            if (prefixLen < 1 || prefixLen > 4) return;
            for (int k = 0; k < prefixLen; k++) if (!isBmpCjk(charBuf[k])) return;
            strata[0].add(fnv1a64WithDomain(charBuf, cLen, true), rawScore);
        } else {
            if (cLen < 2 || cLen > 5) return;
            for (int k = 0; k < cLen; k++) if (!isBmpCjk(charBuf[k])) return;
            strata[cLen - 1].add(fnv1a64WithDomain(charBuf, cLen, false), rawScore);
        }
    }

    private static void dfs(int nodePos, int depth) {
        int u = da[nodePos];
        int offset = (u >>> 10) << ((u & 0x200) >>> 6);
        int base = nodePos ^ offset;
        if (((u >>> 8) & 1) != 0 && base >= 0 && base < daSize) {
            handleLeaf(depth, da[base] & 0x7FFFFFFF);
        }
        if (depth >= pathBuf.length) return;
        for (int b = 1; b < 256; b++) {
            int child = base ^ b;
            if (child >= 0 && child < daSize && (da[child] & 0x800000FF) == b) {
                pathBuf[depth] = (byte) b;
                dfs(child, depth + 1);
            }
        }
    }

    private static int findThresholdRawScore(Stratum s, int cap) {
        if (cap <= 0) return Integer.MAX_VALUE;
        if (s.size <= cap) return 0;
        int maxVal = 0;
        for (int i = 0; i < s.size; i++) if (s.scores[i] > maxVal) maxVal = s.scores[i];
        int[] hist = new int[maxVal + 1];
        for (int i = 0; i < s.size; i++) hist[s.scores[i]]++;
        int cum = 0;
        for (int v = maxVal; v >= 0; v--) {
            cum += hist[v];
            if (cum >= cap) return v;
        }
        return 0;
    }

    private static int quantizeScore5(int stratum, int rawScore) {
        int minX = STRATUM_MIN_X1000[stratum];
        int maxX = STRATUM_MAX_X1000[stratum];
        if (maxX <= minX) return 1;
        double sc = rawScore / 10000.0;
        double qMin = minX / 1000.0;
        double qMax = maxX / 1000.0;
        if (sc < qMin) sc = qMin;
        else if (sc > qMax) sc = qMax;
        int s5 = (int) Math.round(1.0 + ((sc - qMin) / (qMax - qMin)) * 30.0);
        if (s5 < 1) s5 = 1;
        else if (s5 > 31) s5 = 31;
        return s5;
    }

    private static void writeLeInt(DataOutputStream dos, int v) throws IOException {
        dos.writeByte(v & 0xFF);
        dos.writeByte((v >>> 8) & 0xFF);
        dos.writeByte((v >>> 16) & 0xFF);
        dos.writeByte((v >>> 24) & 0xFF);
    }

    private static void writeLeLong(DataOutputStream dos, long v) throws IOException {
        writeLeInt(dos, (int) v);
        writeLeInt(dos, (int) (v >>> 32));
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            System.err.println("Usage: BuildCollocationLm <input.gram> <output.bin> [builtin|60m|full]");
            System.exit(1);
        }
        File inFile = new File(args[0]);
        File outFile = new File(args[1]);
        String preset = args.length >= 3 ? args[2].toLowerCase() : "builtin";
        int capLen3;
        int capLen4;
        int capLen5;
        switch (preset) {
            case "builtin":
                capLen3 = 2_400_000;
                capLen4 = 7_900_000;
                capLen5 = 0;
                break;
            case "60m":
                capLen3 = 10_000_000;
                capLen4 = 23_400_000;
                capLen5 = 0;
                break;
            case "full":
                capLen3 = 10_000_000;
                capLen4 = 99_999_999;
                capLen5 = 99_999_999;
                break;
            default:
                throw new IllegalArgumentException("Unknown preset: " + preset + " (expected builtin|60m|full)");
        }
        int[] caps = {100_000, 200_000, capLen3, capLen4, capLen5};
        int maxWinLen = capLen5 > 0 ? 5 : 4;

        long t0 = System.currentTimeMillis();
        try (RandomAccessFile raf = new RandomAccessFile(inFile, "r")) {
            MappedByteBuffer mb = raf.getChannel().map(FileChannel.MapMode.READ_ONLY, 0, raf.length());
            mb.order(ByteOrder.LITTLE_ENDIAN);
            daSize = mb.getInt(36);
            int daStart = 40 + mb.getInt(40);
            da = new int[daSize];
            mb.position(daStart);
            mb.asIntBuffer().get(da);
        }
        dfs(0, 0);
        da = null;
        System.out.printf("Traversed %d leaves in %.2fs (preset=%s)%n",
            totalLeaves, (System.currentTimeMillis() - t0) / 1000.0, preset);

        int[] thresholds = new int[NUM_STRATA];
        int totalCap = 0;
        for (int s = 0; s < NUM_STRATA; s++) {
            thresholds[s] = findThresholdRawScore(strata[s], caps[s]);
            int keep = Math.min(strata[s].size, caps[s]);
            totalCap += keep;
            System.out.printf("  %-5s: total=%d keep=%d th=%.4f%n",
                STRATA_NAMES[s], strata[s].size, keep, thresholds[s] == Integer.MAX_VALUE ? 99.0 : thresholds[s] / 10000.0);
        }

        long[] keys = new long[totalCap];
        byte[] s5Arr = new byte[totalCap];
        int n = 0;
        for (int s = 0; s < NUM_STRATA; s++) {
            Stratum st = strata[s];
            int cap = caps[s];
            int th = thresholds[s];
            if (cap <= 0) {
                strata[s] = null;
                continue;
            }
            int added = 0;
            for (int i = 0; i < st.size; i++) {
                if (st.scores[i] > th) {
                    keys[n] = st.hashes[i];
                    s5Arr[n] = (byte) quantizeScore5(s, st.scores[i]);
                    n++;
                    added++;
                }
            }
            if (added < cap) {
                for (int i = 0; i < st.size && added < cap; i++) {
                    if (st.scores[i] == th) {
                        keys[n] = st.hashes[i];
                        s5Arr[n] = (byte) quantizeScore5(s, st.scores[i]);
                        n++;
                        added++;
                    }
                }
            }
            strata[s] = null;
        }

        int arity = 3;
        int segmentLength = 1 << (int) Math.floor(Math.log(Math.max(n, 2)) / Math.log(3.33) + 2.25);
        if (segmentLength > 262144) segmentLength = 262144;
        int segmentLengthMask = segmentLength - 1;
        double sizeFactor = Math.max(1.13, 0.875 + 0.25 * Math.max(1.0, Math.log(1_000_000.0) / Math.log(Math.max(n, 2))));
        int capacity = (int) Math.round(n * sizeFactor);
        int initSegmentCount = (capacity + segmentLength - 1) / segmentLength - (arity - 1);
        if (initSegmentCount < 1) initSegmentCount = 1;
        int arrayLength = (initSegmentCount + arity - 1) * segmentLength;
        int segmentCount = (arrayLength + segmentLength - 1) / segmentLength;
        if (segmentCount <= arity - 1) segmentCount = 1;
        else segmentCount -= (arity - 1);
        arrayLength = (segmentCount + arity - 1) * segmentLength;
        int segmentCountLength = segmentCount * segmentLength;
        long sclLong = segmentCountLength;

        byte[] t2count = new byte[arrayLength];
        long[] t2hash = new long[arrayLength];
        short[] t2val = new short[arrayLength];
        int[] alone = new int[arrayLength];
        long[] reverseOrder = new long[n + 1];
        short[] reverseVal = new short[n + 1];
        byte[] reverseH = new byte[n];

        long seed = 0x726b2b9d438b9d4dL;
        boolean peeled = false;
        for (int attempt = 0; attempt < 32; attempt++) {
            Arrays.fill(t2count, (byte) 0);
            Arrays.fill(t2hash, 0L);
            Arrays.fill(t2val, (short) 0);

            boolean overflow = false;
            for (int i = 0; i < n; i++) {
                long hash = mix64(keys[i] + seed);
                int h0 = hashToH0(hash, sclLong);
                int h1 = (h0 + segmentLength) ^ ((int) (hash >>> 18) & segmentLengthMask);
                int h2 = (h0 + segmentLength * 2) ^ ((int) hash & segmentLengthMask);
                int fp11 = (int) (mix64(hash) >>> 53);
                short payload = (short) ((fp11 << 5) | (s5Arr[i] & 0x1F));

                t2hash[h0] ^= hash; t2val[h0] ^= payload;
                if (++t2count[h0] == 0) { overflow = true; break; }
                t2hash[h1] ^= hash; t2val[h1] ^= payload;
                if (++t2count[h1] == 0) { overflow = true; break; }
                t2hash[h2] ^= hash; t2val[h2] ^= payload;
                if (++t2count[h2] == 0) { overflow = true; break; }
            }
            if (overflow) {
                seed = mix64(seed + attempt + 1);
                continue;
            }

            int qSize = 0;
            for (int i = 0; i < arrayLength; i++) {
                if (t2count[i] == 1) alone[qSize++] = i;
            }

            int stackSize = 0;
            while (qSize > 0) {
                int index = alone[--qSize];
                if (t2count[index] == 1) {
                    long hash = t2hash[index];
                    short payload = t2val[index];
                    int h0 = hashToH0(hash, sclLong);
                    int h1 = (h0 + segmentLength) ^ ((int) (hash >>> 18) & segmentLengthMask);
                    int h2 = (h0 + segmentLength * 2) ^ ((int) hash & segmentLengthMask);
                    byte found;
                    if (index == h0) {
                        found = 0;
                        t2hash[h1] ^= hash; t2val[h1] ^= payload; if (--t2count[h1] == 1) alone[qSize++] = h1;
                        t2hash[h2] ^= hash; t2val[h2] ^= payload; if (--t2count[h2] == 1) alone[qSize++] = h2;
                    } else if (index == h1) {
                        found = 1;
                        t2hash[h0] ^= hash; t2val[h0] ^= payload; if (--t2count[h0] == 1) alone[qSize++] = h0;
                        t2hash[h2] ^= hash; t2val[h2] ^= payload; if (--t2count[h2] == 1) alone[qSize++] = h2;
                    } else {
                        found = 2;
                        t2hash[h0] ^= hash; t2val[h0] ^= payload; if (--t2count[h0] == 1) alone[qSize++] = h0;
                        t2hash[h1] ^= hash; t2val[h1] ^= payload; if (--t2count[h1] == 1) alone[qSize++] = h1;
                    }
                    t2count[index] = 0;
                    reverseOrder[stackSize] = hash;
                    reverseVal[stackSize] = payload;
                    reverseH[stackSize] = found;
                    stackSize++;
                }
            }
            if (stackSize == n) {
                peeled = true;
                break;
            }
            seed = mix64(seed + attempt + 1);
        }
        if (!peeled) throw new IllegalStateException("Binary Fuse peeling failed after 32 attempts");

        t2count = null; t2hash = null; t2val = null; alone = null;

        short[] fingerprints = new short[arrayLength];
        for (int i = n - 1; i >= 0; i--) {
            long hash = reverseOrder[i];
            short payload = reverseVal[i];
            byte found = reverseH[i];
            int h0 = hashToH0(hash, sclLong);
            int h1 = (h0 + segmentLength) ^ ((int) (hash >>> 18) & segmentLengthMask);
            int h2 = (h0 + segmentLength * 2) ^ ((int) hash & segmentLengthMask);
            if (found == 0) fingerprints[h0] = (short) (payload ^ fingerprints[h1] ^ fingerprints[h2]);
            else if (found == 1) fingerprints[h1] = (short) (payload ^ fingerprints[h0] ^ fingerprints[h2]);
            else fingerprints[h2] = (short) (payload ^ fingerprints[h0] ^ fingerprints[h1]);
        }

        for (int i = 0; i < n; i++) {
            long hash = mix64(keys[i] + seed);
            int h0 = hashToH0(hash, sclLong);
            int h1 = (h0 + segmentLength) ^ ((int) (hash >>> 18) & segmentLengthMask);
            int h2 = (h0 + segmentLength * 2) ^ ((int) hash & segmentLengthMask);
            int v = (fingerprints[h0] ^ fingerprints[h1] ^ fingerprints[h2]) & 0xFFFF;
            int expectedFp = (int) (mix64(hash) >>> 53);
            if ((v >>> 5) != expectedFp || (v & 0x1F) != (s5Arr[i] & 0x1F)) {
                throw new IllegalStateException("Self-verification failed at i=" + i);
            }
        }

        outFile.getParentFile().mkdirs();
        try (DataOutputStream dos = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(outFile), 1 << 20))) {
            writeLeInt(dos, MAGIC_CKBF);
            writeLeInt(dos, VERSION);
            writeLeInt(dos, n);
            writeLeInt(dos, arrayLength);
            writeLeLong(dos, seed);
            writeLeInt(dos, segmentLength);
            writeLeInt(dos, segmentCount);
            writeLeInt(dos, segmentCountLength);
            writeLeInt(dos, maxWinLen);
            writeLeInt(dos, HEADER_SIZE);
            writeLeInt(dos, 0);
            for (int s = 0; s < NUM_STRATA; s++) {
                writeLeInt(dos, STRATUM_MIN_X1000[s]);
                writeLeInt(dos, STRATUM_MAX_X1000[s]);
            }
            writeLeInt(dos, 0);
            writeLeInt(dos, 0);
            for (int i = 0; i < arrayLength; i++) {
                int v = fingerprints[i] & 0xFFFF;
                dos.writeByte(v & 0xFF);
                dos.writeByte((v >>> 8) & 0xFF);
            }
        }
        System.out.printf("Wrote %s (CKBF v1): entries=%d size=%.2f MB (total %.2fs)%n",
            outFile.getPath(), n, outFile.length() / 1048576.0, (System.currentTimeMillis() - t0) / 1000.0);
    }
}
