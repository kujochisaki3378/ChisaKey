package com.padkeyext.data.input

import com.padkeyext.data.japanese.RomajiConverter
import com.padkeyext.data.pinyin.ShuangpinEngine
import com.padkeyext.data.pinyin.ShuangpinScheme

/**
 * Pure Kotlin (JVM/desktop-portable) text editing & smart-typing utilities:
 * - Smart digit-context punctuation (e.g. 12:30, 3.14)
 * - Optional CJK-Latin auto-spacing (Pangu spacing)
 * - Auto-paired brackets/quotes with cursor placement inside
 * - Boundary-safe vertical line cursor calculation
 * - Velocity/step-based swipe-delete word/chunk span calculation
 */
object SmartInputHelper {

    data class PairCommit(
        val text: String,
        val cursorBackOffset: Int
    )

    private val AUTO_PAIR_MAP: Map<String, PairCommit> = mapOf(
        "(" to PairCommit("()", 1),
        "()" to PairCommit("()", 1),
        "（" to PairCommit("（）", 1),
        "（）" to PairCommit("（）", 1),
        "[" to PairCommit("[]", 1),
        "[]" to PairCommit("[]", 1),
        "【" to PairCommit("【】", 1),
        "【】" to PairCommit("【】", 1),
        "{" to PairCommit("{}", 1),
        "{}" to PairCommit("{}", 1),
        "<" to PairCommit("<>", 1),
        "<>" to PairCommit("<>", 1),
        "《" to PairCommit("《》", 1),
        "《》" to PairCommit("《》", 1),
        "「" to PairCommit("「」", 1),
        "「」" to PairCommit("「」", 1),
        "『" to PairCommit("『』", 1),
        "『』" to PairCommit("『』", 1),
        "“" to PairCommit("“”", 1),
        "“”" to PairCommit("“”", 1),
        "‘" to PairCommit("‘’", 1),
        "‘’" to PairCommit("‘’", 1),
        "\"" to PairCommit("\"\"", 1),
        "\"\"" to PairCommit("\"\"", 1),
        "''" to PairCommit("''", 1)
    )

    /**
     * Converts Chinese fullwidth `。` and `：` right after an ASCII digit into ASCII `.` and `:`
     * so typing `3.14` or `17:30` works effortlessly in Chinese mode.
     */
    fun resolveSmartDigitPunctuation(
        textBeforeCursor: CharSequence?,
        punct: String,
        enabled: Boolean
    ): String {
        if (!enabled || textBeforeCursor.isNullOrEmpty()) return punct
        val prev = textBeforeCursor[textBeforeCursor.length - 1]
        if (prev !in '0'..'9') return punct
        return when (punct) {
            "。" -> "."
            "：" -> ":"
            else -> punct
        }
    }

    /**
     * Resolves an opening bracket/quote into a matched pair with cursor offset inside, if enabled.
     */
    fun resolveAutoPair(symbol: String, enabled: Boolean): PairCommit? {
        if (!enabled) return null
        return AUTO_PAIR_MAP[symbol]
    }

    /**
     * Applies optional CJK <-> Latin/Digit boundary spacing ("Pangu spacing").
     */
    fun applyAutoSpaceBetweenCjkAndLatin(
        textBeforeCursor: CharSequence?,
        commitText: String,
        enabled: Boolean
    ): String {
        if (!enabled || textBeforeCursor.isNullOrEmpty() || commitText.isEmpty()) return commitText
        val prev = textBeforeCursor[textBeforeCursor.length - 1]
        val next = commitText[0]
        val needSpace = (isCjk(prev) && isAsciiAlphaNum(next)) ||
            (isAsciiAlphaNum(prev) && isCjk(next))
        return if (needSpace) " $commitText" else commitText
    }

    private val MATH_OPERATORS = setOf('+', '-', '*', '/', '=', '×', '÷')

