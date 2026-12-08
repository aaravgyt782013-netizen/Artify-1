package com.artify.desktop.engine.local

/**
 * Desktop stand-in for the Android SharedPreferences-backed settings.
 * Only the language tag feeds the InnerTube engine; desktop keeps a single
 * default until a settings surface lands.
 */
class SettingsPreferences {
    fun readLanguageTagSync(): String? = null
}
