package me.ash.reader.infrastructure.translation

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import me.ash.reader.infrastructure.ai.AiCompletionDelta
import me.ash.reader.infrastructure.ai.AiCompletionResult
import me.ash.reader.infrastructure.ai.AiProviderProfile
import me.ash.reader.infrastructure.ai.AiRuntimeConfig
import me.ash.reader.infrastructure.ai.AiSettings
import me.ash.reader.infrastructure.ai.AiSettingsRepository
import me.ash.reader.infrastructure.ai.AiTaskPromptCustomization
import me.ash.reader.infrastructure.ai.AiTaskPromptCustomizer
import me.ash.reader.infrastructure.ai.OpenAiCompatibleProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class TranslationServiceStreamingTest {
    private val owner = TranslationOwner(1, "feed", "article")
    private val profile =
        AiProviderProfile(
            id = "svc",
            name = "Svc",
            enabled = true,
            endpoint = "https://ai.invalid/v1",
            defaultModel = "model",
            models = listOf("model"),
        )
    private val target = TranslationTarget.Ai(profile.id, profile.name, "model")

    @Test
    fun `ai article translation streams partial json and still persists the final document`() =
        runBlocking {
            val settingsRepository = mock<TranslationSettingsRepository>()
            val aiSettingsRepository = mock<AiSettingsRepository>()
            val promptCustomizer = mock<AiTaskPromptCustomizer>()
            val aiProvider = mock<OpenAiCompatibleProvider>()
            val cache = mock<TranslationCache>()
            val settings =
                TranslationSettings(
                    defaultTarget = target,
                    targetLanguage = "zh-CN",
                    providers = TranslationSettings.defaultProviderSettings(),
                )
            whenever(settingsRepository.current()).thenReturn(settings)
            whenever(aiSettingsRepository.current()).thenReturn(
                AiSettings(
                    enabled = true,
                    providers = listOf(profile),
                    defaultProviderId = profile.id,
                )
            )
            whenever(aiSettingsRepository.runtimeConfig(profile.id, "model", null)).thenReturn(
                AiRuntimeConfig(profile.endpoint, "model", "")
            )
            whenever(promptCustomizer.customize(any(), any())).thenReturn(
                AiTaskPromptCustomization(systemPrompt = "system")
            )
            whenever(cache.invalidations).thenReturn(MutableStateFlow(0L))
            whenever(cache.existingOwners(any())).thenReturn(setOf(owner))
            whenever(cache.read(any(), any(), any(), any(), any(), any())).thenReturn(null)
            whenever(cache.readLegacy(any(), any(), any(), any(), any(), any(), any())).thenReturn(null)
            whenever(cache.write(any())).thenReturn(true)

            val response =
                """{"translations":[{"id":0,"text":"标题译文"},{"id":1,"text":"正文译文"}]}"""
            whenever(
                aiProvider.streamDetailedCancellable(
                    systemPrompt = any(),
                    userPrompt = any(),
                    config = any(),
                    temperature = eq(0.2),
                    maxOutputTokens = anyOrNull(),
                    outputTokenLimitStyle = any(),
                    perfTrace = anyOrNull(),
                    onDelta = any(),
                )
            ).thenAnswer { invocation ->
                val onDelta = invocation.getArgument<(AiCompletionDelta) -> Unit>(7)
                // 故意切成很短的片段，覆盖标签、转义字符串与中文 UTF-16 被分段的情况。
                response.chunked(5).forEach { chunk ->
                    onDelta(AiCompletionDelta(content = chunk))
                }
                AiCompletionResult(content = response)
            }

            val updates = mutableListOf<TranslationStreamUpdate>()
            val document =
                TranslationService(
                    settingsRepository = settingsRepository,
                    mlKitProvider = mock(),
                    microsoftProvider = mock(),
                    deepLProvider = mock(),
                    googleCloudProvider = mock(),
                    dlxProvider = mock(),
                    aiSettingsRepository = aiSettingsRepository,
                    aiProvider = aiProvider,
                    cache = cache,
                    aiTaskPromptCustomizer = promptCustomizer,
                    ioDispatcher = Dispatchers.Unconfined,
                ).translateArticle(
                    owner = owner,
                    title = "Title",
                    content = "<p>Body</p>",
                    target = target,
                    onStreamUpdate = { updates += it },
                )

            assertTrue(updates.isNotEmpty())
            assertTrue(updates.all { it.translatedBlocks.size == 1 })
            // 批次完成后的最后快照带完整译文；最终结果仍由严格解析后的 document 给出。
            assertEquals("标题译文", updates.last().translatedTitle)
            assertTrue(updates.last().translatedContent.contains("正文译文"))
            assertEquals("标题译文", document.translatedTitle)
            assertTrue(document.translatedContent.contains("正文译文"))
            assertNotNull(document.persisted)
        }
}
