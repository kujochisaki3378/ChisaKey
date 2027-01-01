package com.padkeyext.data.pinyin

import com.padkeyext.data.prefs.ChineseKeyLayout
import com.padkeyext.data.symbol.CustomVGroupItem
import java.text.DecimalFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.ServiceLoader
import kotlin.math.abs
import kotlin.math.roundToLong

data class VModeSymbolItem(
    val symbol: String,
    val name: String
)

data class VModeCustomHit(
    val groupTitle: String,
    val groupPrefix: String,
    val item: CustomVGroupItem
)

/**
 * Pluggable symbol/custom-V-group lookup provider decoupling [VModeEngine] in `:core-engine`
 * from `:app`-layer repositories and Room entities.
 */
interface VModeDataProvider {
    fun searchCustomVByPrefix(sub: String, limit: Int): List<VModeCustomHit> = emptyList()
    fun searchAllCustomVItems(query: String, limit: Int): List<VModeCustomHit> = emptyList()
    fun searchKaomoji(
        query: String,
        usageMap: Map<String, Any>,
        nowMs: Long,
        limit: Int,
        compactLayout: ChineseKeyLayout = ChineseKeyLayout.QWERTY_26
    ): List<VModeSymbolItem> = emptyList()

    fun searchEmoji(
        query: String,
        usageMap: Map<String, Any>,
        nowMs: Long,
        limit: Int,
        compactLayout: ChineseKeyLayout = ChineseKeyLayout.QWERTY_26
    ): List<VModeSymbolItem> = emptyList()

    fun searchCuratedSymbols(
        query: String,
        usageMap: Map<String, Any>,
        nowMs: Long,
        limit: Int
    ): List<VModeSymbolItem> = emptyList()
}

object EmptyVModeDataProvider : VModeDataProvider

/**
 * Unified inline 'v' quick-input mode (Chinese pinyin has no syllables starting with 'v'):
 * - v + y... : Kaomoji inline quick search
 * - v + b... : Emoji inline quick search
 * - v + c... : Chemical formula quick input
 * - v + f... : Curated symbol quick search
 * - v + date / rq / time / sj / xq : Date, time, weekday quick formats
 * - v + digits / arithmetic : Chinese lower/upper financial numerals, circled numbers, calculator
 */
object VModeEngine {

    @Volatile
    var dataProvider: VModeDataProvider =
        ServiceLoader.load(VModeDataProvider::class.java).firstOrNull() ?: EmptyVModeDataProvider

    private val numberRegex = Regex("^\\d+(\\.\\d+)?$")
    private val mathCharsRegex = Regex("^[0-9.+\\-*/()\\s]+$")

    private val lowerDigits = arrayOf("零", "一", "二", "三", "四", "五", "六", "七", "八", "九")
    private val upperDigits = arrayOf("零", "壹", "贰", "叁", "肆", "伍", "陆", "柒", "捌", "玖")
    private val lowerUnits = arrayOf("", "十", "百", "千")
    private val upperUnits = arrayOf("", "拾", "佰", "仟")
    private val bigUnits = arrayOf("", "万", "亿", "兆")

    private val circledOneToTwenty = arrayOf(
        "①", "②", "③", "④", "⑤", "⑥", "⑦", "⑧", "⑨", "⑩",
        "⑪", "⑫", "⑬", "⑭", "⑮", "⑯", "⑰", "⑱", "⑲", "⑳"
    )
    private val romanOneToTen = arrayOf("Ⅰ", "Ⅱ", "Ⅲ", "Ⅳ", "Ⅴ", "Ⅵ", "Ⅶ", "Ⅷ", "Ⅸ", "Ⅹ")

    fun shouldAcceptDigitOrMathKey(raw: String, ch: Char): Boolean {
        if (!raw.startsWith("v", ignoreCase = true)) return false
        if (raw.equals("v", ignoreCase = true) && (ch == 'c' || ch == 'C')) {
            return true
        }
        if (ChemFormulaEngine.isChemModeRaw(raw)) {
            return ChemFormulaEngine.shouldAcceptChemChar(raw, ch)
        }
        if (ch in "0123456789.") {
            return raw.length == 1 || raw.last() in "0123456789.+-*/("
        }
        if (ch in "+-*/()") {
            return raw.length >= 2 && raw[1] in "0123456789("
        }
        return false
    }

