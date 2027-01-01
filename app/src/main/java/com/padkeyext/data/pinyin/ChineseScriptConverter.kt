package com.padkeyext.data.pinyin

import android.content.Context
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.util.zip.GZIPInputStream

/**
 * Lightweight offline Simplified-to-Traditional Chinese converter backed by OpenCC
 * (`STCharacters` + `TWVariants` + `STPhrases`, gzip-compressed in `assets/s2t_dict.bin`).
 *
 * - Lazily loaded on first use (or via [ensureLoaded] / [loadFromStream]).
 * - [convertPhrase]: Forward Maximum Matching (FMM) phrase disambiguation + single-char fallback;
 *   English letters, digits, chemical formulas, symbols, and emojis pass through untouched.
 * - [expandSingleCharVariants]: Expands one-to-many Simplified characters to all Traditional
 *   variants (e.g. `"面" -> ["面", "麵"]`, `"发" -> ["發", "髮"]`, `"台" -> ["臺", "台", "檯", "颱"]`).
 * - [convertCandidates]: Converts candidate `text`/`commitText` while preserving `canonicalWord`
 *   in original Simplified form so user learning & bigram persistence never pollute the base lexicon.
 */
class ChineseScriptConverter {

    private class DictSnapshot(
        val charVariants: Map<Int, List<String>>,
        val charPrimary: Map<Int, String>,
        val phraseMap: Map<String, String>,
        val phraseMaxLenByFirstChar: ByteArray,
        val tradToSimpChar: Map<Int, Int>
    )

    private val loadLock = Any()

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var snapshot: DictSnapshot? = null

    val isLoaded: Boolean
        get() = snapshot != null

    /** Registers [Context] for true lazy loading without reading `s2t_dict.bin` on startup. */
    fun init(context: Context) {
        appContext = context.applicationContext
    }

    /** Eagerly loads `s2t_dict.bin` from [context] assets if not already loaded. */
    fun ensureLoaded(context: Context): Boolean {
        if (snapshot != null) return true
        val appCtx = context.applicationContext
        appContext = appCtx
        return synchronized(loadLock) {
            if (snapshot != null) return@synchronized true
            runCatching {
                appCtx.assets.open(ASSET_NAME).use { loadFromStreamInternal(it) }
                true
            }.getOrDefault(false)
        }
    }

    /** Loads a gzip-compressed `s2t_dict.bin` stream directly. */
    fun loadFromStream(inputStream: InputStream) {
        synchronized(loadLock) {
            loadFromStreamInternal(inputStream)
        }
    }

    /**
     * Releases the in-memory S2T/T2S dictionary snapshot under memory pressure or when
     * Traditional Chinese output is turned off. Preserves [appContext] so subsequent
     * [ensureLoaded] calls can reload `s2t_dict.bin` asynchronously on demand.
     */
    fun release() {
        synchronized(loadLock) {
            snapshot = null
        }
    }

    /** Clears both the in-memory snapshot and bound Android context. */
    fun reset() {
        synchronized(loadLock) {
            snapshot = null
            appContext = null
        }
    }

    private fun ensureSnapshot(): DictSnapshot? {
        snapshot?.let { return it }
        val ctx = appContext ?: return null
        ensureLoaded(ctx)
        return snapshot
    }

