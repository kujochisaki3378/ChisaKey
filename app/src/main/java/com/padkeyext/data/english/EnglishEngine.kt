package com.padkeyext.data.english

import com.padkeyext.data.db.AppDatabase
import com.padkeyext.data.db.UserWordEntity
import com.padkeyext.data.pinyin.ComposingDisplayInfo
import com.padkeyext.data.pinyin.ImeCandidate
import com.padkeyext.data.pinyin.PinyinBigramIndex
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.symbol.SymbolRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.ln

data class EnglishQueryResult(
    val candidates: List<ImeCandidate>,
    val displayInfo: ComposingDisplayInfo
)

/**
 * Pure-Kotlin English word completion, contraction recovery, email domain completion,
 * weighted QWERTY typo correction, user learning & next-word prediction engine.
 */
object EnglishEngine {

    private data class QwertyCoord(val x: Float, val y: Float)

    private val qwertyCoords: Array<QwertyCoord?> = arrayOfNulls<QwertyCoord>(26).apply {
        fun putRow(rowChars: String, rowY: Float, xOffset: Float) {
            rowChars.forEachIndexed { idx, ch ->
                this[ch - 'a'] = QwertyCoord(idx + xOffset, rowY)
            }
        }
        putRow("qwertyuiop", 0f, 0f)
        putRow("asdfghjkl", 1f, 0.35f)
        putRow("zxcvbnm", 2f, 0.85f)
    }

    private data class CorrectionCandidate(
        val word: String,
        val freq: Int,
        val editCost: Double,
        val extraLen: Int,
        val score: Double
    )

    val EMAIL_DOMAINS: List<String> = listOf(
        "qq.com",
        "gmail.com",
        "163.com",
        "outlook.com",
        "icloud.com",
        "foxmail.com",
        "126.com",
        "hotmail.com",
        "live.com",
        "proton.me",
        "sina.com",
        "edu.cn"
    )

    enum class AutoCapMode {
        NONE,
        SENTENCE,
        WORDS,
        ALL_CHARS
    }

    /**
     * Unambiguous proper nouns (days, months, major languages/regions, and distinctive camel-case
     * product names) that safely auto-capitalize when `enableAutoCap` is on (keeping raw input at #2).
     */
    private val AUTO_PROPER_NOUN_CASING: Map<String, String> = mapOf(
        // Days of week
        "monday" to "Monday",
        "tuesday" to "Tuesday",
        "wednesday" to "Wednesday",
        "thursday" to "Thursday",
        "friday" to "Friday",
        "saturday" to "Saturday",
        "sunday" to "Sunday",
        // Months (skip "may" and "march" because they are common lowercase verbs/nouns!)
        "january" to "January",
        "february" to "February",
        "april" to "April",
        "june" to "June",
        "july" to "July",
        "august" to "August",
        "september" to "September",
        "october" to "October",
        "november" to "November",
        "december" to "December",
        // Languages, nationalities & major places
        "english" to "English",
        "chinese" to "Chinese",
        "japanese" to "Japanese",
        "korean" to "Korean",
        "french" to "French",
        "german" to "German",
        "spanish" to "Spanish",
        "russian" to "Russian",
        "america" to "America",
        "american" to "American",
        "europe" to "Europe",
        "european" to "European",
        "asia" to "Asia",
        "asian" to "Asian",
        "beijing" to "Beijing",
        "shanghai" to "Shanghai",
        "shenzhen" to "Shenzhen",
        "guangzhou" to "Guangzhou",
        "hangzhou" to "Hangzhou",
        "tokyo" to "Tokyo",
        "london" to "London",
        "paris" to "Paris",
        "california" to "California",
        // Distinctive camel-case brands/products (never lowercase dev CLI identifiers)
        "iphone" to "iPhone",
        "ipad" to "iPad",
        "ipod" to "iPod",
        "imac" to "iMac",
        "macbook" to "MacBook",
        "macos" to "macOS",
        "ios" to "iOS",
        "airpods" to "AirPods",
        "chatgpt" to "ChatGPT",
        "openai" to "OpenAI",
        "youtube" to "YouTube",
        "linkedin" to "LinkedIn",
        "whatsapp" to "WhatsApp",
        "wechat" to "WeChat",
        "tiktok" to "TikTok",
        "playstation" to "PlayStation",
        "xbox" to "Xbox"
    )