    fun query(
        rawInput: String,
        usageMap: Map<String, Any>,
        nowMs: Long = System.currentTimeMillis(),
        compactLayout: ChineseKeyLayout = ChineseKeyLayout.QWERTY_26,
        provider: VModeDataProvider = dataProvider
    ): PinyinQueryResult {
        val len = rawInput.length
        if (len == 0 || !rawInput.startsWith("v", ignoreCase = true)) {
            return PinyinQueryResult(emptyList(), ComposingDisplayInfo(rawInput), "")
        }

        val sub = rawInput.substring(1)
        val low = sub.lowercase(Locale.ROOT)
        val out = ArrayList<ImeCandidate>(16)

        // 0. User-defined custom V-mode prefix groups take highest priority
        val customPrefixHits = if (sub.isNotEmpty()) provider.searchCustomVByPrefix(sub, limit = 24) else emptyList()
        if (customPrefixHits.isNotEmpty()) {
            for (hit in customPrefixHits) {
                val ann = buildString {
                    append(hit.groupTitle)
                    if (hit.item.subGroup.isNotEmpty()) append("·").append(hit.item.subGroup)
                    if (hit.item.label.isNotEmpty()) append("·").append(hit.item.label)
                }
                val displayText = if (hit.item.content.length > 18 && hit.item.label.isNotEmpty()) hit.item.label else hit.item.content
                out.add(
                    ImeCandidate(
                        text = displayText,
                        commitText = hit.item.content,
                        annotation = ann,
                        consumedLength = len,
                        isSymbol = true
                    )
                )
            }
            return PinyinQueryResult(
                candidates = out,
                displayInfo = ComposingDisplayInfo(rawInput),
                cloudQuery = ""
            )
        }

        when {
            sub.isEmpty() -> {
                addDateCandidates(out, len, nowMs, limit = 2)
                addTimeCandidates(out, len, nowMs, limit = 1)
                for (hit in provider.searchAllCustomVItems("", limit = 3)) {
                    out.add(
                        ImeCandidate(
                            text = if (hit.item.content.length > 16 && hit.item.label.isNotEmpty()) hit.item.label else hit.item.content,
                            commitText = hit.item.content,
                            annotation = "v${hit.groupPrefix}",
                            consumedLength = len,
                            isSymbol = true
                        )
                    )
                }
                val shortcuts = provider.searchKaomoji("", usageMap, nowMs, limit = 2) +
                    provider.searchEmoji("", usageMap, nowMs, limit = 3)
                for (entry in shortcuts) {
                    if (out.size >= 8) break
                    val isMulti = entry.symbol.contains('\n')
                    out.add(
                        ImeCandidate(
                            text = if (isMulti) entry.name else entry.symbol,
                            commitText = entry.symbol,
                            annotation = if (isMulti) "多行" else if (entry.name != entry.symbol) entry.name else "",
                            consumedLength = len,
                            isSymbol = true
                        )
                    )
                }
            }

            low.startsWith("y") -> {
                val q = sub.substring(1)
                val entries = provider.searchKaomoji(q, usageMap, nowMs, limit = 24, compactLayout = compactLayout)
                for (entry in entries) {
                    val isMulti = entry.symbol.contains('\n')
                    out.add(
                        ImeCandidate(
                            text = if (isMulti) entry.name else entry.symbol,
                            commitText = entry.symbol,
                            annotation = if (isMulti) "多行" else if (entry.name != entry.symbol) entry.name else "",
                            consumedLength = len,
                            isSymbol = true
                        )
                    )
                }
            }

            low.startsWith("b") -> {
                val q = sub.substring(1)
                val entries = provider.searchEmoji(q, usageMap, nowMs, limit = 24, compactLayout = compactLayout)
                for (entry in entries) {
                    out.add(
                        ImeCandidate(
                            text = entry.symbol,
                            commitText = entry.symbol,
                            annotation = entry.name,
                            consumedLength = len,
                            isSymbol = true
                        )
                    )
                }
            }

            low.startsWith("c") -> {
                out.addAll(ChemFormulaEngine.query(rawInput))
            }

            low.startsWith("f") -> {
                val q = sub.substring(1)
                val entries = provider.searchCuratedSymbols(q, usageMap, nowMs, limit = 24)
                for (entry in entries) {
                    out.add(
                        ImeCandidate(
                            text = entry.symbol,
                            commitText = entry.symbol,
                            annotation = entry.name,
                            consumedLength = len,
                            isSymbol = true
                        )
                    )
                }
            }

            isDateQuery(low) -> {
                addDateCandidates(out, len, nowMs, limit = 8)
            }

            isTimeQuery(low) -> {
                addTimeCandidates(out, len, nowMs, limit = 8)
            }

            numberRegex.matches(sub) -> {
                addNumberCandidates(out, sub, len)
            }

            mathCharsRegex.matches(sub) && sub.any { it.isDigit() } -> {
                val eval = evaluateExpression(sub)
                if (eval != null) {
                    val formatted = formatDouble(eval)
                    out.add(ImeCandidate(text = formatted, consumedLength = len))
                    val prettyExpr = sub.replace("*", "×").replace("/", "÷")
                    out.add(ImeCandidate(text = "$prettyExpr=$formatted", consumedLength = len))
                    if (abs(eval - eval.roundToLong()) < 1e-9 && abs(eval) < 1e12) {
                        val intVal = eval.roundToLong()
                        if (intVal >= 0) {
                            out.add(
                                ImeCandidate(
                                    text = intToChinese(intVal, upper = true),
                                    annotation = "大写",
                                    consumedLength = len
                                )
                            )
                        }
                    }
                }
            }
        }

        if (sub.isNotEmpty()) {
            val crossHits = provider.searchAllCustomVItems(sub, limit = 20)
            val exactCross = crossHits.filter { hit -> hit.item.effectiveTriggers().any { it.equals(low, ignoreCase = true) } }
            val toInsert = if (out.isEmpty()) crossHits else exactCross
            if (toInsert.isNotEmpty()) {
                val existingCommits = out.mapTo(HashSet()) { it.commitText }
                val prepended = ArrayList<ImeCandidate>(toInsert.size)
                for (hit in toInsert) {
                    if (existingCommits.add(hit.item.content)) {
                        val ann = buildString {
                            append(hit.groupTitle)
                            if (hit.item.subGroup.isNotEmpty()) append("·").append(hit.item.subGroup)
                            if (hit.item.label.isNotEmpty()) append("·").append(hit.item.label)
                        }
                        val displayText = if (hit.item.content.length > 18 && hit.item.label.isNotEmpty()) hit.item.label else hit.item.content
                        prepended.add(
                            ImeCandidate(
                                text = displayText,
                                commitText = hit.item.content,
                                annotation = ann,
                                consumedLength = len,
                                isSymbol = true
                            )
                        )
                    }
                }
                if (prepended.isNotEmpty()) {
                    out.addAll(0, prepended)
                }
            }
        }

        return PinyinQueryResult(
            candidates = out,
            displayInfo = ComposingDisplayInfo(displayText = rawInput),
            cloudQuery = ""
        )
    }