    /**
     * Automatically inserts spaces around binary math operators (+, -, *, /, =, ×, ÷),
     * e.g. `1+2*3=7` -> `1 + 2 * 3 = 7`, while safely skipping unary minus (`-5`, `(-3)`, `x = -5`),
     * compound operators (`++`, `--`, `!=`, `<=`, `>=`, `//`), and URLs (`https://...`).
     */
    fun applyAutoSpaceAroundMathOperators(
        textBeforeCursor: CharSequence?,
        commitText: String,
        enabled: Boolean
    ): String {
        if (!enabled || commitText.isEmpty() || textBeforeCursor.isNullOrEmpty()) return commitText

        // Never inject spaces while typing inside a URL token (e.g. https://a.b/c-d?x=1)
        val curTokenStart = findLastWhitespaceIndex(textBeforeCursor) + 1
        val curToken = textBeforeCursor.subSequence(curTokenStart, textBeforeCursor.length)
        if (curToken.contains("://")) return commitText

        val prev = textBeforeCursor[textBeforeCursor.length - 1]

        // Case 1: Committing a single math operator right after an operand,
        // OR committing unary '-' right after a binary operator like '=' / '*' / '/' (e.g. `x = -5`)
        if (commitText.length == 1 && commitText[0] in MATH_OPERATORS) {
            if (isMathOperandEnd(prev)) {
                return " $commitText"
            }
            if (commitText[0] == '-' && prev != '-' && isBinaryOperatorAtEnd(textBeforeCursor)) {
                return " $commitText"
            }
            return commitText
        }

        // Case 2: Committing an operand right after a binary math operator (e.g. "1 +" + "2" -> "1 + 2")
        val nextFirst = commitText[0]
        if (prev in MATH_OPERATORS && isMathOperandStart(nextFirst)) {
            if (isBinaryOperatorAtEnd(textBeforeCursor)) {
                return " $commitText"
            }
        }
        return commitText
    }

    /**
     * Maps raw pinyin cursor index [rawCursor] (excluding visual syllable apostrophes `'`)
     * to the exact character offset inside [display] (e.g. `nin'h`).
     *
     * When [rawInput] is provided:
     * - `rawCursor >= rawInput.length` always resolves cleanly to `display.length` (preventing
     *   end-of-input carets from landing mid-string when display length differs from raw length,
     *   such as in Shuangpin or T9).
     * - Active Shuangpin schemes map interior cursor positions via exact per-pair spans.
     */
    fun mapRawCursorToDisplayIndex(
        display: String,
        rawCursor: Int,
        rawInput: String = "",
        shuangpinScheme: ShuangpinScheme = ShuangpinScheme.OFF,
        shuangpinShowRawKeys: Boolean = false,
        isJapanese: Boolean = false
    ): Int {
        if (display.isEmpty() || rawCursor <= 0) return 0
        if (rawInput.isNotEmpty()) {
            if (rawCursor >= rawInput.length) return display.length
            if (isJapanese && display == RomajiConverter.convert(rawInput).display) {
                return RomajiConverter.mapRawCursorToDisplay(rawInput, rawCursor)
                    .coerceIn(0, display.length)
            }
            if (shuangpinScheme != ShuangpinScheme.OFF && display != rawInput) {
                val expected = ShuangpinEngine.decode(rawInput, shuangpinScheme)
                val targetDisplay = if (shuangpinShowRawKeys) expected.rawKeyDisplay else expected.displayPinyin
                if (display == targetDisplay) {
                    return ShuangpinEngine.mapRawCursorToDisplay(
                        rawInput = rawInput,
                        rawCursor = rawCursor,
                        scheme = shuangpinScheme,
                        showRawKeys = shuangpinShowRawKeys
                    ).coerceIn(0, display.length)
                }
            }
        }
        var seen = 0
        for (i in display.indices) {
            if (display[i] == '\'') continue
            if (seen == rawCursor) return i
            seen++
        }
        return display.length
    }