    /**
     * Secondary proper-noun suggestions for developer/brand terms that are often typed lowercase in
     * code/CLI (`github`, `kotlin`, `android`, `python`, `chisakey`): kept at #2 so lowercase stays Top-1.
     */
    private val SECONDARY_PROPER_NOUN_CASING: Map<String, String> = mapOf(
        "china" to "China",
        "japan" to "Japan",
        "github" to "GitHub",
        "gitlab" to "GitLab",
        "google" to "Google",
        "microsoft" to "Microsoft",
        "android" to "Android",
        "windows" to "Windows",
        "linux" to "Linux",
        "kotlin" to "Kotlin",
        "python" to "Python",
        "javascript" to "JavaScript",
        "typescript" to "TypeScript",
        "chisakey" to "ChisaKey"
    )

    /**
     * Everyday modern tech terms, file extensions, protocols, and chat acronyms that must NEVER be
     * auto-corrected away from the user's exact input.
     */
    private val PROTECTED_MODERN_WORDS: Set<String> = setOf(
        // Chat & everyday acronyms
        "ok", "okay", "lol", "lmao", "rofl", "idk", "tbh", "brb", "btw", "omg", "fyi",
        "imo", "imho", "irl", "smh", "gg", "wp", "ez", "afk", "dm", "pm", "ty", "thx",
        "pls", "plz", "np", "nvm", "rn", "tldr", "asap", "diy", "faq", "aka", "eta",
        "rip", "vip", "wtf", "wth",
        // Tech, file extensions, protocols & dev tools
        "json", "yaml", "yml", "toml", "xml", "html", "htm", "css", "scss", "sql",
        "csv", "tsv", "md", "txt", "pdf", "png", "jpg", "jpeg", "webp", "gif", "svg",
        "mp3", "mp4", "mkv", "zip", "tar", "gz", "apk", "exe", "dmg", "iso",
        "api", "sdk", "jdk", "ndk", "cli", "gui", "tui", "ide", "ime", "os", "ios",
        "ip", "ipv4", "ipv6", "dns", "vpn", "ssh", "ssl", "tls", "http", "https",
        "tcp", "udp", "url", "uri", "utf", "ascii", "git", "github", "gitlab",
        "npm", "pnpm", "yarn", "pip", "adb", "wsl", "vm", "llm", "gpt", "ai", "ml",
        "nlp", "ocr", "cpu", "gpu", "npu", "ram", "rom", "ssd", "hdd", "usb", "hdmi",
        "wifi", "nfc", "gps", "led", "oled", "hdr", "fps", "dpi", "px", "dp", "sp",
        "rgb", "hex", "regex", "sudo", "chmod", "grep", "curl", "wget", "bash", "zsh",
        "kotlin", "java", "python", "rust", "golang", "typescript", "javascript",
        "react", "vue", "nextjs", "docker", "linux", "ubuntu", "macos", "windows",
        "android", "chrome", "firefox", "vscode", "figma", "notion", "slack",
        "discord", "wechat", "alipay", "chisakey"
    )

    private fun isVowel(c: Char): Boolean = c == 'a' || c == 'e' || c == 'i' || c == 'o' || c == 'u'

    private fun isPhoneticConfusable(a: Char, b: Char): Boolean {
        if (isVowel(a) && isVowel(b)) return true
        return (a == 'c' && (b == 's' || b == 'k')) ||
            (b == 'c' && (a == 's' || a == 'k')) ||
            (a == 's' && b == 'z') || (a == 'z' && b == 's') ||
            (a == 'f' && b == 'v') || (a == 'v' && b == 'f') ||
            (a == 'g' && b == 'j') || (a == 'j' && b == 'g')
    }

    /**
     * Unambiguous apostrophe-stripped contractions: not valid everyday English words on their own,
     * so when auto-correct is enabled they promote safely to Top-1 (with raw input kept at #2).
     */
    private val UNAMBIGUOUS_CONTRACTIONS: Map<String, String> = mapOf(
        "im" to "I'm",
        "ive" to "I've",
        "dont" to "don't",
        "doesnt" to "doesn't",
        "didnt" to "didn't",
        "cant" to "can't",
        "wont" to "won't",
        "isnt" to "isn't",
        "arent" to "aren't",
        "wasnt" to "wasn't",
        "werent" to "weren't",
        "havent" to "haven't",
        "hasnt" to "hasn't",
        "hadnt" to "hadn't",
        "wouldnt" to "wouldn't",
        "couldnt" to "couldn't",
        "shouldnt" to "shouldn't",
        "mustnt" to "mustn't",
        "neednt" to "needn't",
        "mightnt" to "mightn't",
        "youre" to "you're",
        "youve" to "you've",
        "youll" to "you'll",
        "youd" to "you'd",
        "theyre" to "they're",
        "theyve" to "they've",
        "theyll" to "they'll",
        "theyd" to "they'd",
        "weve" to "we've",
        "hes" to "he's",
        "shes" to "she's",
        "thats" to "that's",
        "whats" to "what's",
        "whos" to "who's",
        "wheres" to "where's",
        "whens" to "when's",
        "whys" to "why's",
        "hows" to "how's",
        "theres" to "there's",
        "heres" to "here's",
        "lets" to "let's",
        "aint" to "ain't",
        "itll" to "it'll",
        "thatll" to "that'll",
        "oclock" to "o'clock",
        "yall" to "y'all"
    )

