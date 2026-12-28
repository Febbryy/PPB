package project.praktikum.extendscamera

import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import project.praktikum.extendscamera.databinding.ActivitySettingsBinding
import project.praktikum.extendscamera.features.AiProvider
import project.praktikum.extendscamera.utils.AiSettingsManager

class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private lateinit var settingsManager: AiSettingsManager

    private val providers = AiProvider.entries
    private var selectedProvider = AiProvider.GEMINI

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        settingsManager = AiSettingsManager(this)
        selectedProvider = settingsManager.getSelectedProvider()

        // Muat prompt global sekali agar tidak ter-reset saat mengganti item Spinner
        binding.etPrompt.setText(settingsManager.getCustomPrompt())

        val adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            providers.map { it.displayName }
        ).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }

        binding.spinnerProvider.adapter = adapter
        binding.spinnerProvider.setSelection(providers.indexOf(selectedProvider))

        binding.spinnerProvider.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(
                parent: AdapterView<*>?,
                view: View?,
                position: Int,
                id: Long
            ) {
                selectedProvider = providers[position]
                loadFieldsForProvider(selectedProvider)
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        binding.cbShowApiKey.setOnCheckedChangeListener { _, isChecked ->
            binding.etApiKey.inputType = if (isChecked) {
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            } else {
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            }
            binding.etApiKey.setSelection(binding.etApiKey.text?.length ?: 0)
        }

        binding.btnResetUrl.setOnClickListener {
            binding.etBaseUrl.setText(selectedProvider.defaultBaseUrl)
        }

        binding.btnSaveSettings.setOnClickListener {
            val apiKey = binding.etApiKey.text.toString().trim()
            val modelName = binding.etModelName.text.toString().trim()
            val baseUrl = binding.etBaseUrl.text.toString().trim()
                .ifBlank { selectedProvider.defaultBaseUrl }
            val prompt = binding.etPrompt.text.toString().trim()

            if (modelName.isBlank()) {
                binding.etModelName.error = "ID Model wajib diisi."
                return@setOnClickListener
            }
            if (!baseUrl.startsWith("https://", ignoreCase = true) &&
                !baseUrl.startsWith("http://", ignoreCase = true)
            ) {
                binding.etBaseUrl.error = "URL harus diawali https:// atau http://."
                return@setOnClickListener
            }

            settingsManager.saveProviderSettings(
                provider = selectedProvider,
                apiKey = apiKey,
                modelName = modelName,
                baseUrl = baseUrl,
                customPrompt = prompt
            )

            Toast.makeText(
                this,
                "Pengaturan disimpan. AI aktif: ${selectedProvider.displayName}",
                Toast.LENGTH_SHORT
            ).show()
            finish()
        }
    }

    private fun loadFieldsForProvider(provider: AiProvider) {
        binding.etApiKey.setText(settingsManager.getApiKey(provider))
        binding.etApiKey.hint = if (provider == AiProvider.GEMINI) {
            "Kosongkan untuk pakai GEMINI_API_KEY di local.properties"
        } else {
            "Tempel API Key ${provider.displayName}"
        }
        binding.etModelName.setText(settingsManager.getModelName(provider))
        binding.etBaseUrl.setText(settingsManager.getBaseUrl(provider))
        binding.tvModelHint.text = provider.modelHint
    }
}