    /**
     * Maps a tapped character offset inside an annotated display string (which contains an inline
     * `|` caret at [caretDisplayOffset] and visual apostrophes `'`) back to the raw pinyin cursor
     * index in `0..rawLength`.
     */
    fun mapTappedDisplayOffsetToRawCursor(
        rawDisplay: String,
        caretDisplayOffset: Int,
        tappedAnnotatedOffset: Int,
        rawLength: Int,
        rawInput: String = "",
        shuangpinScheme: ShuangpinScheme = ShuangpinScheme.OFF,
        shuangpinShowRawKeys: Boolean = false,
        isJapanese: Boolean = false
    ): Int {
        if (rawLength <= 0 || rawDisplay.isEmpty()) return 0
        val adjustedDisplayOffset = if (caretDisplayOffset >= 0 && tappedAnnotatedOffset > caretDisplayOffset) {
            (tappedAnnotatedOffset - 1).coerceIn(0, rawDisplay.length)
        } else {
            tappedAnnotatedOffset.coerceIn(0, rawDisplay.length)
        }
        if (rawInput.isNotEmpty() && isJapanese && rawDisplay == RomajiConverter.convert(rawInput).display) {
            return RomajiConverter.mapDisplayOffsetToRawCursor(rawInput, adjustedDisplayOffset)
                .coerceIn(0, rawLength)
        }
        if (rawInput.isNotEmpty() && shuangpinScheme != ShuangpinScheme.OFF && rawDisplay != rawInput) {
            val expected = ShuangpinEngine.decode(rawInput, shuangpinScheme)
            val targetDisplay = if (shuangpinShowRawKeys) expected.rawKeyDisplay else expected.displayPinyin
            if (rawDisplay == targetDisplay) {
                return ShuangpinEngine.mapDisplayOffsetToRawCursor(
                    rawInput = rawInput,
                    displayOffset = adjustedDisplayOffset,
                    scheme = shuangpinScheme,
                    showRawKeys = shuangpinShowRawKeys
                ).coerceIn(0, rawLength)
            }
        }
        var rawIdx = 0
        for (i in 0 until adjustedDisplayOffset) {
            if (rawDisplay[i] != '\'') {
                rawIdx++
            }
        }
        return rawIdx.coerceIn(0, rawLength)
    }

    private val URL_REGEX = Regex("""https?://[A-Za-z0-9\-._~:/?#\[\]@!$&'()*+,;=%]+""", RegexOption.IGNORE_CASE)

    private val UNIVERSAL_TRACKING_PARAMS = setOf(
        "fbclid", "gclid", "gbraid", "wbraid", "yclid", "msclkid", "dclid", "twclid",
        "mc_cid", "mc_eid", "igshid", "si", "spm", "scm",
        "spm_id_from", "from_spmid", "vd_source", "buvid", "buvid3", "buvid4",
        "is_story_h5", "mid", "up_id", "bbid", "ts", "unique_k", "plat_id", "-arouter",
        "share_source", "share_medium", "share_plat", "share_session_id",
        "share_tag", "share_times", "share_from", "share_id", "share_token",
        "xsec_token", "xsec_source", "xhsshare", "appuid", "apptime",
        "sec_uid", "u_code", "did", "iid", "tt_from", "enter_from", "checksum",
        "ref", "ref_src", "ref_url", "source", "feature", "app", "pp", "ab_channel",
        "from", "from_source", "mkt_tok", "oly_enc_id", "oly_anon_id", "_hsenc", "_hsmi"
    )

    private val TWITTER_HOSTS = setOf(
        "x.com", "www.x.com", "mobile.x.com",
        "twitter.com", "www.twitter.com", "mobile.twitter.com",
        "fxtwitter.com", "vxtwitter.com", "fixupx.com", "fixvx.com"
    )

    private val TWITTER_TRACKING_PARAMS = setOf(
        "s", "t", "a", "cxt", "cn", "src", "mx", "ref_src", "ref_url", "ref", "twclid"
    )