    /**
     * Ambiguous contractions whose bare form is also a common real word (`well`, `were`, `its`, `ill`, `id`):
     * offered right behind Top-1 so real words are never hijacked.
     */
    private val AMBIGUOUS_CONTRACTIONS: Map<String, String> = mapOf(
        "were" to "we're",
        "well" to "we'll",
        "ill" to "I'll",
        "id" to "I'd",
        "its" to "it's",
        "hell" to "he'll",
        "shell" to "she'll",
        "wed" to "we'd",
        "shed" to "she'd"
    )

    private val BUILTIN_NEXT_WORD_SEEDS: Map<String, List<String>> = mapOf(
        "i" to listOf("am", "have", "think", "know", "will", "would", "can", "don't", "want", "was"),
        "i'm" to listOf("not", "so", "sorry", "sure", "going", "good", "fine", "just"),
        "i've" to listOf("been", "got", "never", "already", "seen"),
        "i'll" to listOf("be", "let", "check", "send", "see", "get"),
        "you" to listOf("are", "can", "have", "know", "want", "too", "soon", "guys"),
        "you're" to listOf("welcome", "right", "not", "so", "going"),
        "thank" to listOf("you", "god"),
        "thanks" to listOf("for", "so", "a", "again"),
        "good" to listOf("morning", "night", "afternoon", "evening", "luck", "job", "idea", "point"),
        "how" to listOf("are", "about", "much", "many", "long", "do", "did", "to"),
        "see" to listOf("you", "if", "what", "that", "it"),
        "looking" to listOf("forward", "for", "at", "good"),
        "look" to listOf("at", "for", "like", "forward"),
        "have" to listOf("a", "to", "been", "you", "not", "any"),
        "don't" to listOf("know", "worry", "think", "have", "want", "like", "mind"),
        "can't" to listOf("wait", "believe", "even", "find", "do"),
        "can" to listOf("you", "I", "we", "be", "not", "do"),
        "could" to listOf("you", "be", "have", "not"),
        "would" to listOf("you", "like", "be", "have", "love"),
        "should" to listOf("be", "I", "we", "have"),
        "will" to listOf("be", "you", "have", "do", "let"),
        "it's" to listOf("a", "not", "okay", "fine", "good", "great", "been"),
        "that's" to listOf("great", "good", "right", "true", "fine", "why", "awesome"),
        "there" to listOf("is", "are", "was", "were"),
        "here" to listOf("is", "are", "you", "we"),
        "let" to listOf("me", "us", "you", "it"),
        "let's" to listOf("go", "see", "do", "get", "try"),
        "happy" to listOf("birthday", "new", "to"),
        "best" to listOf("regards", "wishes", "way", "of"),
        "no" to listOf("problem", "worries", "way", "thanks", "one"),
        "of" to listOf("course", "the", "my", "this", "all"),
        "in" to listOf("the", "a", "my", "this", "case"),
        "on" to listOf("the", "my", "it", "time"),
        "at" to listOf("the", "least", "all", "first"),
        "for" to listOf("the", "you", "me", "a", "now"),
        "to" to listOf("be", "do", "the", "get", "go", "see", "you"),
        "with" to listOf("you", "the", "me", "my", "a"),
        "are" to listOf("you", "we", "they", "not"),
        "do" to listOf("you", "not", "it", "that"),
        "did" to listOf("you", "not", "it", "that"),
        "going" to listOf("to", "on", "well"),
        "want" to listOf("to", "a", "some", "it"),
        "need" to listOf("to", "a", "some", "help"),
        "used" to listOf("to", "for"),
        "able" to listOf("to"),
        "nice" to listOf("to", "job", "work"),
        "welcome" to listOf("to", "back"),
        "sorry" to listOf("for", "about", "to", "I"),
        "please" to listOf("let", "help", "send", "check", "wait"),
        "just" to listOf("a", "want", "wanted", "let", "now", "in"),
        "right" to listOf("now", "here", "away"),
        "as" to listOf("soon", "well", "a"),
        "so" to listOf("much", "good", "sorry", "far", "many"),
        "very" to listOf("much", "good", "nice", "well"),
        "too" to listOf("much", "many", "bad", "late"),
        "a" to listOf("lot", "good", "few", "little", "bit", "great"),
        "make" to listOf("sure", "it", "a", "sense"),
        "take" to listOf("care", "a", "it", "your"),
        "sounds" to listOf("good", "great", "like"),
        "got" to listOf("it", "to", "a"),
        "never" to listOf("mind", "been", "seen"),
        "by" to listOf("the", "way"),
        "not" to listOf("sure", "yet", "really", "at", "a")
    )