    private fun isDateQuery(low: String): Boolean {
        return "date".startsWith(low) ||
            "rq".startsWith(low) ||
            "riqi".startsWith(low) ||
            "day".startsWith(low) ||
            "week".startsWith(low) ||
            "xq".startsWith(low) ||
            "xingqi".startsWith(low)
    }

    private fun isTimeQuery(low: String): Boolean {
        return "time".startsWith(low) ||
            "sj".startsWith(low) ||
            "shijian".startsWith(low)
    }

    private fun addDateCandidates(
        out: MutableList<ImeCandidate>,
        consumedLen: Int,
        nowMs: Long,
        limit: Int
    ) {
        val date = Date(nowMs)
        val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
        val weekdays = arrayOf("星期日", "星期一", "星期二", "星期三", "星期四", "星期五", "星期六")
        val weekStr = weekdays[cal.get(Calendar.DAY_OF_WEEK) - 1]
        val items = listOf(
            SimpleDateFormat("yyyy-MM-dd", Locale.US).format(date),
            SimpleDateFormat("yyyy年M月d日", Locale.CHINA).format(date),
            SimpleDateFormat("yyyy/MM/dd", Locale.US).format(date),
            weekStr,
            SimpleDateFormat("yyyy.MM.dd", Locale.US).format(date),
            SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(date)
        )
        for (item in items.take(limit)) {
            out.add(ImeCandidate(text = item, consumedLength = consumedLen))
        }
    }