    /**
     * Cleans tracking query parameters from any HTTP(S) URL (including X/Twitter `?a=...&s=19&t=...`,
     * Bilibili, YouTube, Xiaohongshu, and standard `utm_*` parameters), while preserving functional
     * parameters such as YouTube `v`/`list`/`t` or Bilibili `p`/`t`.
     */
    fun cleanUrlTrackingParams(url: String): String {
        val trimmed = url.trim()
        val qIdx = trimmed.indexOf('?')
        if (qIdx < 0) return trimmed

        val hashIdx = trimmed.indexOf('#', qIdx)
        val base = trimmed.substring(0, qIdx)
        val query = if (hashIdx >= 0) trimmed.substring(qIdx + 1, hashIdx) else trimmed.substring(qIdx + 1)
        val fragment = if (hashIdx >= 0) trimmed.substring(hashIdx) else ""
        if (query.isEmpty()) return base + fragment

        val schemeEnd = base.indexOf("://")
        val hostStart = if (schemeEnd >= 0) schemeEnd + 3 else 0
        val pathStart = base.indexOf('/', hostStart).let { if (it < 0) base.length else it }
        val host = base.substring(hostStart, pathStart).lowercase().substringBefore(':')
        val path = base.substring(pathStart).lowercase()
        val isTwitter = host in TWITTER_HOSTS || host.endsWith(".x.com") || host.endsWith(".twitter.com")
        val isTwitterStatus = isTwitter && path.contains("/status/")

        val kept = ArrayList<String>()
        for (pair in query.split('&')) {
            if (pair.isEmpty()) continue
            val rawKey = pair.substringBefore('=').lowercase()
            if (rawKey.isEmpty()) continue
            val isUtm = rawKey.startsWith("utm_") || rawKey.startsWith("share_") || rawKey.startsWith("spm_")
            val strip = when {
                isTwitterStatus -> true
                isTwitter && rawKey in TWITTER_TRACKING_PARAMS -> true
                isUtm -> true
                rawKey in UNIVERSAL_TRACKING_PARAMS -> true
                else -> false
            }
            if (!strip) kept.add(pair)
        }

        return if (kept.isEmpty()) {
            base + fragment
        } else {
            "$base?${kept.joinToString("&")}$fragment"
        }
    }

    /**
     * Cleans clipboard text for "Clean Paste" (Shift+Enter / 清洗发):
     * - Strips tracking query params from every embedded HTTP(S) URL (including X/Twitter, Bilibili, YouTube, utm_*)
     * - Collapses excess whitespace & line breaks into single spaces
     */
    fun cleanTextForPaste(raw: String): String {
        val cleanedUrls = URL_REGEX.replace(raw) { match ->
            val rawUrl = match.value
            // Preserve trailing CJK/ASCII punctuation attached right after a URL
            var end = rawUrl.length
            while (end > 0 && rawUrl[end - 1] in charArrayOf(')', ']', '}', '，', '。', '！', '？', '；', ',', '.', ';')) {
                end--
            }
            val core = rawUrl.substring(0, end)
            val suffix = rawUrl.substring(end)
            cleanUrlTrackingParams(core) + suffix
        }
        return cleanedUrls
            .trim()
            .replace(Regex("[\\r\\n]+"), " ")
            .replace(Regex("\\s{2,}"), " ")
    }

    private val OTP_KEYWORD_REGEX = Regex(
        """(验证码|校验码|动态码|确认码|安全码|登录码|注册码|取件码|核销码|verification\s*code|passcode|otp|pin\s*code)""",
        RegexOption.IGNORE_CASE
    )
    private val OTP_CODE_NEAR_REGEX = Regex(
        """(?:验证码|校验码|动态码|确认码|安全码|登录码|注册码|取件码|核销码|code|otp|pin)(?:\s+(?:is|are|for)\s+|[^\dA-Za-z]{0,12})(\d{4,8})\b""",
        RegexOption.IGNORE_CASE
    )
    private val OTP_CODE_BEFORE_REGEX = Regex(
        """\b(\d{4,8})[^\dA-Za-z]{0,12}(?:为您的|是您的|是|为)?(?:验证码|校验码|动态码|确认码|安全码)""",
        RegexOption.IGNORE_CASE
    )