    // In-memory cache of user-learned English words (code = lowercase, value = Pair(casedWord, useCount))
    private val userWords = ConcurrentHashMap<String, Pair<String, Int>>()

    fun updateUserWords(entities: List<UserWordEntity>) {
        val next = HashMap<String, Pair<String, Int>>(64)
        for (e in entities) {
            if (isAsciiEnglishWord(e.word)) {
                val key = e.code.trim().lowercase()
                if (key.length >= 2 && key.all { it in 'a'..'z' || it == '\'' }) {
                    val prev = next[key]
                    val score = e.useCount + if (e.isCustom) 50 else 0
                    if (prev == null || score > prev.second) {
                        next[key] = e.word to score
                    }
                }
            }
        }
        userWords.clear()
        userWords.putAll(next)
    }

    internal fun clearUserWordsForTest() {
        userWords.clear()
    }

    fun recordSelectionAsync(
        word: String,
        prevEnglishWord: String,
        scope: CoroutineScope,
        database: AppDatabase
    ) {
        val trimmed = word.trim()
        if (trimmed.length !in 2..32 || !isAsciiEnglishWord(trimmed)) return
        val key = trimmed.lowercase()
        val prevCount = userWords[key]?.second ?: 0
        userWords[key] = trimmed to (prevCount + 1)

        val prevKey = prevEnglishWord.trim().lowercase()
        scope.launch(Dispatchers.IO) {
            runCatching {
                val now = System.currentTimeMillis()
                val dao = database.userWordDao()
                val existing = dao.findExact(key, trimmed)
                if (existing != null) {
                    dao.upsert(
                        existing.copy(
                            useCount = existing.useCount + 1,
                            weight = (existing.weight + 500).coerceAtMost(200_000),
                            lastUsedAt = now
                        )
                    )
                } else {
                    dao.upsert(
                        UserWordEntity(
                            code = key,
                            word = trimmed,
                            weight = 50_000,
                            useCount = 1,
                            lastUsedAt = now,
                            isCustom = false
                        )
                    )
                }
            }
            if (prevKey.length >= 1 && isAsciiEnglishWord(prevKey)) {
                PinyinBigramIndex.recordUserEnglishBigram(prevKey, trimmed, scope, database)
            }
        }
    }

    fun isAsciiEnglishWord(word: String): Boolean {
        if (word.isEmpty()) return false
        var hasLetter = false
        for (ch in word) {
            if (ch in 'a'..'z' || ch in 'A'..'Z') {
                hasLetter = true
            } else if (ch != '\'' && ch != '-') {
                return false
            }
        }
        return hasLetter
    }

    /** Extracts the last ASCII English word immediately before the cursor (skipping trailing spaces). */
    fun extractLastEnglishWord(contextBeforeCursor: CharSequence?): String {
        if (contextBeforeCursor.isNullOrEmpty()) return ""
        var end = contextBeforeCursor.length
        while (end > 0 && contextBeforeCursor[end - 1].isWhitespace()) end--
        if (end <= 0) return ""
        var start = end
        while (start > 0) {
            val ch = contextBeforeCursor[start - 1]
            if (ch in 'a'..'z' || ch in 'A'..'Z' || ch == '\'') start-- else break
        }
        if (start >= end) return ""
        val token = contextBeforeCursor.subSequence(start, end).toString()
        return if (token.any { it in 'a'..'z' || it in 'A'..'Z' }) token else ""
    }

    /** Returns true when auto-capitalization should activate in English mode under [mode]. */
    fun shouldAutoCapitalize(
        contextBeforeCursor: CharSequence?,
        mode: AutoCapMode = AutoCapMode.SENTENCE
    ): Boolean {
        return when (mode) {
            AutoCapMode.NONE -> false
            AutoCapMode.ALL_CHARS -> true
            AutoCapMode.WORDS -> {
                if (contextBeforeCursor.isNullOrEmpty()) return true
                val last = contextBeforeCursor[contextBeforeCursor.length - 1]
                last.isWhitespace() || last == '-' || last == '/' || last == '(' || last == '['
            }
            AutoCapMode.SENTENCE -> {
                if (contextBeforeCursor.isNullOrEmpty()) return true
                val str = contextBeforeCursor.toString()
                if (str.isBlank()) return true
                if (str.endsWith("\n") || str.endsWith("\r")) return true
                // Require at least one trailing space after sentence-ending punctuation (. ! ?)
                var i = str.length - 1
                var sawSpace = false
                while (i >= 0 && (str[i] == ' ' || str[i] == '\t')) {
                    sawSpace = true
                    i--
                }
                if (!sawSpace || i < 0) return false
                // Skip optional closing quotes/brackets immediately after . ! ?
                while (i >= 0 && str[i] in "\"')]}」』】") i--
                if (i < 0) return false
                str[i] == '.' || str[i] == '!' || str[i] == '?' ||
                    str[i] == '。' || str[i] == '！' || str[i] == '？'
            }
        }
    }

