package de.dermogga.hubridge.service

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import java.util.Locale

/**
 * App language: English by default, German or system language selectable.
 * Android 13+: per-app language via LocaleManager (also shown in Android's app settings).
 * Older versions: stored in prefs and applied to each Activity/Service context via [wrap].
 */
object Lang {
    const val EN = "en"
    const val DE = "de"
    const val SYSTEM = ""

    private fun prefs(c: Context) = c.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** Call early (Activity/Service onCreate): sets English once on first start. */
    fun init(c: Context) {
        val p = prefs(c)
        if (p.getBoolean("lang_initialized", false)) return
        p.edit().putBoolean("lang_initialized", true).apply()
        if (current(c) == SYSTEM) set(c, EN)
    }

    fun current(c: Context): String =
        if (Build.VERSION.SDK_INT >= 33) {
            c.getSystemService(LocaleManager::class.java).applicationLocales.get(0)?.language ?: SYSTEM
        } else {
            prefs(c).getString("language", SYSTEM) ?: SYSTEM
        }

    fun set(c: Context, tag: String) {
        prefs(c).edit().putString("language", tag).apply()
        if (Build.VERSION.SDK_INT >= 33) {
            c.getSystemService(LocaleManager::class.java).applicationLocales =
                if (tag.isEmpty()) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(tag)
        }
    }

    /** For attachBaseContext below Android 13. */
    fun wrap(base: Context): Context {
        if (Build.VERSION.SDK_INT >= 33) return base
        val tag = prefs(base).getString("language", EN) ?: EN
        if (tag.isEmpty()) return base
        val config = Configuration(base.resources.configuration)
        config.setLocale(Locale.forLanguageTag(tag))
        return base.createConfigurationContext(config)
    }
}