    /**
     * Extracts a 4–8 digit SMS/email verification code (OTP) from clipboard text if present.
     */
    fun extractVerificationCode(text: String): String? {
        if (text.length < 4 || text.length > 320) return null
        if (!OTP_KEYWORD_REGEX.containsMatchIn(text)) return null
        OTP_CODE_NEAR_REGEX.find(text)?.groupValues?.getOrNull(1)?.let { code ->
            if (code !in setOf("10086", "10010", "10000", "95588", "95533")) return code
        }
        OTP_CODE_BEFORE_REGEX.find(text)?.groupValues?.getOrNull(1)?.let { code ->
            if (code !in setOf("10086", "10010", "10000", "95588", "95533")) return code
        }
        return null
    }

    /**
     * If clipboard text contains a tracking-polluted HTTP(S) URL (e.g., X/Twitter `?a=...&s=19`,
     * Bilibili `?spm_id_from=...`, YouTube `?si=...`), returns the cleaned URL for 1-tap clean paste.
     */
    fun extractCleanableUrl(text: String): String? {
        val match = URL_REGEX.find(text) ?: return null
        val rawUrl = match.value
        val cleaned = cleanUrlTrackingParams(rawUrl)
        return if (cleaned != rawUrl) cleaned else null
    }

    private val MIXED_BRAND_CASING: Map<String, String> = mapOf(
        "chisakey" to "ChisaKey",
        "iphone" to "iPhone",
        "ipad" to "iPad",
        "ipados" to "iPadOS",
        "imac" to "iMac",
        "macbook" to "MacBook",
        "macos" to "macOS",
        "ios" to "iOS",
        "airpods" to "AirPods",
        "appstore" to "AppStore",
        "apple" to "Apple",
        "android" to "Android",
        "google" to "Google",
        "pixel" to "Pixel",
        "gboard" to "Gboard",
        "github" to "GitHub",
        "gitlab" to "GitLab",
        "windows" to "Windows",
        "linux" to "Linux",
        "ubuntu" to "Ubuntu",
        "wifi" to "WiFi",
        "bluetooth" to "Bluetooth",
        "typescript" to "TypeScript",
        "javascript" to "JavaScript",
        "kotlin" to "Kotlin",
        "python" to "Python",
        "java" to "Java",
        "rust" to "Rust",
        "golang" to "GoLang",
        "swift" to "Swift",
        "flutter" to "Flutter",
        "compose" to "Compose",
        "gradle" to "Gradle",
        "vscode" to "VSCode",
        "docker" to "Docker",
        "kubernetes" to "Kubernetes",
        "chatgpt" to "ChatGPT",
        "openai" to "OpenAI",
        "deepseek" to "DeepSeek",
        "claude" to "Claude",
        "gemini" to "Gemini",
        "youtube" to "YouTube",
        "bilibili" to "Bilibili",
        "twitter" to "Twitter",
        "wechat" to "WeChat",
        "telegram" to "Telegram",
        "discord" to "Discord",
        "reddit" to "Reddit",
        "tiktok" to "TikTok",
        "instagram" to "Instagram",
        "spotify" to "Spotify",
        "netflix" to "Netflix",
        "notion" to "Notion",
        "figma" to "Figma",
        "remotion" to "Remotion",
        "xiaomi" to "Xiaomi",
        "hyperos" to "HyperOS",
        "huawei" to "Huawei",
        "harmonyos" to "HarmonyOS",
        "samsung" to "Samsung",
        "nvidia" to "NVIDIA",
        "intel" to "Intel",
        "amd" to "AMD",
        "steam" to "Steam",
        "switch" to "Switch",
        "playstation" to "PlayStation",
        "xbox" to "Xbox",
        "nintendo" to "Nintendo",
        "sony" to "Sony",
        "microsoft" to "Microsoft",
        "rime" to "Rime",
        "api" to "API",
        "sdk" to "SDK",
        "apk" to "APK",
        "pdf" to "PDF",
        "url" to "URL",
        "sql" to "SQL",
        "json" to "JSON",
        "html" to "HTML",
        "css" to "CSS",
        "gpu" to "GPU",
        "cpu" to "CPU",
        "ram" to "RAM",
        "ssd" to "SSD",
        "oled" to "OLED",
        "hdr" to "HDR",
        "rgb" to "RGB",
        "usb" to "USB",
        "nfc" to "NFC",
        "gps" to "GPS",
        "vpn" to "VPN",
        "llm" to "LLM"
    )

