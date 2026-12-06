package com.artifyws.app.data.admin

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import com.artifyws.app.data.auth.ArtifyAuthApi
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

/** One color override published from the Admin Panel ("color changer"). */
data class ThemeOverrides(
    val primary: String? = null,
    val secondary: String? = null,
    val tertiary: String? = null,
    val background: String? = null,
    val surface: String? = null,
) {
    companion object {
        fun fromJson(json: JSONObject?): ThemeOverrides? {
            if (json == null) return null
            fun pick(key: String): String? =
                json.optString(key, "").takeIf { it.startsWith("#") || it.startsWith("0x") }
            val o = ThemeOverrides(pick("primary"), pick("secondary"), pick("tertiary"), pick("background"), pick("surface"))
            return if (o.primary == null && o.secondary == null && o.tertiary == null && o.background == null && o.surface == null) null else o
        }
    }
}

data class Announcement(val message: String, val enabled: Boolean) {
    companion object {
        fun fromJson(json: JSONObject?): Announcement? {
            if (json == null) return null
            val message = json.optString("message", "").trim()
            return if (message.isEmpty()) null else Announcement(message, json.optBoolean("enabled", true))
        }
    }
}

/** One admin-authored text shown in the app's About & Info section. */
data class CustomText(val id: String, val text: String, val enabled: Boolean)

/** Admin-published APK for the About → Update section. */
data class UpdateOverride(
    val version: String,
    val url: String,
    val notes: String,
    /** AUTO UPDATE: every app downloads and installs this update by itself on launch. */
    val auto: Boolean,
    /** Server-computed SHA-256 of the uploaded APK (hex), verified before install. */
    val sha256: String?,
) {
    companion object {
        fun fromJson(json: JSONObject?): UpdateOverride? {
            if (json == null) return null
            val version = json.optString("version", "").trim()
            val url = json.optString("url", "").trim()
            if (version.isEmpty() || !url.startsWith("https://")) return null
            val sha = json.optString("sha256", "").trim().lowercase()
            return UpdateOverride(
                version, url, json.optString("notes", ""),
                json.optBoolean("auto", false),
                sha.takeIf { it.matches(Regex("[0-9a-f]{64}")) },
            )
        }
    }
}

data class AppRemoteConfig(
    val themeOverrides: ThemeOverrides? = null,
    val userTheme: ThemeOverrides? = null,
    val announcement: Announcement? = null,
    val updateOverride: UpdateOverride? = null,
    val textOverrides: Map<String, String> = emptyMap(),
    val customTexts: List<CustomText> = emptyList(),
) {
    // The global theme system is retired: the brand theme (black & yellow
    // dark / light blue light) is built in. Only a per-user override (admin
    // panel → user → Theme) changes an account's colors now.
    val effectiveTheme: ThemeOverrides? get() = userTheme

    companion object {
        fun fromJson(json: JSONObject): AppRemoteConfig {
            val texts = mutableMapOf<String, String>()
            json.optJSONObject("text_overrides")?.let { overrides ->
                val keys = overrides.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val value = overrides.optString(key, "")
                    if (value.isNotBlank()) texts[key] = value
                }
            }
            val customs = buildList {
                json.optJSONObject("custom_texts")?.optJSONArray("items")?.let { items ->
                    for (i in 0 until items.length()) {
                        val item = items.optJSONObject(i) ?: continue
                        val text = item.optString("text", "").trim()
                        if (text.isNotEmpty()) add(CustomText(item.optString("id"), text, item.optBoolean("enabled", true)))
                    }
                }
            }
            return AppRemoteConfig(
                themeOverrides = ThemeOverrides.fromJson(json.optJSONObject("theme_overrides")),
                userTheme = ThemeOverrides.fromJson(json.optJSONObject("user_theme")),
                announcement = Announcement.fromJson(json.optJSONObject("announcement")),
                updateOverride = UpdateOverride.fromJson(json.optJSONObject("update_override")),
                textOverrides = texts,
                customTexts = customs,
            )
        }
    }
}

