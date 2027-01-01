package com.padkeyext.data.prefs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SimpleJsonTest {

    @Test
    fun rejectsNestingDepthBeyondMaxDepthWithoutStackOverflow() {
        // Depth == MAX_DEPTH (64) nested arrays should succeed
        val okArrays = "[".repeat(SimpleJson.MAX_DEPTH) + "1" + "]".repeat(SimpleJson.MAX_DEPTH)
        assertNotNull("Depth ${SimpleJson.MAX_DEPTH} arrays must parse", SimpleJson.parseArray(okArrays))

        // Depth == MAX_DEPTH + 1 (65) nested arrays must be cleanly rejected
        val tooDeepArrays = "[".repeat(SimpleJson.MAX_DEPTH + 1) + "1" + "]".repeat(SimpleJson.MAX_DEPTH + 1)
        assertNull("Depth ${SimpleJson.MAX_DEPTH + 1} arrays must be rejected", SimpleJson.parseArray(tooDeepArrays))

        // Depth == MAX_DEPTH nested objects should succeed
        val okObjects = "{\"a\":".repeat(SimpleJson.MAX_DEPTH) + "true" + "}".repeat(SimpleJson.MAX_DEPTH)
        assertNotNull("Depth ${SimpleJson.MAX_DEPTH} objects must parse", SimpleJson.parseObject(okObjects))

        // Depth == MAX_DEPTH + 1 nested objects must be rejected
        val tooDeepObjects = "{\"a\":".repeat(SimpleJson.MAX_DEPTH + 1) + "true" + "}".repeat(SimpleJson.MAX_DEPTH + 1)
        assertNull("Depth ${SimpleJson.MAX_DEPTH + 1} objects must be rejected", SimpleJson.parseObject(tooDeepObjects))

        // Malicious 10,000-level nesting must return null without throwing StackOverflowError
        val malicious = "[".repeat(10_000) + "]".repeat(10_000)
        assertNull("Malicious deep JSON must return null safely", SimpleJson.parse(malicious))
    }

    @Test
    fun handlesAllRfc8259EscapeSequencesAndRejectsMalformedEscapes() {
        val raw = """{"s":"quote:\" slash:\\ fwd:\/ bs:\b ff:\f nl:\n cr:\r tab:\t uni:\u4F60\u597D"}"""
        val obj = SimpleJson.parseObject(raw)
        assertNotNull(obj)
        assertEquals(
            "quote:\" slash:\\ fwd:/ bs:\b ff:\u000C nl:\n cr:\r tab:\t uni:你好",
            SimpleJson.optString(obj!!, "s")
        )

        // Malformed escapes & unescaped control characters must be rejected
        assertNull(SimpleJson.parseObject("""{"bad":"\u123"}"""))
        assertNull(SimpleJson.parseObject("""{"bad":"\uZZZZ"}"""))
        assertNull(SimpleJson.parseObject("""{"bad":"\q"}"""))
        assertNull(SimpleJson.parseObject("{\"bad\":\"raw\nnewline\"}"))
        assertNull(SimpleJson.parseObject("{\"bad\":\"raw\u0000nul\"}"))
        assertNull(SimpleJson.parseObject("""{"unterminated":"abc"""))
    }

    @Test
    fun preservesIntegerTypesAndRawUtf8OnStringify() {
        val parsed = SimpleJson.parseObject("""{"version_code":23,"ratio":1.5,"ok":true,"empty":null,"note":"中文\n测试"}""")
        assertNotNull(parsed)
        assertTrue("version_code must stay Long, not Double", parsed!!["version_code"] is Long)
        assertEquals(23L, parsed["version_code"])
        assertEquals(23, SimpleJson.optInt(parsed, "version_code"))
        assertEquals(23L, SimpleJson.optLong(parsed, "version_code"))
        assertTrue(SimpleJson.optBoolean(parsed, "ok"))
        assertFalse(SimpleJson.optBoolean(parsed, "missing", default = false))
        assertEquals("中文\n测试", SimpleJson.optString(parsed, "note"))

        val canonical = SimpleJson.stringify(
            linkedMapOf(
                "z" to "中文\n\t\b\u000C",
                "a" to 23L,
                "b" to true,
                "c" to null
            ),
            sortKeys = true
        )
        assertEquals("""{"a":23,"b":true,"c":null,"z":"中文\n\t\b\f"}""", canonical)
    }

    @Test
    fun rejectsMalformedNumbersAndTrailingGarbage() {
        assertNull(SimpleJson.parse("-"))
        assertNull(SimpleJson.parse("1."))
        assertNull(SimpleJson.parse("1e"))
        assertNull(SimpleJson.parse("1e+"))
        assertNull(SimpleJson.parse("""{"a":1} trailing"""))
        assertNull(SimpleJson.parse("""[1,2,]"""))
        assertNull(SimpleJson.parse("""{"a":1,}"""))
    }
}