    fun resolveMixedBrandCasing(rawLower: String): String? = MIXED_BRAND_CASING[rawLower.lowercase()]

    /**
     * Zero-bloat offline text tokenizer for clipboard word-picking ("大爆炸 / 自动分词").
     * Keeps URLs, English words, and numeric expressions intact, and segments CJK runs via
     * Bidirectional Maximum Matching (FMM + BMM) backed by [dictLookup].
     */
    fun tokenizeForClipboard(
        text: String,
        dictLookup: (String) -> Boolean,
        maxWordLen: Int = 6
    ): List<String> {
        if (text.isBlank()) return emptyList()
        val tokens = ArrayList<String>(24)
        val urlRanges = URL_REGEX.findAll(text).map { it.range }.toList()
        var urlIdx = 0
        var i = 0
        val n = text.length

        while (i < n) {
            if (urlIdx < urlRanges.size && i == urlRanges[urlIdx].first) {
                val r = urlRanges[urlIdx++]
                tokens.add(text.substring(r.first, r.last + 1))
                i = r.last + 1
                continue
            }
            while (urlIdx < urlRanges.size && urlRanges[urlIdx].last < i) urlIdx++

            val ch = text[i]
            when {
                ch.isWhitespace() -> i++
                isCjk(ch) -> {
                    val start = i
                    while (i < n && isCjk(text[i]) && (urlIdx >= urlRanges.size || i < urlRanges[urlIdx].first)) {
                        i++
                    }
                    tokens.addAll(segmentCjkRunBiMaxMatch(text.substring(start, i), dictLookup, maxWordLen))
                }
                isAsciiAlphaNum(ch) -> {
                    val start = i
                    while (i < n && (isAsciiAlphaNum(text[i]) || text[i] in charArrayOf('_', '-', '.', ':', '\'')) &&
                        (urlIdx >= urlRanges.size || i < urlRanges[urlIdx].first)
                    ) {
                        // Don't swallow trailing sentence period or colon
                        if ((text[i] == '.' || text[i] == ':') && (i + 1 >= n || !isAsciiAlphaNum(text[i + 1]))) break
                        i++
                    }
                    tokens.add(text.substring(start, i))
                }
                else -> {
                    val start = i
                    i++
                    if (i < n && Character.isHighSurrogate(ch) && Character.isLowSurrogate(text[i])) {
                        i++
                    }
                    tokens.add(text.substring(start, i))
                }
            }
        }
        return tokens
    }

    private fun segmentCjkRunBiMaxMatch(
        run: String,
        dictLookup: (String) -> Boolean,
        maxWordLen: Int
    ): List<String> {
        if (run.length <= 1) return listOf(run)
        val fmm = ArrayList<String>()
        var i = 0
        while (i < run.length) {
            var matched = 1
            val limit = minOf(maxWordLen, run.length - i)
            for (len in limit downTo 2) {
                if (dictLookup(run.substring(i, i + len))) {
                    matched = len
                    break
                }
            }
            fmm.add(run.substring(i, i + matched))
            i += matched
        }

        val bmm = ArrayList<String>()
        var j = run.length
        while (j > 0) {
            var matched = 1
            val limit = minOf(maxWordLen, j)
            for (len in limit downTo 2) {
                if (dictLookup(run.substring(j - len, j))) {
                    matched = len
                    break
                }
            }
            bmm.add(run.substring(j - matched, j))
            j -= matched
        }
        bmm.reverse()

        // Prefer fewer total tokens; tie-break by fewer single-character fragments (BMM is standard tie winner for Chinese)
        if (fmm.size != bmm.size) {
            return if (fmm.size < bmm.size) fmm else bmm
        }
        val fmmSingles = fmm.count { it.length == 1 }
        val bmmSingles = bmm.count { it.length == 1 }
        return if (fmmSingles < bmmSingles) fmm else bmm
    }

