import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteOrder;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * Distills a zero-GC memory-mapped offline Collocation Language Model (`pinyin_lm.bin`, magic "CKLM" v2)
 * from CC-BY-4.0 `wanxiang-lts-zh-hans.gram` (`Rime::Grammar/1.0`, Darts-Clone DoubleArray Trie).
 *
 * CKLM v2 packs each entry into 4 bytes (non-negative signed int32):
 *   - bucket: 16-bit prefix `(h >>> 48) & 0xFFFF` (65,536 buckets, 256 KB table)
 *   - key24:  24-bit `(h >>> 24) & 0xFFFFFF` (40-bit effective hash with domain byte mixed in)
 *   - score7: 7-bit quantized score in `[1..127]`
 *   - packed: `(key24 << 7) | score7` (bit 31 always 0)
 *
 * Run with:
 *   java -Xmx4g -Xss16m "-Dfile.encoding=UTF-8" "-Dstdout.encoding=UTF-8" \
 *     scripts/BuildCollocationLm.java <input.gram> <output.bin>
 */
public class BuildCollocationLm {

    private static final int MAGIC_CKLM = 0x4D4C4B43; // "CKLM" LE
    private static final int VERSION = 2;
    private static final int HEADER_SIZE = 32;
    private static final int BUCKET_COUNT = 65536;
    private static final int BUCKET_TABLE_OFF = HEADER_SIZE;
    private static final int ENTRIES_OFF = HEADER_SIZE + (BUCKET_COUNT + 1) * 4;

    // Stratified caps -> ~5,798,961 entries (~22.37 MB uncompressed; len=5 dropped for max len=4)
    private static final int CAP_END = 100_000;
    private static final int CAP_LEN2 = 100_000;
    private static final int CAP_LEN3 = 1_250_000;
    private static final int CAP_LEN4 = 4_470_000;
    private static final int NUM_STRATA = 4;

    private static final int[] STRATA_CAPS = {CAP_END, CAP_LEN2, CAP_LEN3, CAP_LEN4};
    private static final String[] STRATA_NAMES = {"end*$", "len=2", "len=3", "len=4"};

    private static final class Stratum {
        long[] hashes;
        int[] scores; // raw leaf value = score * 10000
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

    private static final int S_END = 0;

    private static final Stratum[] strata = {
        new Stratum(16_384),
        new Stratum(131_072),
        new Stratum(4_500_000),
        new Stratum(4_000_000) // grows dynamically
    };

    private static final long[] endSubCounts = new long[5]; // 1$, 2$, 3$, 4$
    private static long totalLeaves = 0;
    private static long skippedDecode = 0;
    private static long skippedFilter = 0;
    private static int maxObservedRawScore = 0;
    private static int minObservedRawScore = Integer.MAX_VALUE;

    private static int[] da;
    private static int daSize;
    private static final byte[] pathBuf = new byte[128];
    private static final char[] charBuf = new char[64];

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

    private static long fnv1a64WithDomain(String s) {
        int len = s.length();
        boolean isEnd = len > 0 && s.charAt(len - 1) == '$';
        long h = 0xCBF29CE484222325L;
        for (int i = 0; i < len; i++) {
            int c = s.charAt(i);
            h = (h ^ (c & 0xFF)) * 1099511628211L;
            h = (h ^ ((c >>> 8) & 0xFF)) * 1099511628211L;
        }
        int domain = (isEnd ? 64 : 0) | (len & 0x3F);
        h = (h ^ domain) * 1099511628211L;
        return h;
    }

