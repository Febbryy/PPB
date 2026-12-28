package project.praktikum.extendscamera.features

enum class AiProvider(
    val displayName: String,
    val defaultBaseUrl: String,
    val modelHint: String
) {
    GEMINI(
        displayName = "Google Gemini",
        defaultBaseUrl = "https://generativelanguage.googleapis.com/v1beta/models",
        modelHint = "Isi ID model Gemini Flash multimodal aktif dari Google AI Studio."
    ),
    OPENAI_COMPATIBLE(
        displayName = "OpenAI / Kompatibel (Custom URL)",
        defaultBaseUrl = "https://api.openai.com/v1/chat/completions",
        modelHint = "Isi ID model vision aktif (bisa ganti Base URL untuk provider kompatibel lain)."
    ),
    CLAUDE(
        displayName = "Anthropic Claude",
        defaultBaseUrl = "https://api.anthropic.com/v1/messages",
        modelHint = "Isi ID model Claude vision aktif dari Anthropic Console."
    );

    companion object {
        fun fromName(name: String?): AiProvider =
            entries.firstOrNull { it.name == name } ?: GEMINI
    }
}