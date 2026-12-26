package me.ash.reader.ui.component.webview

import me.ash.reader.infrastructure.translation.TranslationDisplayMode
import me.ash.reader.infrastructure.translation.TranslationStreamUpdate
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamingTranslationTest {
    private fun update(
        blocks: List<String?> = listOf("你好", null),
        mode: TranslationDisplayMode = TranslationDisplayMode.TRANSLATED,
    ) = TranslationStreamUpdate(
        translatedTitle = "标题",
        translatedBlocks = blocks,
        displayMode = mode,
        translatedContent = "<p>你好</p>",
    )

    @Test
    fun `script embeds model output as json and writes with textContent`() {
        val script = streamingTranslationScript(update(listOf("你好 \"世界\"\n", null)))

        assertTrue(script.contains("element.textContent = text"))
        assertFalse(script.contains("innerHTML"))
        assertTrue(script.contains("你好 \\\"世界\\\"\\n"))
        assertTrue(script.contains("null"))
        assertTrue(script.contains("main article p"))
    }

    @Test
    fun `bilingual script reuses one translation node per block`() {
        val script =
            streamingTranslationScript(
                update(mode = TranslationDisplayMode.BILINGUAL)
            )

        assertTrue(script.contains("origread-translation"))
        assertTrue(script.contains("data-origread-stream-index"))
        assertTrue(script.contains("bilingual"))
    }

    @Test
    fun `applier deduplicates unchanged previews within one document generation`() {
        val applier = StreamingTranslationWebApplier()
        val preview = update()

        assertNull(applier.nextScript(preview, generation = 1, documentReady = false))
        assertFalse(applier.consumeApplied())
        assertNotNull(applier.nextScript(preview, generation = 1, documentReady = true))
        assertNull(applier.nextScript(preview, generation = 1, documentReady = true))
        assertNotNull(applier.nextScript(preview, generation = 2, documentReady = true))
        assertTrue(applier.consumeApplied())
        assertFalse(applier.consumeApplied())
    }

    @Test
    fun `untouched preview never marks dom as modified`() {
        val applier = StreamingTranslationWebApplier()

        assertNull(applier.nextScript(update(blocks = listOf(null, null)), 1, true))
        assertNull(applier.nextScript(null, 1, true))
        assertFalse(applier.consumeApplied())
    }

    @Test
    fun `line separators are escaped for older javascript engines`() {
        val script = streamingTranslationScript(update(listOf("a\u2028b\u2029c")))

        assertFalse(script.contains("\u2028"))
        assertFalse(script.contains("\u2029"))
        assertTrue(script.contains("\\u2028"))
        assertTrue(script.contains("\\u2029"))
    }

    @Test
    fun `script can switch display mode mid stream without losing original text`() {
        val script = streamingTranslationScript(update(mode = TranslationDisplayMode.BILINGUAL))

        assertTrue(script.contains("__origreadOriginalText"))
        assertTrue(script.contains("__origreadTranslated"))
        assertTrue(script.contains(".origread-translation[data-origread-stream-index]"))
    }
}