    private static void handleLeaf(int depth, int rawScore) {
        totalLeaves++;
        if (depth <= 0 || rawScore <= 0) return;

        int cLen = 0;
        int i = 0;
        while (i < depth) {
            int b = pathBuf[i] & 0xFF;
            if (b < 0x80) {
                if (cLen >= charBuf.length) {
                    skippedDecode++;
                    return;
                }
                charBuf[cLen++] = (char) b;
                i++;
            } else if (b <= 0xDF) {
                if (i + 1 >= depth || cLen >= charBuf.length) {
                    skippedDecode++;
                    return;
                }
                int b1 = pathBuf[i + 1] & 0xFF;
                int cp = ((b - 0x40) << 8) | b1;
                charBuf[cLen++] = (char) cp;
                i += 2;
            } else if (b == 0xE1) {
                if (i + 1 >= depth || cLen >= charBuf.length) {
                    skippedDecode++;
                    return;
                }
                int b1 = pathBuf[i + 1] & 0xFF;
                int cp = (b1 - 0x40) << 8;
                charBuf[cLen++] = (char) cp;
                i += 2;
            } else {
                skippedDecode++;
                return;
            }
        }

        if (cLen < 2) {
            skippedFilter++;
            return;
        }

        boolean isEnd = (charBuf[cLen - 1] == '$');
        if (isEnd) {
            int prefixLen = cLen - 1;
            if (prefixLen < 1 || prefixLen > 4) {
                skippedFilter++;
                return;
            }
            for (int k = 0; k < prefixLen; k++) {
                if (!isBmpCjk(charBuf[k])) {
                    skippedFilter++;
                    return;
                }
            }
            endSubCounts[prefixLen]++;
            if (rawScore > maxObservedRawScore) maxObservedRawScore = rawScore;
            if (rawScore < minObservedRawScore) minObservedRawScore = rawScore;
            long h = fnv1a64WithDomain(charBuf, cLen, true);
            strata[S_END].add(h, rawScore);
        } else {
            if (cLen < 2 || cLen > 4) {
                skippedFilter++;
                return;
            }
            for (int k = 0; k < cLen; k++) {
                if (!isBmpCjk(charBuf[k])) {
                    skippedFilter++;
                    return;
                }
            }
            if (rawScore > maxObservedRawScore) maxObservedRawScore = rawScore;
            if (rawScore < minObservedRawScore) minObservedRawScore = rawScore;
            long h = fnv1a64WithDomain(charBuf, cLen, false);
            int sIdx = cLen - 1; // 2->1, 3->2, 4->3
            strata[sIdx].add(h, rawScore);
        }
    }