    private fun addTimeCandidates(
        out: MutableList<ImeCandidate>,
        consumedLen: Int,
        nowMs: Long,
        limit: Int
    ) {
        val date = Date(nowMs)
        val items = listOf(
            SimpleDateFormat("HH:mm", Locale.US).format(date),
            SimpleDateFormat("HH:mm:ss", Locale.US).format(date),
            SimpleDateFormat("H时m分", Locale.CHINA).format(date),
            SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(date)
        )
        for (item in items.take(limit)) {
            out.add(ImeCandidate(text = item, consumedLength = consumedLen))
        }
    }

    private fun addNumberCandidates(
        out: MutableList<ImeCandidate>,
        numStr: String,
        consumedLen: Int
    ) {
        val dotIdx = numStr.indexOf('.')
        if (dotIdx < 0) {
            val valLong = numStr.toLongOrNull()
            if (valLong != null && valLong <= 999_999_999_999L) {
                out.add(ImeCandidate(text = intToChinese(valLong, upper = false), consumedLength = consumedLen))
                out.add(ImeCandidate(text = intToChinese(valLong, upper = true), annotation = "大写", consumedLength = consumedLen))
            }
            if (valLong != null && valLong in 1L..20L) {
                out.add(ImeCandidate(text = circledOneToTwenty[(valLong - 1).toInt()], annotation = "序号", consumedLength = consumedLen))
                if (valLong in 1L..10L) {
                    out.add(ImeCandidate(text = romanOneToTen[(valLong - 1).toInt()], annotation = "罗马", consumedLength = consumedLen))
                }
            } else {
                val circledDigits = buildString {
                    for (ch in numStr) {
                        if (ch in '1'..'9') append(circledOneToTwenty[ch - '1'])
                        else if (ch == '0') append('⓪')
                    }
                }
                if (circledDigits.isNotEmpty()) {
                    out.add(ImeCandidate(text = circledDigits, consumedLength = consumedLen))
                }
            }
        } else {
            val intPartStr = numStr.substring(0, dotIdx).ifEmpty { "0" }
            val fracStr = numStr.substring(dotIdx + 1)
            val intVal = intPartStr.toLongOrNull() ?: return
            if (intVal > 999_999_999_999L) return

            val lowerInt = intToChinese(intVal, upper = false)
            val upperInt = intToChinese(intVal, upper = true)
            val lowerFrac = fracStr.map { lowerDigits[it - '0'] }.joinToString("")
            val upperFrac = fracStr.map { upperDigits[it - '0'] }.joinToString("")

            if (fracStr.length in 1..2) {
                val jiao = fracStr[0] - '0'
                val fen = fracStr.getOrNull(1)?.let { it - '0' } ?: 0
                val money = buildString {
                    append(upperInt).append("元")
                    if (jiao > 0) append(upperDigits[jiao]).append("角")
                    else if (fen > 0) append("零")
                    if (fen > 0) append(upperDigits[fen]).append("分")
                }
                out.add(ImeCandidate(text = money, annotation = "金额", consumedLength = consumedLen))
            }
            if (lowerFrac.isNotEmpty()) {
                out.add(ImeCandidate(text = "${lowerInt}点$lowerFrac", consumedLength = consumedLen))
                out.add(ImeCandidate(text = "${upperInt}点$upperFrac", annotation = "大写", consumedLength = consumedLen))
            }
        }
    }

