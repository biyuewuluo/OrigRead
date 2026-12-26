package me.ash.reader.infrastructure.translation

/**
 * 增量提取 AI 翻译流式 JSON 中已经出现的译文。
 *
 * 模型输出协议仍是 `{"translations":[{"id":0,"text":"译文"}]}`。这里只用于生成期间预览：
 * 未闭合的 `text` 字符串也能返回已收到并可安全解码的前缀；每个批次结束后仍由
 * [parseAiTranslationResponse] 对完整响应做严格的数量、ID 与空内容校验。
 */
internal fun parsePartialAiTranslationResponse(
    raw: String,
    expectedCount: Int,
): List<String?> {
    val result = arrayOfNulls<String>(expectedCount)
    if (expectedCount <= 0) return result.toList()
    var index = raw.indexOf('{')
    if (index < 0) return result.toList()
    index++
    while (index < raw.length) {
        index = skipJsonWhitespace(raw, index)
        if (index >= raw.length) return result.toList()
        when (raw[index]) {
            '}' -> return result.toList()
            ',' -> index++
            '"' -> {
                val key = readJsonString(raw, index + 1)
                if (!key.complete) return result.toList()
                index = skipJsonWhitespace(raw, key.endIndex)
                if (index >= raw.length || raw[index] != ':') return result.toList()
                index = skipJsonWhitespace(raw, index + 1)
                if (decodeJsonStringFragment(key.raw) == "translations") {
                    if (index >= raw.length || raw[index] != '[') return result.toList()
                    parseTranslationsArray(raw, index + 1, result)
                    return result.toList()
                }
                index = skipJsonValue(raw, index) ?: return result.toList()
            }
            else -> return result.toList()
        }
    }
    return result.toList()
}

private fun parseTranslationsArray(
    raw: String,
    startIndex: Int,
    result: Array<String?>,
) {
    var index = startIndex
    var itemSequence = 0
    while (index < raw.length) {
        index = skipJsonWhitespace(raw, index)
        if (index >= raw.length) return
        when (raw[index]) {
            ']' -> return
            ',' -> index++
            '{' -> {
                index = parseTranslationItem(raw, index + 1, itemSequence, result)
                itemSequence++
            }
            else -> return
        }
    }
}

private fun parseTranslationItem(
    raw: String,
    startIndex: Int,
    itemSequence: Int,
    result: Array<String?>,
): Int {
    var index = startIndex
    var itemId: Int? = null
    var textValue: String? = null
    var liveId: Int? = null

    fun publish(id: Int?) {
        val effectiveId = id ?: itemSequence
        if (effectiveId !in result.indices || textValue == null) return
        val previousId = liveId
        if (previousId != null && previousId != effectiveId) result[previousId] = null
        result[effectiveId] = textValue
        liveId = effectiveId
    }

    while (index < raw.length) {
        index = skipJsonWhitespace(raw, index)
        if (index >= raw.length) {
            publish(itemId)
            return index
        }
        when (raw[index]) {
            ',' -> index++
            '}' -> {
                publish(itemId)
                return index + 1
            }
            '"' -> {
                val key = readJsonString(raw, index + 1)
                if (!key.complete) {
                    publish(itemId)
                    return raw.length
                }
                index = skipJsonWhitespace(raw, key.endIndex)
                if (index >= raw.length || raw[index] != ':') {
                    publish(itemId)
                    return raw.length
                }
                index = skipJsonWhitespace(raw, index + 1)
                when (decodeJsonStringFragment(key.raw)) {
                    "id" -> {
                        val numberStart = index
                        if (index < raw.length && raw[index] == '-') index++
                        val digitsStart = index
                        while (index < raw.length && raw[index].isDigit()) index++
                        val id =
                            if (index > digitsStart) {
                                raw.substring(numberStart, index).toIntOrNull()
                            } else null
                        if (id != null) {
                            itemId = id
                            publish(id)
                        }
                        if (index >= raw.length) return index
                    }
                    "text" -> {
                        if (index >= raw.length || raw[index] != '"') {
                            publish(itemId)
                            return raw.length
                        }
                        val value = readJsonString(raw, index + 1)
                        textValue = decodeJsonStringFragment(value.raw)
                        index = value.endIndex
                        if (!value.complete) {
                            publish(itemId)
                            return raw.length
                        }
                        publish(itemId)
                    }
                    else -> {
                        val next = skipJsonValue(raw, index) ?: return raw.length
                        index = next
                    }
                }
            }
            else -> return raw.length
        }
    }
    publish(itemId)
    return index
}

