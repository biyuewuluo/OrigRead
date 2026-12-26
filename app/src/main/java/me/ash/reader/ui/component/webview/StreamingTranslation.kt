package me.ash.reader.ui.component.webview

import me.ash.reader.infrastructure.translation.TranslationDisplayMode
import me.ash.reader.infrastructure.translation.TranslationStreamUpdate
import org.json.JSONArray
import org.json.JSONObject

private const val TRANSLATION_BLOCK_SELECTOR =
    "p, li, blockquote, h1, h2, h3, h4, h5, h6, figcaption, td, th"
private val SCOPED_TRANSLATION_BLOCK_SELECTOR =
    TRANSLATION_BLOCK_SELECTOR.split(", ").joinToString(", ") { "main article $it" }

/**
 * 生成期间通过 DOM 原地更新 WebView 中的译文，避免每个流式片段都重载整篇 HTML。
 * 只使用 textContent / createElement 写入模型输出，不经过 innerHTML 等 HTML 解析入口。
 * 正文块数量与当前文档不一致时返回 false，预览保持原样，最终仍由完整译文替换。
 */
internal fun streamingTranslationScript(update: TranslationStreamUpdate): String {
    val texts = JSONArray()
    update.translatedBlocks.forEach { text ->
        texts.put(if (text.isNullOrBlank()) JSONObject.NULL else text)
    }
    // U+2028/U+2029 在旧版 JS 字符串字面量中非法，统一转成 JSON Unicode 转义。
    val arrayJson =
        texts.toString()
            .replace("\u2028", "\\u2028")
            .replace("\u2029", "\\u2029")
    val mode =
        when (update.displayMode) {
            TranslationDisplayMode.TRANSLATED -> "translated"
            TranslationDisplayMode.BILINGUAL -> "bilingual"
        }
    return """
        (function() {
          var texts = $arrayJson;
          var mode = "$mode";
          var blockSelector = '$TRANSLATION_BLOCK_SELECTOR';
          var skipped = { pre: true, code: true, kbd: true, samp: true, script: true, style: true };
          var blocks = Array.prototype.slice.call(document.querySelectorAll('$SCOPED_TRANSLATION_BLOCK_SELECTOR')).filter(function(element) {
            if (!element.textContent || !element.textContent.trim()) return false;
            for (var parent = element.parentElement; parent; parent = parent.parentElement) {
              if (skipped[parent.tagName.toLowerCase()]) return false;
            }
            return element.querySelectorAll(blockSelector).length === 0;
          });
          if (blocks.length !== texts.length) return false;
          if (mode === 'translated') {
            var staleTranslations = document.querySelectorAll('.origread-translation[data-origread-stream-index]');
            for (var staleIndex = 0; staleIndex < staleTranslations.length; staleIndex++) {
              var stale = staleTranslations[staleIndex];
              if (stale.parentNode) stale.parentNode.removeChild(stale);
            }
          }
          for (var index = 0; index < blocks.length; index++) {
            var text = texts[index];
            if (text === null || text === undefined || text === '') continue;
            var element = blocks[index];
            if (element.__origreadOriginalText === undefined) {
              element.__origreadOriginalText = element.textContent;
            }
            var media = Array.prototype.slice.call(element.querySelectorAll('img, picture, video, audio, source')).map(function(node) { return node.cloneNode(true); });
            if (mode === 'translated') {
              element.textContent = text;
              media.forEach(function(node) { element.appendChild(node); });
              element.__origreadTranslated = true;
            } else {
              if (element.__origreadTranslated) {
                element.textContent = element.__origreadOriginalText;
                media.forEach(function(node) { element.appendChild(node); });
                element.__origreadTranslated = false;
              }
              var next = element.nextElementSibling;
              var translation = next && next.classList && next.classList.contains('origread-translation') && next.getAttribute('data-origread-stream-index') === String(index) ? next : null;
              if (!translation) {
                translation = document.createElement('div');
                translation.className = 'origread-translation';
                translation.setAttribute('data-origread-stream-index', String(index));
                translation.setAttribute('style', 'margin:.35em 0 1em;padding:.65em .8em;border-left:3px solid currentColor;opacity:.82;');
                element.parentNode.insertBefore(translation, element.nextSibling);
              }
              translation.textContent = text;
            }
          }
          return true;
        })()
    """.trimIndent()
}

/**
 * 跟踪流式译文脚本是否已经应用到当前 WebView 文档。
 * 文档重载或文章切换后 generation 变化，会重新应用最新快照；
 * 流式取消时需要强制重载一次未修改的正文 HTML，清除已写入的中间译文。
 */
internal class StreamingTranslationWebApplier {
    private var lastKey: String? = null
    private var lastGeneration: Long? = null
    private var hasAppliedScript = false

    fun nextScript(
        update: TranslationStreamUpdate?,
        generation: Long,
        documentReady: Boolean,
    ): String? {
        if (!documentReady || update == null) return null
        if (update.translatedBlocks.none { !it.isNullOrBlank() }) return null
        val key = update.displayMode.name + ":" + update.translatedBlocks.hashCode()
        if (key == lastKey && generation == lastGeneration) return null
        lastKey = key
        lastGeneration = generation
        hasAppliedScript = true
        return streamingTranslationScript(update)
    }

    /** 流式阶段结束且调用方尚未处理过 DOM 恢复时返回 true，并重置状态。 */
    fun consumeApplied(): Boolean {
        val applied = hasAppliedScript
        hasAppliedScript = false
        lastKey = null
        lastGeneration = null
        return applied
    }
}