    fun intToChinese(num: Long, upper: Boolean): String {
        val digits = if (upper) upperDigits else lowerDigits
        val units = if (upper) upperUnits else lowerUnits
        if (num == 0L) return digits[0]

        val sb = StringBuilder()
        var n = num
        var groupIdx = 0
        var needZero = false

        while (n > 0) {
            val section = (n % 10_000L).toInt()
            if (section == 0) {
                if (sb.isNotEmpty()) needZero = true
            } else {
                val secStr = sectionToChinese(section, digits, units)
                val withBig = if (groupIdx > 0) secStr + bigUnits[groupIdx] else secStr
                if (needZero) {
                    sb.insert(0, digits[0])
                    needZero = false
                }
                sb.insert(0, withBig)
                if (section < 1000 && (n / 10_000L) > 0) {
                    needZero = true
                }
            }
            n /= 10_000L
            groupIdx++
        }

        val res = sb.toString()
        if (!upper && res.startsWith("一十")) {
            return res.substring(1)
        }
        return res
    }

    private fun sectionToChinese(sec: Int, digits: Array<String>, units: Array<String>): String {
        val sb = StringBuilder()
        var s = sec
        var unitPos = 0
        var zero = true
        while (s > 0) {
            val v = s % 10
            if (v == 0) {
                if (!zero) {
                    zero = true
                    sb.insert(0, digits[0])
                }
            } else {
                zero = false
                sb.insert(0, digits[v] + units[unitPos])
            }
            unitPos++
            s /= 10
        }
        return sb.toString()
    }

    fun evaluateExpression(expr: String): Double? {
        val clean = expr.replace(" ", "")
        if (clean.isEmpty()) return null
        val parser = ExprParser(clean)
        val result = parser.parseExpr() ?: return null
        if (!parser.isAtEnd() || !result.isFinite()) return null
        return result
    }

    private fun formatDouble(v: Double): String {
        val rounded = v.roundToLong()
        if (abs(v - rounded) < 1e-9) {
            return rounded.toString()
        }
        return DecimalFormat("#.######").format(v)
    }

    private class ExprParser(private val s: String) {
        private var pos = 0

        fun isAtEnd(): Boolean = pos >= s.length

        private fun peek(): Char? = if (pos < s.length) s[pos] else null

        fun parseExpr(): Double? {
            var left = parseTerm() ?: return null
            while (true) {
                when (peek()) {
                    '+' -> {
                        pos++
                        val right = parseTerm() ?: return null
                        left += right
                    }
                    '-' -> {
                        pos++
                        val right = parseTerm() ?: return null
                        left -= right
                    }
                    else -> return left
                }
            }
        }

        private fun parseTerm(): Double? {
            var left = parseFactor() ?: return null
            while (true) {
                when (peek()) {
                    '*' -> {
                        pos++
                        val right = parseFactor() ?: return null
                        left *= right
                    }
                    '/' -> {
                        pos++
                        val right = parseFactor() ?: return null
                        if (abs(right) < 1e-12) return null
                        left /= right
                    }
                    else -> return left
                }
            }
        }

        private fun parseFactor(): Double? {
            return when (peek()) {
                '+' -> {
                    pos++
                    parseFactor()
                }
                '-' -> {
                    pos++
                    parseFactor()?.let { -it }
                }
                '(' -> {
                    pos++
                    val inside = parseExpr() ?: return null
                    if (peek() != ')') return null
                    pos++
                    inside
                }
                else -> {
                    val start = pos
                    var hasDot = false
                    while (pos < s.length) {
                        val c = s[pos]
                        if (c.isDigit()) {
                            pos++
                        } else if (c == '.' && !hasDot) {
                            hasDot = true
                            pos++
                        } else {
                            break
                        }
                    }
                    if (pos == start) return null
                    s.substring(start, pos).toDoubleOrNull()
                }
            }
        }
    }
}