/**
 * Remote theme state the Material scheme builder reads on every recomposition,
 * so a publish from the Admin Panel re-colors the whole app live.
 */
object RemoteThemeState {
    /** Bumped whenever overrides publish, so ThemeRepository rebuilds the schemes. */
    private val _revision = kotlinx.coroutines.flow.MutableStateFlow(0)
    val revision: kotlinx.coroutines.flow.StateFlow<Int> = _revision.asStateFlow()

    var tertiary = mutableStateOf<String?>(null)
        private set

    /** Parses a published hex color ("#RRGGBB" or "0xAARRGGBB"); null keeps the built-in brand color. */
    fun color(hex: String?): androidx.compose.ui.graphics.Color? = runCatching {
        when {
            hex == null -> null
            hex.startsWith("#") && hex.length == 7 ->
                androidx.compose.ui.graphics.Color(android.graphics.Color.parseColor(hex))
            hex.startsWith("0x") && hex.length in 9..10 ->
                androidx.compose.ui.graphics.Color(hex.removePrefix("0x").toLong(16))
            else -> null
        }
    }.getOrNull()

    /** True when the admin published any remote theme colors for this account. */
    val hasOverrides: Boolean
        get() = primary.value != null || secondary.value != null || tertiary.value != null ||
            background.value != null || surface.value != null

    var primary = mutableStateOf<String?>(null)
        private set
    var secondary = mutableStateOf<String?>(null)
        private set
    var background = mutableStateOf<String?>(null)
        private set
    var surface = mutableStateOf<String?>(null)
        private set

    fun apply(overrides: ThemeOverrides?) {
        primary.value = overrides?.primary
        secondary.value = overrides?.secondary
        tertiary.value = overrides?.tertiary
        background.value = overrides?.background
        surface.value = overrides?.surface
        _revision.value += 1
    }
}

/** Observable text overrides the login screen and About section render. */
object RemoteTextState {
    var loginTitle = mutableStateOf<String?>(null)
        private set
    var loginSubtitle = mutableStateOf<String?>(null)
        private set
    var customTexts = mutableStateOf<List<CustomText>>(emptyList())
        private set

    fun apply(config: AppRemoteConfig) {
        loginTitle.value = config.textOverrides["login_title"]
        loginSubtitle.value = config.textOverrides["login_subtitle"]
        customTexts.value = config.customTexts.filter { it.enabled }
    }
}

@Singleton
class RemoteConfigRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val api: ArtifyAuthApi,
) {
    private val _config = MutableStateFlow(AppRemoteConfig())
    val config = _config.asStateFlow()

    /** Theme-revision counter ThemeRepository combines on to rebuild schemes. */
    val revision: StateFlow<Int> get() = RemoteThemeState.revision

    init {
        RemoteThemeState.apply(null) // publish the revision seed
    }

    suspend fun refresh(token: String? = null) {
        runCatching {
            // Signed in -> the personalized endpoint (per-user theme); the
            // public endpoint is the fallback when that call fails.
            val json = if (token.isNullOrBlank()) {
                api.fetchAppConfig()
            } else {
                runCatching { api.configForMe(token) }.getOrElse { api.fetchAppConfig() }
            }
            val parsed = AppRemoteConfig.fromJson(json)
            _config.value = parsed
            RemoteThemeState.apply(parsed.effectiveTheme)
            RemoteTextState.apply(parsed)
        }
    }

    /** Live-usage ping; never throws. */
    fun heartbeat(playing: Boolean, version: String, userEmail: String? = null, device: String? = null, osVersion: String? = null) {
        kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
            runCatching { api.heartbeat(sessionId(), playing, version, userEmail, device, osVersion) }
        }
    }

    private val prefs by lazy {
        context.getSharedPreferences("artify_remote_config", android.content.Context.MODE_PRIVATE)
    }

    private fun sessionId(): String =
        prefs.getString("hb_session_id", null) ?: java.util.UUID.randomUUID().toString().also {
            prefs.edit().putString("hb_session_id", it).apply()
        }
}
