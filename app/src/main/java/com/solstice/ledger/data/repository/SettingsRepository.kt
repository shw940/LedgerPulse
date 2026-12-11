package com.solstice.ledger.data.repository

import android.content.Context
import com.solstice.ledger.domain.model.AiEndpointConfig
import com.solstice.ledger.domain.model.AiProtocol
import com.solstice.ledger.domain.model.AiSettings
import com.solstice.ledger.domain.model.AppThemePalette
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray

class SettingsRepository(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val updateLock = Any()

    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<AiSettings> = _settings.asStateFlow()

    val current: AiSettings get() = _settings.value

    fun update(transform: (AiSettings) -> AiSettings) {
        synchronized(updateLock) {
            val next = transform(_settings.value)
            save(next)
            _settings.value = next
        }
    }

    private fun load(): AiSettings {
        // 收口为 DeepSeek 专属 OpenAI 兼容协议，保留既有 API Key 与自定义 Base URL
        val protocol = AiProtocol.OPENAI_COMPATIBLE
        val baseUrl = prefs.getString(KEY_MODEL_BASE_URL, null)
            ?: prefs.getString(LEGACY_TEXT_BASE_URL, null)
            ?: prefs.getString(LEGACY_BASE_URL, null)
            ?: protocol.defaultBaseUrl
        val apiKey = prefs.getString(KEY_MODEL_API_KEY, null)
            ?: prefs.getString(LEGACY_TEXT_API_KEY, null)
            ?: prefs.getString(LEGACY_API_KEY, null)
            ?: ""
        val modelId = prefs.getString(KEY_MODEL_ID, null)
            ?: prefs.getString(LEGACY_VISION_MODEL_ID, null)
            ?: prefs.getString(LEGACY_TEXT_MODEL_ID, null)
            ?: protocol.defaultModel
        val cachedModels = decodeModelList(
            prefs.getString(KEY_MODELS_JSON, null)
                ?: prefs.getString(LEGACY_TEXT_MODELS_JSON, null)
        )

        return AiSettings(
            modelConfig = AiEndpointConfig(
                protocol = protocol,
                baseUrl = baseUrl,
                apiKey = apiKey,
                modelId = modelId,
                cachedModels = cachedModels
            ),
            listenerEnabled = prefs.getBoolean(KEY_LISTENER_ENABLED, true),
            monitoredPackages = decodeModelList(prefs.getString(KEY_MONITORED_PACKAGES, null)).toSet(),
            smsDirectListenEnabled = prefs.getBoolean(KEY_SMS_DIRECT_LISTEN, false),
            keepAliveEnabled = prefs.getBoolean(KEY_KEEP_ALIVE, false),
            monthlyBudgetMinor = prefs.getLong(KEY_MONTHLY_BUDGET_MINOR, 0L).coerceAtLeast(0L),
            themePalette = AppThemePalette.fromName(prefs.getString(KEY_THEME_PALETTE, null)),
            customPurchasePlatforms = decodeModelList(prefs.getString(KEY_CUSTOM_PLATFORMS, null)),
            customPaymentMethods = decodeModelList(prefs.getString(KEY_CUSTOM_PAYMENT_METHODS, null)),
            // 老用户迁移：从未写过该键但已保存过 API Key 的，视为已完成引导
            onboardingCompleted = prefs.getBoolean(KEY_ONBOARDING_COMPLETED, apiKey.isNotBlank()),
            includePreReleaseUpdates = prefs.getBoolean(KEY_INCLUDE_PRERELEASE_UPDATES, false),
            lastUpdateCheckAt = prefs.getLong(KEY_LAST_UPDATE_CHECK_AT, 0L).coerceAtLeast(0L),
            ignoredUpdateTag = prefs.getString(KEY_IGNORED_UPDATE_TAG, null).orEmpty()
        )
    }

    private fun save(s: AiSettings) {
        prefs.edit()
            .putString(KEY_MODEL_PROTOCOL, s.modelConfig.protocol.name)
            .putString(KEY_MODEL_BASE_URL, s.modelConfig.baseUrl.trim())
            .putString(KEY_MODEL_API_KEY, s.modelConfig.apiKey.trim())
            .putString(KEY_MODEL_ID, s.modelConfig.modelId.trim())
            .putString(KEY_MODELS_JSON, encodeModelList(s.modelConfig.cachedModels))
            .putBoolean(KEY_LISTENER_ENABLED, s.listenerEnabled)
            .putString(KEY_MONITORED_PACKAGES, encodeModelList(s.monitoredPackages.toList()))
            .putBoolean(KEY_SMS_DIRECT_LISTEN, s.smsDirectListenEnabled)
            .putBoolean(KEY_KEEP_ALIVE, s.keepAliveEnabled)
            .putLong(KEY_MONTHLY_BUDGET_MINOR, s.monthlyBudgetMinor.coerceAtLeast(0L))
            .putString(KEY_THEME_PALETTE, s.themePalette.name)
            .putString(KEY_CUSTOM_PLATFORMS, encodeModelList(s.customPurchasePlatforms))
            .putString(KEY_CUSTOM_PAYMENT_METHODS, encodeModelList(s.customPaymentMethods))
            .putBoolean(KEY_ONBOARDING_COMPLETED, s.onboardingCompleted)
            .putBoolean(KEY_INCLUDE_PRERELEASE_UPDATES, s.includePreReleaseUpdates)
            .putLong(KEY_LAST_UPDATE_CHECK_AT, s.lastUpdateCheckAt.coerceAtLeast(0L))
            .putString(KEY_IGNORED_UPDATE_TAG, s.ignoredUpdateTag.trim())
            .apply()
    }

    private fun encodeModelList(list: List<String>): String = JSONArray(list).toString()

    private fun decodeModelList(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val item = arr.optString(i).trim()
                    if (item.isNotBlank()) add(item)
                }
            }
        }.getOrDefault(emptyList())
    }

    companion object {
        private const val PREFS_NAME = "ledger_pulse_settings"

        private const val KEY_MODEL_PROTOCOL = "model_protocol"
        private const val KEY_MODEL_BASE_URL = "model_base_url"
        private const val KEY_MODEL_API_KEY = "model_api_key"
        private const val KEY_MODEL_ID = "model_id"
        private const val KEY_MODELS_JSON = "models_json"

        private const val KEY_LISTENER_ENABLED = "listener_enabled"
        private const val KEY_MONITORED_PACKAGES = "monitored_packages_json"
        private const val KEY_SMS_DIRECT_LISTEN = "sms_direct_listen_enabled"
        private const val KEY_KEEP_ALIVE = "keep_alive"
        private const val KEY_MONTHLY_BUDGET_MINOR = "monthly_budget_minor"
        private const val KEY_THEME_PALETTE = "theme_palette"
        private const val KEY_CUSTOM_PLATFORMS = "custom_purchase_platforms_json"
        private const val KEY_CUSTOM_PAYMENT_METHODS = "custom_payment_methods_json"
        private const val KEY_ONBOARDING_COMPLETED = "onboarding_completed"
        private const val KEY_INCLUDE_PRERELEASE_UPDATES = "include_prerelease_updates"
        private const val KEY_LAST_UPDATE_CHECK_AT = "last_update_check_at"
        private const val KEY_IGNORED_UPDATE_TAG = "ignored_update_tag"

        // 旧版迁移键
        private const val LEGACY_TEXT_PROTOCOL = "text_protocol"
        private const val LEGACY_TEXT_BASE_URL = "text_base_url"
        private const val LEGACY_TEXT_API_KEY = "text_api_key"
        private const val LEGACY_TEXT_MODEL_ID = "text_model_id"
        private const val LEGACY_VISION_MODEL_ID = "vision_model_id"
        private const val LEGACY_TEXT_MODELS_JSON = "text_models_json"
        private const val LEGACY_BASE_URL = "base_url"
        private const val LEGACY_API_KEY = "api_key"
    }
}
