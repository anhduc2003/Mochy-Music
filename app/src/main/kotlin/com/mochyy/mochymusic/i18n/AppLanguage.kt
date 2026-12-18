package com.mochyy.mochymusic.i18n

import android.app.Activity
import android.app.Application
import android.app.LocaleManager
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import com.mochyy.mochymusic.constants.AppLanguageKey
import com.mochyy.mochymusic.constants.SYSTEM_DEFAULT
import com.mochyy.mochymusic.utils.dataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.util.Locale

private val migratedToPlatformKey = booleanPreferencesKey("appLanguageMigratedToPlatform")
private const val FastPrefsName = "app_language_fast"
private const val FastMigratedKey = "migrated_platform"
private const val FastSelectionKey = "selection"

/** Normalizes legacy language tags to the resource locale shipped by the app. */
internal fun canonicalUiTag(tag: String): String = when (tag.lowercase(Locale.ROOT)) {
    "vi", "vi-vn" -> "vi-VN"
    else -> tag
}

internal fun resolveUiLocale(selection: String?, system: Locale): Locale {
    val selected = selection
        ?.takeUnless { it.isBlank() || it == SYSTEM_DEFAULT }
        ?.let(::canonicalUiTag)
        ?.let(Locale::forLanguageTag)
        ?.takeIf { it.language.isNotBlank() }
    return selected ?: system.takeIf { it.language.isNotBlank() } ?: Locale.ENGLISH
}

internal fun uiLocaleFallbacks(locale: Locale): List<Locale> =
    if (locale == Locale.ENGLISH) listOf(Locale.ENGLISH) else listOf(locale, Locale.ENGLISH)

object AppLanguage {
    fun systemLocale(context: Context): Locale {
        val locales = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.getSystemService(LocaleManager::class.java).systemLocales
        } else {
            Resources.getSystem().configuration.locales
        }
        return locales[0] ?: Locale.ENGLISH
    }

    fun selection(context: Context): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val locales = context.getSystemService(LocaleManager::class.java).applicationLocales
            return if (locales.isEmpty) SYSTEM_DEFAULT else canonicalUiTag(locales[0]?.toLanguageTag() ?: SYSTEM_DEFAULT)
        }
        // read plain shared preferences mirror so cold start never blocks on encrypted datastore keystore ipc
        val fast = context.applicationContext.getSharedPreferences(FastPrefsName, Context.MODE_PRIVATE)
        val cached = fast.getString(FastSelectionKey, null)
        if (cached != null) return canonicalUiTag(cached)
        val migrated = runBlocking(Dispatchers.IO) {
            context.applicationContext.dataStore.data.first()[AppLanguageKey] ?: SYSTEM_DEFAULT
        }
        fast.edit().putString(FastSelectionKey, canonicalUiTag(migrated)).apply()
        return canonicalUiTag(migrated)
    }

    private fun uiLocales(context: Context): LocaleList {
        val locale = resolveUiLocale(selection(context), systemLocale(context))
        return LocaleList(*uiLocaleFallbacks(locale).toTypedArray())
    }

    private fun configuration(context: Context): Configuration =
        Configuration(context.resources.configuration).apply { setLocales(uiLocales(context)) }

    fun wrapActivityContext(base: Context): Context =
        base.createConfigurationContext(Configuration().apply { setLocales(uiLocales(base)) })

    /**
     * The language the app is actually showing: the one chosen in settings, else the device's.
     * Its country is what the content region should follow — a Vietnamese app asks YouTube for
     * Vietnam's catalogue even on a phone whose own language is English.
     */
    fun uiLocale(context: Context): Locale = resolveUiLocale(selection(context), systemLocale(context))

    // skip blocking datastore reads once migration has run so cold start stays off keystore decryption
    fun initialize(application: Application) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val fast = application.getSharedPreferences(FastPrefsName, Context.MODE_PRIVATE)
            if (!fast.getBoolean(FastMigratedKey, false)) {
                val prefs = runBlocking(Dispatchers.IO) { application.dataStore.data.first() }
                if (prefs[migratedToPlatformKey] != true) {
                    val previous = prefs[AppLanguageKey]
                    runBlocking(Dispatchers.IO) {
                        application.dataStore.edit { it[migratedToPlatformKey] = true }
                    }
                    val manager = application.getSystemService(LocaleManager::class.java)
                    if (manager.applicationLocales.isEmpty && !previous.isNullOrBlank() && previous != SYSTEM_DEFAULT) {
                        manager.applicationLocales = LocaleList.forLanguageTags(canonicalUiTag(previous))
                    }
                }
                fast.edit().putBoolean(FastMigratedKey, true).apply()
            }
        }
        refreshApplicationResources(application)
    }

    @Suppress("DEPRECATION")
    fun refreshApplicationResources(context: Context) {
        val app = context.applicationContext
        app.resources.updateConfiguration(configuration(app), app.resources.displayMetrics)
    }

    suspend fun select(activity: Activity, tag: String) {
        val canonicalTag = canonicalUiTag(tag)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val locales = if (canonicalTag == SYSTEM_DEFAULT) LocaleList.getEmptyLocaleList()
                else LocaleList.forLanguageTags(canonicalTag)
            activity.getSystemService(LocaleManager::class.java).applicationLocales = locales
            activity.window.decorView.postDelayed({
                if (!activity.isFinishing && !activity.isDestroyed && !activity.isChangingConfigurations) {
                    refreshApplicationResources(activity.applicationContext)
                    activity.recreate()
                }
            }, 1_000L)
        } else {
            activity.applicationContext
                .getSharedPreferences(FastPrefsName, Context.MODE_PRIVATE)
                .edit()
                .putString(FastSelectionKey, canonicalTag)
                .apply()
            activity.applicationContext.dataStore.edit { it[AppLanguageKey] = canonicalTag }
            refreshApplicationResources(activity.applicationContext)
            activity.recreate()
        }
    }
}

internal tailrec fun Context.activityOrNull(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> if (baseContext === this) null else baseContext.activityOrNull()
    else -> null
}