    private fun findLastWhitespaceIndex(seq: CharSequence): Int {
        for (i in seq.length - 1 downTo 0) {
            if (seq[i].isWhitespace()) return i
        }
        return -1
    }

    private fun isMathOperandEnd(c: Char): Boolean {
        return isAsciiAlphaNum(c) || isCjk(c) || c == ')' || c == ']' || c == '}' || c == '）'
    }

    private fun isMathOperandStart(c: Char): Boolean {
        return isAsciiAlphaNum(c) || isCjk(c) || c == '(' || c == '[' || c == '{' || c == '（'
    }

    private fun isBinaryOperatorAtEnd(seq: CharSequence): Boolean {
        val opIdx = seq.length - 1
        if (opIdx <= 0) return false
        val op = seq[opIdx]
        if (op !in MATH_OPERATORS) return false
        val beforeOp = seq[opIdx - 1]
        // Preceded by another operator or punctuation like ':', '(' -> compound or unary
        if (beforeOp in MATH_OPERATORS || beforeOp == ':' || beforeOp == '!' || beforeOp == '<' || beforeOp == '>' ||
            beforeOp == '(' || beforeOp == '[' || beforeOp == '{' || beforeOp == '（'
        ) {
            return false
        }
        if (beforeOp == ' ') {
            // Check character before spaces: only binary if preceded by an operand
            var k = opIdx - 1
            while (k >= 0 && seq[k] == ' ') k--
            if (k < 0) return false
            return isMathOperandEnd(seq[k])
        }
        // Directly preceded by operand (e.g. user typed "1+" with toggle off, or pasted "1+")
        return isMathOperandEnd(beforeOp)
    }

    /**
     * Computes exact target selection index when moving up (`lineDelta < 0`) or down (`lineDelta > 0`)
     * across explicit newline (`\n`) logical lines while preserving column offset.
     *
     * Returns `null` if there is no explicit `\n` line in the requested direction.
     */
    fun computeLogicalVerticalCursor(
        text: CharSequence,
        cursor: Int,
        lineDelta: Int
    ): Int? {
        if (lineDelta == 0) return cursor.coerceIn(0, text.length)
        val safeCursor = cursor.coerceIn(0, text.length)

        // Build (start, endExclusive) ranges for each logical line separated by '\n'
        val lines = ArrayList<IntRange>()
        var lineStart = 0
        for (i in 0 until text.length) {
            if (text[i] == '\n') {
                lines.add(lineStart..i) // end index i is the '\n' position (valid cursor end of line)
                lineStart = i + 1
            }
        }
        lines.add(lineStart..text.length)

        if (lines.size <= 1) return null

        var curLineIdx = lines.indexOfFirst { safeCursor in it }
        if (curLineIdx < 0) curLineIdx = lines.lastIndex

        val targetLineIdx = curLineIdx + lineDelta
        if (targetLineIdx !in lines.indices) return null

        val curCol = safeCursor - lines[curLineIdx].first
        val targetRange = lines[targetLineIdx]
        val targetLineLen = targetRange.last - targetRange.first
        var targetPos = targetRange.first + curCol.coerceAtMost(targetLineLen)

        // Avoid landing inside a UTF-16 surrogate pair
        if (targetPos > targetRange.first && targetPos < text.length &&
            Character.isLowSurrogate(text[targetPos]) && Character.isHighSurrogate(text[targetPos - 1])
        ) {
            targetPos--
        }
        return targetPos
    }