private data class JsonStringRead(
    val raw: String,
    val endIndex: Int,
    val complete: Boolean,
)

/** 读取 JSON 字符串内容（不含两侧引号）；转义序列保持原样交给 [decodeJsonStringFragment]。 */
private fun readJsonString(raw: String, startIndex: Int): JsonStringRead {
    val content = StringBuilder()
    var index = startIndex
    var escaped = false
    while (index < raw.length) {
        val char = raw[index]
        if (escaped) {
            content.append('\\').append(char)
            escaped = false
            index++
            continue
        }
        when (char) {
            '\\' -> {
                escaped = true
                index++
            }
            '"' -> return JsonStringRead(content.toString(), index + 1, true)
            else -> {
                content.append(char)
                index++
            }
        }
    }
    return JsonStringRead(content.toString(), index, false)
}

internal fun decodeJsonStringFragment(raw: String): String {
    if ('\\' !in raw) return raw
    val decoded = StringBuilder(raw.length)
    var index = 0
    while (index < raw.length) {
        val char = raw[index]
        if (char != '\\') {
            decoded.append(char)
            index++
            continue
        }
        if (index + 1 >= raw.length) break
        when (val escape = raw[index + 1]) {
            '"', '\\', '/' -> {
                decoded.append(escape)
                index += 2
            }
            'b' -> {
                decoded.append('\b')
                index += 2
            }
            'f' -> {
                decoded.append('\u000C')
                index += 2
            }
            'n' -> {
                decoded.append('\n')
                index += 2
            }
            'r' -> {
                decoded.append('\r')
                index += 2
            }
            't' -> {
                decoded.append('\t')
                index += 2
            }
            'u' -> {
                if (index + 6 > raw.length) break
                val code = raw.substring(index + 2, index + 6).toIntOrNull(16) ?: break
                decoded.append(code.toChar())
                index += 6
            }
            else -> {
                decoded.append(escape)
                index += 2
            }
        }
    }
    return decoded.toString()
}

private fun skipJsonWhitespace(raw: String, startIndex: Int): Int {
    var index = startIndex
    while (index < raw.length && raw[index].isWhitespace()) index++
    return index
}

/** 跳过一个完整的 JSON 值；输入在值结束前被截断时返回 null。 */
private fun skipJsonValue(raw: String, startIndex: Int): Int? {
    var index = skipJsonWhitespace(raw, startIndex)
    if (index >= raw.length) return null
    val first = raw[index]
    if (first == '"') {
        val string = readJsonString(raw, index + 1)
        return if (string.complete) string.endIndex else null
    }
    if (first == '{' || first == '[') {
        var depth = 0
        while (index < raw.length) {
            val char = raw[index]
            if (char == '"') {
                val string = readJsonString(raw, index + 1)
                if (!string.complete) return null
                index = string.endIndex
            } else {
                if (char == '{' || char == '[') depth++
                if (char == '}' || char == ']') {
                    depth--
                    index++
                    if (depth == 0) return index
                    continue
                }
                index++
            }
        }
        return null
    }
    val tokenStart = index
    while (index < raw.length && raw[index] !in ",}]" && !raw[index].isWhitespace()) index++
    if (index == tokenStart || index >= raw.length) return null
    return index
}
