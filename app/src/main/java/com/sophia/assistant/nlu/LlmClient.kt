package com.sophia.assistant.nlu

import com.sophia.assistant.model.LlmProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class LlmConfig(
    val provider: LlmProvider = LlmProvider.GROQ,
    val groqApiKey: String = "",
    val openRouterApiKey: String = "",
    val modelOverride: String = ""
)

class LlmClient(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build(),
    private val logger: (String) -> Unit = {}
) {
    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }

    data class LlmResponse(
        val provider: LlmProvider,
        val content: String
    )

    private fun candidates(config: LlmConfig): List<Pair<LlmProvider, String>> {
        val ordered = when (config.provider) {
            LlmProvider.GROQ -> listOf(
                LlmProvider.GROQ to config.groqApiKey.trim(),
                LlmProvider.OPENROUTER to config.openRouterApiKey.trim()
            )
            LlmProvider.OPENROUTER -> listOf(
                LlmProvider.OPENROUTER to config.openRouterApiKey.trim(),
                LlmProvider.GROQ to config.groqApiKey.trim()
            )
        }
        return ordered.filter { it.second.isNotBlank() }
    }

    suspend fun chatCompletion(
        systemPrompt: String,
        userPrompt: String,
        config: LlmConfig,
        temperature: Double = 0.1
    ): LlmResponse = withContext(Dispatchers.IO) {
        val providerList = candidates(config)
        if (providerList.isEmpty()) {
            throw IllegalStateException("No LLM API key configured for Groq or OpenRouter.")
        }

        var lastError: Throwable? = null
        for ((provider, apiKey) in providerList) {
            try {
                val model = config.modelOverride.takeIf { it.isNotBlank() && provider == config.provider }
                    ?: provider.defaultModel

                val messages = JSONArray().apply {
                    put(JSONObject().put("role", "system").put("content", systemPrompt))
                    put(JSONObject().put("role", "user").put("content", userPrompt))
                }
                val payload = JSONObject().apply {
                    put("model", model)
                    put("temperature", temperature)
                    put("messages", messages)
                }

                val requestBuilder = Request.Builder()
                    .url(provider.endpoint)
                    .addHeader("Authorization", "Bearer $apiKey")
                    .addHeader("Content-Type", "application/json")
                    .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))

                if (provider == LlmProvider.OPENROUTER) {
                    requestBuilder.addHeader("HTTP-Referer", "https://sophia.assistant.local")
                    requestBuilder.addHeader("X-Title", "Sophia Android Assistant")
                }

                httpClient.newCall(requestBuilder.build()).execute().use { response ->
                    val rawBody = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        throw RuntimeException("${provider.displayName} HTTP ${response.code}: ${rawBody.take(300)}")
                    }
                    val content = JSONObject(rawBody)
                        .getJSONArray("choices")
                        .getJSONObject(0)
                        .getJSONObject("message")
                        .getString("content")
                        .trim()

                    logger("[LLM] Call succeeded (${provider.displayName})")
                    return@withContext LlmResponse(provider = provider, content = content)
                }
            } catch (t: Throwable) {
                logger("[LLM] Failed (${provider.displayName}): ${t.message}")
                lastError = t
            }
        }

        throw RuntimeException("All LLM providers failed: ${lastError?.message}", lastError)
    }

    suspend fun generateText(
        prompt: String,
        config: LlmConfig,
        systemPrompt: String = "You are Sophia, a helpful Android voice assistant. Write clean, ready-to-use text only without extra commentary."
    ): String = chatCompletion(
        systemPrompt = systemPrompt,
        userPrompt = prompt,
        config = config,
        temperature = 0.4
    ).content
}
