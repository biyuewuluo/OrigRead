package me.ash.reader.infrastructure.translation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AiTranslationStreamParserTest {
    @Test
    fun `partial response exposes decoded text before the string is closed`() {
        val partial = parsePartialAiTranslationResponse(
            """{"translations":[{"id":0,"text":"第一段正在""",
            expectedCount = 2,
        )

        assertEquals(listOf("第一段正在", null), partial)
    }

    @Test
    fun `complete items are restored by id while a later item is still streaming`() {
        val partial = parsePartialAiTranslationResponse(
            """{"translations":[{"id":1,"text":"第二"},{"id":0,"text":"第""",
            expectedCount = 2,
        )

        assertEquals(listOf("第", "第二"), partial)
    }

    @Test
    fun `stream chunks can split escapes and unicode sequences`() {
        val raw =
            """
            {
              "translations": [
                {"id": 0, "text": "line1\n\"quoted\" \u4f60\u597d"},
                {"id": 1, "text": "done \\ end"}
              ]
            }
            """.trimIndent()
        assertEquals(listOf("line1\n\"quoted\" 你好", "done \\ end"),
            parsePartialAiTranslationResponse(raw, 2))

        val unicodePrefix = raw.substringBefore("\\u597d")
        val partial = parsePartialAiTranslationResponse(unicodePrefix, 2)
        assertEquals("line1\n\"quoted\" \u4f60", partial[0])
    }

    @Test
    fun `code fences and unknown root fields are ignored`() {
        val partial = parsePartialAiTranslationResponse(
            """
            ```json
            {"meta":{"note":"ok"},"translations":[{"text":"先文本后 id","id":0}]}
            ```
            """.trimIndent(),
            expectedCount = 1,
        )

        assertEquals(listOf("先文本后 id"), partial)
    }

    @Test
    fun `content quoting json keywords does not confuse the scanner`() {
        val partial = parsePartialAiTranslationResponse(
            """{"translations":[{"id":0,"text":"示例 {\"id\":9,\"text\":\"假\"} 完""",
            expectedCount = 1,
        )

        assertEquals(listOf("示例 {\"id\":9,\"text\":\"假\"} 完"), partial)
    }

    @Test
    fun `payload without translations array yields empty preview`() {
        val partial = parsePartialAiTranslationResponse(
            """{"message":"still thinking"}""",
            expectedCount = 2,
        )

        assertEquals(listOf<String?>(null, null), partial)
        assertNull(parsePartialAiTranslationResponse("", 1).single())
    }
}