    /**
     * Generates email domain completions when [rawInput] looks like `local@` or `local@prefix`
     * (used in both English and Chinese input modes).
     */
    fun queryEmailCompletions(rawInput: String): List<ImeCandidate> {
        val atIdx = rawInput.indexOf('@')
        if (atIdx <= 0 || rawInput.indexOf('@', atIdx + 1) >= 0) return emptyList()
        if (rawInput.any { it.isWhitespace() }) return emptyList()
        val local = rawInput.substring(0, atIdx)
        val domainPrefix = rawInput.substring(atIdx + 1).lowercase()
        val matched = EMAIL_DOMAINS.filter { domainPrefix.isEmpty() || it.startsWith(domainPrefix) }
        val out = ArrayList<ImeCandidate>(matched.size + 1)
        val seen = HashSet<String>(matched.size + 2)
        val rawLooksComplete = '.' in domainPrefix && domainPrefix.substringAfterLast('.').length >= 2
        if (rawLooksComplete && seen.add(rawInput)) {
            out.add(ImeCandidate(text = rawInput, commitText = rawInput, annotation = "邮箱", consumedLength = rawInput.length))
        }
        for (domain in matched) {
            val full = "$local@$domain"
            if (seen.add(full)) {
                out.add(ImeCandidate(text = full, commitText = full, annotation = "邮箱", consumedLength = rawInput.length))
            }
        }
        if (seen.add(rawInput)) {
            out.add(ImeCandidate(text = rawInput, commitText = rawInput, annotation = "直出", consumedLength = rawInput.length))
        }
        return out
    }

    fun queryNextWordPredictions(contextBeforeCursor: CharSequence?, limit: Int = 10): List<ImeCandidate> {
        val prev = extractLastEnglishWord(contextBeforeCursor)
        if (prev.isEmpty()) return emptyList()
        val prevLower = prev.lowercase()
        val out = ArrayList<ImeCandidate>(limit)
        val seen = HashSet<String>(limit * 2)

        // 1. User-learned English bigrams first
        for ((nextWord, _) in PinyinBigramIndex.lookupUserNextWords(prevLower, limit = limit)) {
            if (isAsciiEnglishWord(nextWord) && seen.add(nextWord.lowercase())) {
                out.add(ImeCandidate(text = nextWord, commitText = nextWord, consumedLength = 0))
                if (out.size >= limit) return out
            }
        }
        // 2. Built-in conversational seeds + 16K-trigger offline English bigram table
        fun appendNext(nextWord: String) {
            if (out.size < limit && seen.add(nextWord.lowercase())) {
                out.add(ImeCandidate(text = nextWord, commitText = nextWord, consumedLength = 0))
            }
        }
        BUILTIN_NEXT_WORD_SEEDS[prevLower]?.forEach(::appendNext)
        EnglishBigramIndex.lookupNextWords(prevLower)?.forEach(::appendNext)
        return out
    }

    fun qwertySubCost(a: Char, b: Char): Double {
        if (a == b) return 0.0
        val ia = a - 'a'
        val ib = b - 'a'
        if (ia !in 0..25 || ib !in 0..25) return 1.55
        val ca = qwertyCoords[ia] ?: return 1.55
        val cb = qwertyCoords[ib] ?: return 1.55
        val dist = hypot((ca.x - cb.x).toDouble(), (ca.y - cb.y).toDouble())
        return when {
            dist <= 1.35 -> 0.75
            isPhoneticConfusable(a, b) -> 0.95
            dist <= 2.25 -> 1.15
            else -> 1.55
        }
    }

    fun applyCasing(template: String, word: String): String {
        if (word.isEmpty()) return word
        if (template.length >= 2 && template.all { !it.isLetter() || it.isUpperCase() } && template.any { it.isLetter() }) {
            return word.uppercase()
        }
        if (template.firstOrNull()?.isUpperCase() == true) {
            return word.replaceFirstChar { if (it.isLowerCase()) it.titlecaseChar() else it }
        }
        return word
    }

    private fun applyContractionCasing(template: String, contraction: String): String {
        if (template.length >= 2 && template.all { !it.isLetter() || it.isUpperCase() } && template.any { it.isLetter() }) {
            return contraction.uppercase()
        }
        if (contraction.startsWith("I'")) return contraction
        return applyCasing(template, contraction)
    }

