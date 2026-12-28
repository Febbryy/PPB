package project.praktikum.extendscamera.features

data class AiConfig(
    val provider: AiProvider,
    val apiKey: String,
    val modelName: String,
    val baseUrl: String,
    val customPrompt: String
)