    private static void dfs(int nodePos, int depth) {
        int u = da[nodePos];
        int offset = (u >>> 10) << ((u & 0x200) >>> 6);
        int base = nodePos ^ offset;
        if (((u >>> 8) & 1) != 0) {
            if (base >= 0 && base < daSize) {
                int leafVal = da[base] & 0x7FFFFFFF;
                handleLeaf(depth, leafVal);
            }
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
        if (s.size <= cap) return 0;
        int maxVal = 0;
        for (int i = 0; i < s.size; i++) {
            if (s.scores[i] > maxVal) maxVal = s.scores[i];
        }
        int[] hist = new int[maxVal + 1];
        for (int i = 0; i < s.size; i++) {
            hist[s.scores[i]]++;
        }
        int cum = 0;
        for (int v = maxVal; v >= 0; v--) {
            cum += hist[v];
            if (cum >= cap) return v;
        }
        return 0;
    }

    private static void writeLeInt(DataOutputStream dos, int v) throws IOException {
        dos.writeByte(v & 0xFF);
        dos.writeByte((v >>> 8) & 0xFF);
        dos.writeByte((v >>> 16) & 0xFF);
        dos.writeByte((v >>> 24) & 0xFF);
    }

    private static void verifyOutput(File outFile) throws IOException {
        String[] probes = {
            "海淀区", "海淀去",
            "前门大街", "前门大姐",
            "分级分类", "分机分类",
            "一道风景", "一到风景",
            "一部浪漫", "一步浪漫",
            "追逐繁星", "追逐反省",
            "该片被", "钙片被",
            "一位女", "以为女",
            "收门票", "手门票",
            "我爱北京",
            "四十好几", "票价不一",
            "好看的", "好看得",
            "的$", "得$", "了$", "啊$", "吗$", "呢$", "吧$"
        };
        try (RandomAccessFile raf = new RandomAccessFile(outFile, "r")) {
            MappedByteBuffer mb = raf.getChannel().map(FileChannel.MapMode.READ_ONLY, 0, outFile.length());
            mb.order(ByteOrder.LITTLE_ENDIAN);
            int magic = mb.getInt(0);
            int ver = mb.getInt(4);
            int count = mb.getInt(8);
            double minSc = mb.getInt(12) / 1000.0;
            double maxSc = mb.getInt(16) / 1000.0;
            int bOff = mb.getInt(20);
            int eOff = mb.getInt(24);
            System.out.printf("%nVerify CKLM v2: magic=0x%08X ver=%d count=%d range=[%.3f, %.3f] size=%.2f MB%n",
                magic, ver, count, minSc, maxSc, outFile.length() / 1048576.0);
            for (String p : probes) {
                long h = fnv1a64WithDomain(p);
                int bucket = (int) ((h >>> 48) & 0xFFFFL);
                int targetKey = (int) ((h >>> 24) & 0xFFFFFFL);
                int lo = mb.getInt(bOff + bucket * 4);
                int hi = mb.getInt(bOff + (bucket + 1) * 4) - 1;
                String found = "None";
                while (lo <= hi) {
                    int mid = (lo + hi) >>> 1;
                    int val32 = mb.getInt(eOff + mid * 4);
                    int midKey = val32 >>> 7;
                    if (midKey < targetKey) {
                        lo = mid + 1;
                    } else if (midKey > targetKey) {
                        hi = mid - 1;
                    } else {
                        int s7 = val32 & 0x7F;
                        double sc = minSc + ((s7 - 1) / 126.0) * (maxSc - minSc);
                        found = String.format("%.4f (q=%d)", sc, s7);
                        break;
                    }
                }
                System.out.printf("  %-8s -> %s%n", p, found);
            }
        }
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            System.err.println("Usage: BuildCollocationLm <input.gram> <output.bin>");
            System.exit(1);
        }
        File inFile = new File(args[0]);
        File outFile = new File(args[1]);
        long t0 = System.currentTimeMillis();

        try (RandomAccessFile raf = new RandomAccessFile(inFile, "r")) {
            long fileLen = raf.length();
            MappedByteBuffer mb = raf.getChannel().map(FileChannel.MapMode.READ_ONLY, 0, fileLen);
            mb.order(ByteOrder.LITTLE_ENDIAN);

            byte[] fmtBytes = new byte[32];
            mb.get(0, fmtBytes);
            String fmt = new String(fmtBytes, StandardCharsets.US_ASCII);
            if (!fmt.startsWith("Rime::Grammar/1.0")) {
                throw new IllegalStateException("Unexpected format header: " + fmt);
            }
            int checksum = mb.getInt(32);
            daSize = mb.getInt(36);
            int relOff = mb.getInt(40);
            int daStart = 40 + relOff;
            long expectedEnd = (long) daStart + (long) daSize * 4L;
            System.out.printf("Loaded header: checksum=0x%08X daSize=%d relOff=%d daStart=%d diff=%d%n",
                checksum, daSize, relOff, daStart, fileLen - expectedEnd);
            if (fileLen != expectedEnd) {
                throw new IllegalStateException("File length mismatch: diff=" + (fileLen - expectedEnd));
            }

            da = new int[daSize];
            mb.position(daStart);
            mb.asIntBuffer().get(da);
        }
        System.out.printf("Read DoubleArray in %.2fs%n", (System.currentTimeMillis() - t0) / 1000.0);

        long t1 = System.currentTimeMillis();
        dfs(0, 0);
        da = null;
        System.out.printf("Traversed trie in %.2fs: totalLeaves=%d skippedDecode=%d skippedFilter=%d rawScore=[%d, %d]%n",
            (System.currentTimeMillis() - t1) / 1000.0,
            totalLeaves, skippedDecode, skippedFilter, minObservedRawScore, maxObservedRawScore);
        System.out.printf("Sentence-end subcounts: 1$=%d 2$=%d 3$=%d 4$=%d%n",
            endSubCounts[1], endSubCounts[2], endSubCounts[3], endSubCounts[4]);

        int[] thresholds = new int[NUM_STRATA];
        int totalCap = 0;
        for (int s = 0; s < NUM_STRATA; s++) {
            thresholds[s] = findThresholdRawScore(strata[s], STRATA_CAPS[s]);
            int keepEst = Math.min(strata[s].size, STRATA_CAPS[s]);
            totalCap += keepEst;
            System.out.printf("Stratum %-5s: total=%d cap=%d thresholdScore=%.4f%n",
                STRATA_NAMES[s], strata[s].size, STRATA_CAPS[s], thresholds[s] / 10000.0);
        }

        long[] selHash = new long[totalCap];
        int[] selScore = new int[totalCap];
        int[] bucketCounts = new int[BUCKET_COUNT];
        int selCount = 0;
        int minKeptRaw = Integer.MAX_VALUE;
        int maxKeptRaw = 0;

        for (int s = 0; s < NUM_STRATA; s++) {
            Stratum st = strata[s];
            int cap = STRATA_CAPS[s];
            int th = thresholds[s];
            int added = 0;
            for (int i = 0; i < st.size; i++) {
                int sc = st.scores[i];
                if (sc > th) {
                    long h = st.hashes[i];
                    selHash[selCount] = h;
                    selScore[selCount] = sc;
                    bucketCounts[(int) ((h >>> 48) & 0xFFFFL)]++;
                    if (sc < minKeptRaw) minKeptRaw = sc;
                    if (sc > maxKeptRaw) maxKeptRaw = sc;
                    selCount++;
                    added++;
                }
            }
            if (added < cap) {
                for (int i = 0; i < st.size && added < cap; i++) {
                    int sc = st.scores[i];
                    if (sc == th) {
                        long h = st.hashes[i];
                        selHash[selCount] = h;
                        selScore[selCount] = sc;
                        bucketCounts[(int) ((h >>> 48) & 0xFFFFL)]++;
                        if (sc < minKeptRaw) minKeptRaw = sc;
                        if (sc > maxKeptRaw) maxKeptRaw = sc;
                        selCount++;
                        added++;
                    }
                }
            }
            System.out.printf("  Selected %-5s: %d%n", STRATA_NAMES[s], added);
            strata[s] = null;
        }

        // Clamp quantization range to [10.0, 21.0] (covers 99.9% of real collocations) for 2x finer 7-bit step (~0.0873 vs ~0.1724)
        int minScoreX1000 = 10_000;
        int maxScoreX1000 = 21_000;
        double qMin = minScoreX1000 / 1000.0;
        double qMax = maxScoreX1000 / 1000.0;
        double qSpan = Math.max(qMax - qMin, 1e-6);

        int[] bucketOffsets = new int[BUCKET_COUNT + 1];
        for (int b = 0; b < BUCKET_COUNT; b++) {
            bucketOffsets[b + 1] = bucketOffsets[b] + bucketCounts[b];
        }
        int[] writePos = Arrays.copyOf(bucketOffsets, BUCKET_COUNT);
        int[] packed = new int[selCount];

        for (int i = 0; i < selCount; i++) {
            long h = selHash[i];
            int b = (int) ((h >>> 48) & 0xFFFFL);
            int key24 = (int) ((h >>> 24) & 0xFFFFFFL);
            double sc = selScore[i] / 10000.0;
            if (sc < qMin) sc = qMin;
            if (sc > qMax) sc = qMax;
            int score7 = (int) Math.round(1.0 + ((sc - qMin) / qSpan) * 126.0);
            if (score7 < 1) score7 = 1;
            if (score7 > 127) score7 = 127;
            // Bit 31 is always 0 -> signed sort orders by key24 ASC, score7 ASC
            packed[writePos[b]++] = (key24 << 7) | (score7 & 0x7F);
        }

        // Free temporary selection buffers
        selHash = null;
        selScore = null;

        // Sort each bucket and deduplicate any identical key24 (keep highest score7)
        int[] finalBucketOffsets = new int[BUCKET_COUNT + 1];
        int outPos = 0;
        int dedupCount = 0;
        for (int b = 0; b < BUCKET_COUNT; b++) {
            finalBucketOffsets[b] = outPos;
            int start = bucketOffsets[b];
            int end = bucketOffsets[b + 1];
            if (end > start) {
                if (end - start > 1) {
                    Arrays.sort(packed, start, end);
                }
                for (int i = start; i < end; i++) {
                    int cur = packed[i];
                    if (i + 1 < end && (packed[i + 1] >>> 7) == (cur >>> 7)) {
                        dedupCount++;
                        continue; // next element shares key24 and has >= score7
                    }
                    packed[outPos++] = cur;
                }
            }
        }
        finalBucketOffsets[BUCKET_COUNT] = outPos;
        int finalCount = outPos;

        outFile.getParentFile().mkdirs();
        try (DataOutputStream dos = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(outFile), 1 << 20))) {
            writeLeInt(dos, MAGIC_CKLM);
            writeLeInt(dos, VERSION);
            writeLeInt(dos, finalCount);
            writeLeInt(dos, minScoreX1000);
            writeLeInt(dos, maxScoreX1000);
            writeLeInt(dos, BUCKET_TABLE_OFF);
            writeLeInt(dos, ENTRIES_OFF);
            writeLeInt(dos, 0);
            for (int b = 0; b <= BUCKET_COUNT; b++) {
                writeLeInt(dos, finalBucketOffsets[b]);
            }
            for (int i = 0; i < finalCount; i++) {
                writeLeInt(dos, packed[i]);
            }
        }

        System.out.printf("Wrote %s (CKLM v2): %d entries (deduped=%d), scoreRange=[%.3f, %.3f], size=%.2f MB (total %.2fs)%n",
            outFile.getPath(), finalCount, dedupCount, qMin, qMax, outFile.length() / 1048576.0,
            (System.currentTimeMillis() - t0) / 1000.0);

        verifyOutput(outFile);
    }
}