    fun queryAll(
        rawInput: String,
        enableAutoCorrect: Boolean = AppPrefs.settings.value.enableEnglishAutoCorrect,
        enableAutoCap: Boolean = AppPrefs.settings.value.enableEnglishAutoCap
    ): EnglishQueryResult {
        if (rawInput.isEmpty()) {
            return EnglishQueryResult(emptyList(), ComposingDisplayInfo(""))
        }

        // Email domain auto-completion (`user@` -> `user@qq.com`, `user@gmail.com`, ...)
        if ('@' in rawInput) {
            val emailCands = queryEmailCompletions(rawInput)
            if (emailCands.isNotEmpty()) {
                return EnglishQueryResult(emailCands, ComposingDisplayInfo(rawInput))
            }
        }

        val lower = rawInput.lowercase()
        val consumed = rawInput.length
        val out = ArrayList<ImeCandidate>(16)
        val seen = HashSet<String>(24)

        fun addCandidate(text: String) {
            if (text.isNotEmpty() && seen.add(text) && out.size < 16) {
                out.add(ImeCandidate(text = text, consumedLength = consumed))
            }
        }

        val exactFreq = EnglishDictIndex.frequencyOf(lower)
        val completions = EnglishDictIndex.lookupPrefix(lower, limit = 16)
        val userPrefixHits = userWords.entries
            .filter { it.key.startsWith(lower) }
            .sortedByDescending { it.value.second }
            .map { applyCasing(rawInput, it.value.first) }
            .take(4)

        val unambiguousContraction = UNAMBIGUOUS_CONTRACTIONS[lower]?.let { applyContractionCasing(rawInput, it) }
        val ambiguousContraction = AMBIGUOUS_CONTRACTIONS[lower]?.let { applyContractionCasing(rawInput, it) }

        val autoProperNoun = if (enableAutoCap && rawInput == lower) AUTO_PROPER_NOUN_CASING[lower] else null
        val secondaryProperNoun = if (enableAutoCap && rawInput == lower) SECONDARY_PROPER_NOUN_CASING[lower] else null

        val isProtectedWord = lower in PROTECTED_MODERN_WORDS || autoProperNoun != null
        val allowCorrections = !isProtectedWord &&
            unambiguousContraction == null &&
            exactFreq < 2_500 &&
            lower.length in 3..24 &&
            lower.all { it in 'a'..'z' }
        val corrections = if (allowCorrections) {
            val minCorrectionFreq = maxOf(exactFreq * 20, 1)
            findCorrections(
                lower = lower,
                minFreq = minCorrectionFreq,
                sparseExactCompletions = completions.size < 4
            )
        } else {
            emptyList()
        }

        var correctedHint = ""
        val topCorr = corrections.firstOrNull()
        val topCompletionFreq = completions.firstOrNull()?.freq?.toLong() ?: 0L
        val highConfidenceCorrection = topCorr != null && when (lower.length) {
            3 -> exactFreq == 0 && topCorr.editCost <= 0.90 && topCorr.extraLen == 0 && topCorr.freq >= 50_000 &&
                (completions.isEmpty() || topCorr.freq.toLong() > topCompletionFreq * 25L)
            4 -> exactFreq == 0 && topCorr.editCost <= 1.00 && topCorr.extraLen == 0 && topCorr.freq >= 8_000 &&
                (completions.isEmpty() || topCorr.freq.toLong() > topCompletionFreq * 20L)
            else -> exactFreq < 500 &&
                topCorr.freq.toLong() > maxOf(exactFreq.toLong() * 50L, 1L) && (
                (completions.isEmpty() && topCorr.editCost <= 1.25 && topCorr.freq >= 800) ||
                    (topCorr.editCost <= 0.95 && topCorr.extraLen == 0 && topCorr.freq >= 5_000 &&
                        topCorr.freq.toLong() > topCompletionFreq * 20L)
                )
        }

        when {
            rawInput == "i" && enableAutoCorrect -> {
                addCandidate("I")
                addCandidate("i")
                addCandidate("I'm")
                addCandidate("I've")
            }
            rawInput == "i" -> {
                addCandidate("i")
                addCandidate("I")
            }
            autoProperNoun != null -> {
                correctedHint = autoProperNoun
                addCandidate(autoProperNoun)
                addCandidate(rawInput)
            }
            unambiguousContraction != null && enableAutoCorrect -> {
                correctedHint = unambiguousContraction
                addCandidate(unambiguousContraction)
                addCandidate(rawInput)
            }
            highConfidenceCorrection && enableAutoCorrect -> {
                val promoted = applyCasing(rawInput, topCorr!!.word)
                correctedHint = promoted
                addCandidate(promoted)
                addCandidate(rawInput)
            }
            else -> {
                addCandidate(rawInput)
                if (secondaryProperNoun != null) {
                    addCandidate(secondaryProperNoun)
                }
                if (unambiguousContraction != null) {
                    addCandidate(unambiguousContraction)
                }
            }
        }

        if (ambiguousContraction != null) {
            addCandidate(ambiguousContraction)
        }
        for (uw in userPrefixHits) {
            addCandidate(uw)
        }

        if (completions.isNotEmpty()) {
            if (highConfidenceCorrection) {
                val topWord = topCorr?.word
                if (correctedHint.isEmpty() && topWord != null) {
                    correctedHint = applyCasing(rawInput, topWord)
                }
                for (c in corrections.take(4)) {
                    addCandidate(applyCasing(rawInput, c.word))
                }
                for (item in completions) {
                    if (out.size >= 16) break
                    addCandidate(applyCasing(rawInput, item.word))
                }
            } else {
                for (item in completions) {
                    if (out.size >= 16) break
                    addCandidate(applyCasing(rawInput, item.word))
                }
                for (c in corrections.take(4)) {
                    if (out.size >= 16) break
                    addCandidate(applyCasing(rawInput, c.word))
                }
            }
        } else if (corrections.isNotEmpty()) {
            if (correctedHint.isEmpty()) {
                correctedHint = applyCasing(rawInput, corrections[0].word)
            }
            for (c in corrections.take(6)) {
                addCandidate(applyCasing(rawInput, c.word))
            }
        }

        val directSymbols = SymbolRepository.matchDirectSymbols(lower, englishMode = true)
        if (directSymbols.isNotEmpty()) {
            var insertIdx = minOf(2, out.size)
            for (sym in directSymbols.take(2)) {
                if (seen.add(sym.symbol)) {
                    out.add(
                        insertIdx,
                        ImeCandidate(
                            text = sym.symbol,
                            commitText = sym.symbol,
                            annotation = sym.name,
                            consumedLength = consumed,
                            isSymbol = true
                        )
                    )
                    insertIdx++
                }
            }
            if (out.size > 16) {
                out.subList(16, out.size).clear()
            }
        }

        return EnglishQueryResult(
            candidates = out,
            displayInfo = ComposingDisplayInfo(
                displayText = rawInput,
                correctedHint = correctedHint
            )
        )
    }

