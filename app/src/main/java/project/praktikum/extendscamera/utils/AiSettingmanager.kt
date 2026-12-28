package project.praktikum.extendscamera.utils

import android.content.Context
import project.praktikum.extendscamera.BuildConfig
import project.praktikum.extendscamera.features.AiConfig
import project.praktikum.extendscamera.features.AiProvider

class AiSettingsManager(context: Context) {

    private val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    fun getSelectedProvider(): AiProvider {
        val saved = prefs.getString(KEY_SELECTED_PROVIDER, AiProvider.GEMINI.name)
        return AiProvider.fromName(saved)
    }

    fun getApiKey(provider: AiProvider): String =
        prefs.getString(keyForApiKey(provider), "").orEmpty().trim()

    fun getModelName(provider: AiProvider): String =
        prefs.getString(keyForModel(provider), "").orEmpty().trim()

    fun getBaseUrl(provider: AiProvider): String {
        val saved = prefs.getString(keyForBaseUrl(provider), "").orEmpty().trim()
        return saved.ifBlank { provider.defaultBaseUrl }
    }

    fun getCustomPrompt(): String {
        val saved = prefs.getString(KEY_CUSTOM_PROMPT, "").orEmpty().trim()
        return saved.ifBlank { DEFAULT_PROMPT }
    }

    fun saveProviderSettings(
        provider: AiProvider,
        apiKey: String,
        modelName: String,
        baseUrl: String,
        customPrompt: String
    ) {
        prefs.edit()
            .putString(KEY_SELECTED_PROVIDER, provider.name)
            .putString(keyForApiKey(provider), apiKey.trim())
            .putString(keyForModel(provider), modelName.trim())
            .putString(
                keyForBaseUrl(provider),
                baseUrl.trim().ifBlank { provider.defaultBaseUrl }
            )
            .putString(KEY_CUSTOM_PROMPT, customPrompt.trim())
            .apply()
    }

    fun getActiveConfig(): AiConfig {
        val provider = getSelectedProvider()
        val savedKey = getApiKey(provider)
        // Fallback ke local.properties hanya untuk Gemini saat testing lokal
        val effectiveKey = if (savedKey.isBlank() && provider == AiProvider.GEMINI) {
            BuildConfig.GEMINI_API_KEY
        } else {
            savedKey
        }

        return AiConfig(
            provider = provider,
            apiKey = effectiveKey,
            modelName = getModelName(provider),
            baseUrl = getBaseUrl(provider),
            customPrompt = getCustomPrompt()
        )
    }

    private fun keyForApiKey(provider: AiProvider) = "api_key_${provider.name}"
    private fun keyForModel(provider: AiProvider) = "model_${provider.name}"
    private fun keyForBaseUrl(provider: AiProvider) = "base_url_${provider.name}"

    companion object {
        private const val PREF_NAME = "ai_settings_prefs"
        private const val KEY_SELECTED_PROVIDER = "selected_provider"
        private const val KEY_CUSTOM_PROMPT = "custom_prompt"
        const val DEFAULT_PROMPT =
            "Jelaskan secara jelas, ringkas, dan mudah dipahami apa saja yang ada di dalam foto ini."
    }
}