    /**
     * Computes how many UTF-16 chars before the cursor should be selected/deleted when
     * swiping left from Backspace by [steps] (>= 1).
     *
     * For CJK text, each step prefers:
     * 1. Exact suffix match against [recentCommits] (LIFO recent-commit ring buffer, e.g. deleting
     *    a just-committed `"你好"` or `"优于万象"` in one clean step).
     * 2. Dictionary backward maximum matching (4 -> 3 -> 2 chars) via [dictLookup] for older text.
     * 3. Graceful fallback (1 char for early steps, accelerating to 2 chars on deeper swipes) when
     *    neither recent commits nor dictionary matches.
     */
    fun computeSwipeDeleteLength(
        textBeforeCursor: CharSequence,
        steps: Int,
        recentCommits: List<String> = emptyList(),
        dictLookup: ((String) -> Boolean)? = null
    ): Int {
        if (steps <= 0 || textBeforeCursor.isEmpty()) return 0
        var pos = textBeforeCursor.length
        var commitIdx = recentCommits.lastIndex
        for (step in 1..steps) {
            if (pos <= 0) break
            // Skip trailing spaces first
            while (pos > 0 && textBeforeCursor[pos - 1] == ' ') {
                pos--
            }
            if (pos <= 0) break
            val ch = textBeforeCursor[pos - 1]
            when {
                ch == '\n' -> {
                    pos--
                }
                isAsciiAlphaNum(ch) || ch == '_' -> {
                    while (pos > 0 && (isAsciiAlphaNum(textBeforeCursor[pos - 1]) || textBeforeCursor[pos - 1] == '_')) {
                        pos--
                    }
                }
                isCjk(ch) -> {
                    var matchedLen = 0
                    // 1. Match LIFO recent committed phrase if cursor sits directly at its tail
                    var probeIdx = commitIdx
                    var scanned = 0
                    while (probeIdx >= 0 && scanned < 6) {
                        val phrase = recentCommits[probeIdx]
                        if (phrase.isNotEmpty() && phrase.length <= pos &&
                            endsWithAt(textBeforeCursor, pos, phrase)
                        ) {
                            matchedLen = phrase.length
                            commitIdx = probeIdx - 1
                            break
                        }
                        probeIdx--
                        scanned++
                    }
                    // 2. Dictionary Backward Maximum Matching (4 -> 3 -> 2) for older CJK text
                    if (matchedLen == 0 && dictLookup != null) {
                        val maxLen = minOf(4, pos)
                        for (len in maxLen downTo 2) {
                            var allCjk = true
                            for (k in (pos - len) until pos) {
                                if (!isCjk(textBeforeCursor[k])) {
                                    allCjk = false
                                    break
                                }
                            }
                            if (allCjk && dictLookup(textBeforeCursor.subSequence(pos - len, pos).toString())) {
                                matchedLen = len
                                break
                            }
                        }
                    }
                    // 3. Fallback when neither recent commits nor dictionary matched
                    if (matchedLen > 0) {
                        pos -= matchedLen
                    } else {
                        val fallbackChunk = if (dictLookup != null) 1 else if (step <= 2) 2 else 3
                        var taken = 0
                        while (pos > 0 && taken < fallbackChunk && isCjk(textBeforeCursor[pos - 1])) {
                            pos--
                            taken++
                        }
                    }
                }
                else -> {
                    pos--
                    if (pos > 0 && Character.isLowSurrogate(ch) && Character.isHighSurrogate(textBeforeCursor[pos - 1])) {
                        pos--
                    }
                }
            }
        }
        return (textBeforeCursor.length - pos).coerceIn(0, textBeforeCursor.length)
    }

    private fun endsWithAt(text: CharSequence, endExclusive: Int, suffix: String): Boolean {
        val start = endExclusive - suffix.length
        if (start < 0) return false
        for (i in suffix.indices) {
            if (text[start + i] != suffix[i]) return false
        }
        return true
    }

    fun findLineStart(text: CharSequence, cursor: Int): Int {
        val safe = cursor.coerceIn(0, text.length)
        var i = safe
        while (i > 0 && text[i - 1] != '\n') {
            i--
        }
        return i
    }

    fun findLineEnd(text: CharSequence, cursor: Int): Int {
        val safe = cursor.coerceIn(0, text.length)
        var i = safe
        while (i < text.length && text[i] != '\n') {
            i++
        }
        return i
    }

    private fun isAsciiAlphaNum(c: Char): Boolean {
        return c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9'
    }

    private fun isCjk(c: Char): Boolean {
        val code = c.code
        return code in 0x4E00..0x9FFF ||
            code in 0x3400..0x4DBF ||
            code in 0x3040..0x30FF
    }
}