    private fun computeScore(word: String, freq: Int, editCost: Double, extraLen: Int, inputFirst: Char): Double {
        val firstPenalty = if (word[0] != inputFirst) 1.1 else 0.0
        return ln(freq + 1.0) * 1.15 - editCost * 5.2 - extraLen * 0.35 - firstPenalty
    }

    private fun findCorrections(
        lower: String,
        minFreq: Int,
        sparseExactCompletions: Boolean
    ): List<CorrectionCandidate> {
        val best = HashMap<String, CorrectionCandidate>(32)
        val inputFirst = lower[0]

        fun record(word: String, freq: Int, editCost: Double, extraLen: Int) {
            if (word == lower || freq < minFreq) return
            val existing = best[word]
            if (existing != null && (existing.editCost < editCost || (existing.editCost == editCost && existing.extraLen <= extraLen))) {
                return
            }
            val score = computeScore(word, freq, editCost, extraLen, inputFirst)
            best[word] = CorrectionCandidate(word, freq, editCost, extraLen, score)
        }

        fun checkOneEdit(cand: String, editCost: Double) {
            if (cand == lower) return
            val freq = EnglishDictIndex.frequencyOf(cand)
            if (freq >= minFreq) {
                record(cand, freq, editCost, extraLen = 0)
            }
        }

        val chars = lower.toCharArray()
        val len = chars.size

        // 1. Adjacent character transposition (cost 0.80)
        for (i in 0 until len - 1) {
            if (chars[i] == chars[i + 1]) continue
            val swapped = chars.copyOf().apply {
                val tmp = this[i]
                this[i] = this[i + 1]
                this[i + 1] = tmp
            }.concatToString()
            checkOneEdit(swapped, editCost = 0.80)
        }

        // 2. Single extra character deletion (0.70 if duplicate, 0.90 otherwise)
        if (len >= 3) {
            for (i in 0 until len) {
                val isDup = (i > 0 && chars[i] == chars[i - 1]) || (i + 1 < len && chars[i] == chars[i + 1])
                val deleted = buildString(len - 1) {
                    append(chars, 0, i)
                    if (i + 1 < len) append(chars, i + 1, len - (i + 1))
                }
                checkOneEdit(deleted, editCost = if (isDup) 0.70 else 0.90)
            }
        }

        // 3. Full alphabet a..z single character insertion at every index 0..len
        for (i in 0..len) {
            for (ch in 'a'..'z') {
                val isDup = (i > 0 && ch == chars[i - 1]) || (i < len && ch == chars[i])
                val inserted = buildString(len + 1) {
                    append(chars, 0, i)
                    append(ch)
                    if (i < len) append(chars, i, len - i)
                }
                checkOneEdit(inserted, editCost = if (isDup) 0.65 else 0.85)
            }
        }

        // 4. Full alphabet a..z single character substitution with QWERTY distance cost
        for (i in 0 until len) {
            val orig = chars[i]
            for (ch in 'a'..'z') {
                if (ch == orig) continue
                val replaced = chars.copyOf().apply { this[i] = ch }.concatToString()
                checkOneEdit(replaced, editCost = qwertySubCost(orig, ch))
            }
        }

        // 5. Prefix-slice Weighted Damerau-Levenshtein (2-edit full words for len >= 5 + 1-edit fuzzy prefixes for len >= 4)
        if (len >= 4) {
            val maxColsCap = 28
            val rowPrev2 = DoubleArray(maxColsCap)
            val rowPrev1 = DoubleArray(maxColsCap)
            val rowCurr = DoubleArray(maxColsCap)

            fun scanSlice(prefix2: String) {
                EnglishDictIndex.forEachInPrefixRange(prefix2, maxScan = 16_000) { word, freq ->
                    if (freq < minFreq || word == lower) return@forEachInPrefixRange
                    val wLen = word.length
                    val canFull2Edit = len >= 5 && abs(wLen - len) <= 2
                    val canFuzzyPrefix = sparseExactCompletions && wLen > len
                    if (!canFull2Edit && !canFuzzyPrefix) return@forEachInPrefixRange

                    val cols = minOf(wLen, len + 2, maxColsCap - 1)
                    if (cols < len - 1) return@forEachInPrefixRange

                    rowPrev1[0] = 0.0
                    for (j in 1..cols) {
                        val isDup = j >= 2 && word[j - 1] == word[j - 2]
                        rowPrev1[j] = rowPrev1[j - 1] + (if (isDup) 0.65 else 0.85)
                    }

                    var p2 = rowPrev2
                    var p1 = rowPrev1
                    var cur = rowCurr

                    for (i in 1..len) {
                        val ai = lower[i - 1]
                        val isDelDup = i >= 2 && ai == lower[i - 2]
                        val delCost = if (isDelDup) 0.70 else 0.90
                        cur[0] = p1[0] + delCost

                        var rowMin = cur[0]
                        for (j in 1..cols) {
                            val bj = word[j - 1]
                            val subCost = qwertySubCost(ai, bj)
                            val isInsDup = j >= 2 && bj == word[j - 2]
                            val insCost = if (isInsDup) 0.65 else 0.85

                            var v = p1[j - 1] + subCost
                            val delV = p1[j] + delCost
                            if (delV < v) v = delV
                            val insV = cur[j - 1] + insCost
                            if (insV < v) v = insV

                            if (i >= 2 && j >= 2 && ai == word[j - 2] && lower[i - 2] == bj && ai != bj) {
                                val transV = p2[j - 2] + 0.80
                                if (transV < v) v = transV
                            }
                            cur[j] = v
                            if (v < rowMin) rowMin = v
                        }

                        if (rowMin > 2.35 && i < len) {
                            return@forEachInPrefixRange
                        }

                        val tmp = p2
                        p2 = p1
                        p1 = cur
                        cur = tmp
                    }

                    // p1 now holds DP row `len`
                    if (canFull2Edit && wLen <= cols) {
                        val fullCost = p1[wLen]
                        if (fullCost <= 2.2) {
                            record(word, freq, editCost = fullCost, extraLen = 0)
                            return@forEachInPrefixRange
                        }
                    }

                    if (canFuzzyPrefix) {
                        val jStart = maxOf(1, len - 1)
                        val jEnd = minOf(cols, len + 1, wLen - 1)
                        var bestPrefCost = Double.POSITIVE_INFINITY
                        var bestJ = -1
                        for (j in jStart..jEnd) {
                            val c = p1[j]
                            if (c < bestPrefCost) {
                                bestPrefCost = c
                                bestJ = j
                            }
                        }
                        if (bestJ > 0 && bestPrefCost <= 1.20) {
                            record(word, freq, editCost = bestPrefCost, extraLen = wLen - bestJ)
                        }
                    }
                }
            }

            scanSlice(lower.substring(0, 2))
            if (lower[0] != lower[1] && best.size < 4) {
                scanSlice(charArrayOf(lower[1], lower[0]).concatToString())
            }
        }

        return best.values.sortedWith(
            compareByDescending<CorrectionCandidate> { it.score }
                .thenBy { it.editCost }
                .thenByDescending { it.freq }
                .thenBy { it.word }
        )
    }
}
