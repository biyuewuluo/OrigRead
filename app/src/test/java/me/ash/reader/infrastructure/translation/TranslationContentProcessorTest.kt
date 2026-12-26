package me.ash.reader.infrastructure.translation

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslationContentProcessorTest {

    @Test fun `plain text and inline nodes are wrapped and renderable`() {
        listOf("Hello world", "<span>Hello world</span>").forEach { html ->
            val prepared = processor.prepare(html)
            org.junit.Assert.assertEquals(listOf("Hello world"), prepared.texts)
            assertTrue(processor.render(prepared, listOf("你好"), TranslationDisplayMode.TRANSLATED).contains("你好"))
        }
    }
    @Test fun `empty nodes report business error`() {
        val error = org.junit.Assert.assertThrows(TranslationException::class.java) { processor.prepare("") }
        org.junit.Assert.assertEquals(TranslationErrorCode.EMPTY_CONTENT, error.code)
    }

    private val processor = TranslationContentProcessor()

    @Test
    fun `translated mode replaces readable blocks and keeps images`() {
        val prepared =
            processor.prepare(
                """
                <article>
                  <p>Hello world</p>
                  <p>Second paragraph <img src="https://example.com/a.png"></p>
                </article>
                """.trimIndent()
            )

        val result =
            processor.render(
                prepared,
                listOf("你好世界", "第二段"),
                TranslationDisplayMode.TRANSLATED,
            )

        assertTrue(result.contains("你好世界"))
        assertTrue(result.contains("第二段"))
        assertTrue(result.contains("a.png"))
        assertFalse(result.contains("Hello world"))
    }

    @Test
    fun `bilingual mode keeps original blocks and appends translations`() {
        val prepared = processor.prepare("<p>Hello world</p><blockquote>Quoted text</blockquote>")
        val result =
            processor.render(
                prepared,
                listOf("你好世界", "引用文字"),
                TranslationDisplayMode.BILINGUAL,
            )

        assertTrue(result.contains("Hello world"))
        assertTrue(result.contains("你好世界"))
        assertTrue(result.contains("origread-translation"))
    }

    @Test
    fun `progressive translated mode only replaces blocks that have arrived`() {
        val prepared = processor.prepare("<p>First</p><p>Second</p>")

        val result =
            processor.renderProgressive(
                prepared,
                listOf("第一段", null),
                TranslationDisplayMode.TRANSLATED,
            )

        assertTrue(result.contains("第一段"))
        assertFalse(result.contains("First"))
        assertTrue(result.contains("Second"))
    }

    @Test
    fun `progressive bilingual mode does not duplicate blocks without translation`() {
        val prepared = processor.prepare("<p>First</p><p>Second</p>")

        val result =
            processor.renderProgressive(
                prepared,
                listOf("第一段", null),
                TranslationDisplayMode.BILINGUAL,
            )

        assertTrue(result.contains("First"))
        assertTrue(result.contains("第一段"))
        assertTrue(result.contains("Second"))
        org.junit.Assert.assertEquals(1, "origread-translation".toRegex().findAll(result).count())
    }
}