    private fun loadFromStreamInternal(inputStream: InputStream) {
        val charVariants = HashMap<Int, List<String>>(4_300)
        val charPrimary = HashMap<Int, String>(4_300)
        val phraseMap = HashMap<String, String>(65_536)
        val maxLenByFirstChar = ByteArray(65_536)

        fun defaultConvert(src: String): String {
            var changed = false
            var i = 0
            val n = src.length
            while (i < n) {
                val cp = src.codePointAt(i)
                if (charPrimary.containsKey(cp)) {
                    changed = true
                    break
                }
                i += Character.charCount(cp)
            }
            if (!changed) return src
            val sb = StringBuilder(n)
            var p = 0
            while (p < n) {
                val cp = src.codePointAt(p)
                val step = Character.charCount(cp)
                val mapped = charPrimary[cp]
                if (mapped != null) {
                    sb.append(mapped)
                } else if (step == 1) {
                    sb.append(src[p])
                } else {
                    sb.append(src, p, p + step)
                }
                p += step
            }
            return sb.toString()
        }

        BufferedReader(InputStreamReader(GZIPInputStream(inputStream), Charsets.UTF_8)).use { reader ->
            var section = 0 // 1 = [C], 2 = [P]
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) continue
                if (line == "[C]") {
                    section = 1
                    continue
                }
                if (line == "[P]") {
                    section = 2
                    continue
                }
                if (section == 1) {
                    val tab = line.indexOf('\t')
                    if (tab <= 0 || tab + 1 >= line.length) continue
                    val key = line.substring(0, tab)
                    val cp = key.codePointAt(0)
                    val rest = line.substring(tab + 1)
                    val variants = if (rest.indexOf(',') < 0) {
                        listOf(rest)
                    } else {
                        rest.split(',').filter { it.isNotEmpty() }
                    }
                    if (variants.isNotEmpty()) {
                        charVariants[cp] = variants
                        charPrimary[cp] = variants[0]
                    }
                } else if (section == 2) {
                    val tab = line.indexOf('\t')
                    val key: String
                    val target: String
                    if (tab < 0) {
                        key = line
                        target = defaultConvert(key)
                    } else {
                        key = line.substring(0, tab)
                        val spec = line.substring(tab + 1)
                        target = if (spec.startsWith('=')) {
                            spec.substring(1)
                        } else {
                            val base = defaultConvert(key).toCharArray()
                            var p = 0
                            while (p + 1 < spec.length) {
                                val idx = spec[p] - '0'
                                if (idx in base.indices) {
                                    base[idx] = spec[p + 1]
                                }
                                p += 2
                            }
                            String(base)
                        }
                    }
                    if (key.length >= 2) {
                        phraseMap[key] = target
                        val first = key[0].code
                        val clampedLen = key.length.coerceAtMost(255)
                        val prev = maxLenByFirstChar[first].toInt() and 0xFF
                        if (clampedLen > prev) {
                            maxLenByFirstChar[first] = clampedLen.toByte()
                        }
                    }
                }
            }
        }

        // Build reverse Trad -> Simp single-char index for internal bigram context / post-delete lookup.
        // Never remap a character that is itself a simplified key in charVariants (e.g. 面, 干, 后, 里, 台).
        val tradToSimp = HashMap<Int, Int>(4_500)
        for ((simpCp, variants) in charVariants) {
            for (v in variants) {
                if (v.isEmpty()) continue
                val tradCp = v.codePointAt(0)
                if (tradCp != simpCp && !charVariants.containsKey(tradCp) && !tradToSimp.containsKey(tradCp)) {
                    tradToSimp[tradCp] = simpCp
                }
            }
        }

        snapshot = DictSnapshot(
            charVariants = charVariants,
            charPrimary = charPrimary,
            phraseMap = phraseMap,
            phraseMaxLenByFirstChar = maxLenByFirstChar,
            tradToSimpChar = tradToSimp
        )
    }

    /**
     * Converts Simplified Chinese [text] to Traditional Chinese using longest-phrase-first
     * Forward Maximum Matching (FMM) with single-char primary fallback.
     * English, digits, chemical formulas (e.g. `H₂SO₄`, `CO₂`), symbols, and emojis stay untouched.
     */
    fun convertPhrase(text: String): String {
        if (text.isEmpty()) return text
        val dict = ensureSnapshot() ?: return text

        val n = text.length
        // Zero-allocation fast path when no character can trigger either phrase or char conversion
        var hasWork = false
        var scan = 0
        while (scan < n) {
            val ch = text[scan]
            if ((dict.phraseMaxLenByFirstChar[ch.code].toInt() and 0xFF) >= 2) {
                hasWork = true
                break
            }
            val cp = text.codePointAt(scan)
            if (dict.charPrimary.containsKey(cp)) {
                hasWork = true
                break
            }
            scan += Character.charCount(cp)
        }
        if (!hasWork) return text

        val sb = StringBuilder(n)
        var i = 0
        while (i < n) {
            val firstMax = dict.phraseMaxLenByFirstChar[text[i].code].toInt() and 0xFF
            var matched = false
            if (firstMax >= 2) {
                val maxTry = minOf(firstMax, n - i)
                var len = maxTry
                while (len >= 2) {
                    val sub = text.substring(i, i + len)
                    val mapped = dict.phraseMap[sub]
                    if (mapped != null) {
                        sb.append(mapped)
                        i += len
                        matched = true
                        break
                    }
                    len--
                }
            }
            if (!matched) {
                val cp = text.codePointAt(i)
                val step = Character.charCount(cp)
                val mapped = dict.charPrimary[cp]
                if (mapped != null) {
                    sb.append(mapped)
                } else if (step == 1) {
                    sb.append(text[i])
                } else {
                    sb.append(text, i, i + step)
                }
                i += step
            }
        }
        return sb.toString()
    }

    /**
     * Returns all Traditional Chinese variants for a single Simplified character [ch]
     * (e.g. `"面" -> ["面", "麵"]`, `"发" -> ["發", "髮"]`, `"台" -> ["臺", "台", "檯", "颱"]`).
     */
    fun expandSingleCharVariants(ch: String): List<String> {
        if (ch.isEmpty()) return emptyList()
        val dict = ensureSnapshot() ?: return listOf(ch)
        if (ch.codePointCount(0, ch.length) == 1) {
            val cp = ch.codePointAt(0)
            return dict.charVariants[cp] ?: listOf(ch)
        }
        return listOf(convertPhrase(ch))
    }

    /**
     * Converts a single Traditional BMP char back to its Simplified counterpart for internal
     * homophone/dictionary lookup (e.g. `'麵' -> '面'`, `'髮' -> '发'`, `'國' -> '国'`).
     */
    fun toSimplifiedChar(ch: Char): Char {
        val dict = ensureSnapshot() ?: return ch
        val simp = dict.tradToSimpChar[ch.code] ?: return ch
        return if (simp <= 0xFFFF) simp.toChar() else ch
    }

    /**
     * Normalizes Traditional Chinese editor context back to Simplified for internal Bigram
     * prediction and learning so user bigrams stay in canonical Simplified form.
     */
    fun toSimplifiedForContext(text: CharSequence?): String {
        if (text.isNullOrEmpty()) return ""
        val dict = ensureSnapshot() ?: return text.toString()
        val str = text.toString()
        val n = str.length
        var changed = false
        var scan = 0
        while (scan < n) {
            val cp = str.codePointAt(scan)
            if (dict.tradToSimpChar.containsKey(cp)) {
                changed = true
                break
            }
            scan += Character.charCount(cp)
        }
        if (!changed) return str
        val sb = StringBuilder(n)
        var i = 0
        while (i < n) {
            val cp = str.codePointAt(i)
            val step = Character.charCount(cp)
            val mapped = dict.tradToSimpChar[cp]
            if (mapped != null) {
                sb.appendCodePoint(mapped)
            } else if (step == 1) {
                sb.append(str[i])
            } else {
                sb.append(str, i, i + step)
            }
            i += step
        }
        return sb.toString()
    }

    /**
     * Converts outgoing Chinese candidates when [enabled] is true:
     * - Single-char candidates expand one-to-many Traditional variants and deduplicate.
     * - Multi-char phrases/sentences use FMM conversion.
     * - Symbols, radicals, chemical formulas, URLs/emails, and ASCII pass through untouched.
     * - `canonicalWord` preserves the original Simplified form for internal learning & bigrams.
     */
    fun convertCandidates(candidates: List<ImeCandidate>, enabled: Boolean): List<ImeCandidate> {
        if (!enabled || candidates.isEmpty()) return candidates
        val dict = ensureSnapshot() ?: return candidates

        val out = ArrayList<ImeCandidate>(candidates.size + 12)
        val seenCommit = HashSet<String>(candidates.size * 2)

        for (cand in candidates) {
            val bypass = cand.isSymbol ||
                cand.isRadical ||
                cand.annotation == "直出" ||
                cand.annotation == "邮箱" ||
                cand.annotation.startsWith("化学式")
            if (bypass) {
                if (seenCommit.add(cand.commitText)) out.add(cand)
                continue
            }

            if (cand.text == cand.commitText &&
                cand.text.isNotEmpty() &&
                cand.text.codePointCount(0, cand.text.length) == 1
            ) {
                val cp = cand.text.codePointAt(0)
                val variants = dict.charVariants[cp]
                if (variants != null && variants.size > 1) {
                    for (v in variants) {
                        if (seenCommit.add(v)) {
                            out.add(cand.copy(text = v, commitText = v, canonicalWord = cand.canonicalWord))
                        }
                    }
                    continue
                }
                val single = variants?.firstOrNull() ?: cand.text
                if (seenCommit.add(single)) {
                    out.add(
                        if (single == cand.text) cand
                        else cand.copy(text = single, commitText = single, canonicalWord = cand.canonicalWord)
                    )
                }
                continue
            }

            val convText = convertPhrase(cand.text)
            val convCommit = if (cand.commitText == cand.text) convText else convertPhrase(cand.commitText)
            if (seenCommit.add(convCommit)) {
                out.add(
                    if (convText == cand.text && convCommit == cand.commitText) cand
                    else cand.copy(text = convText, commitText = convCommit, canonicalWord = cand.canonicalWord)
                )
            }
        }
        return out
    }

    companion object {
        private const val ASSET_NAME = "s2t_dict.bin"

        fun fromStream(inputStream: InputStream): ChineseScriptConverter =
            ChineseScriptConverter().apply { loadFromStream(inputStream) }
    }
}
