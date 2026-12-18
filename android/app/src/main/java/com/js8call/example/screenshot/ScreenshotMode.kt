package com.js8call.example.screenshot

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.text.Spanned
import android.util.Base64
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import java.security.SecureRandom
import java.util.concurrent.CopyOnWriteArraySet

/**
 * "Sanitized for screenshots" (Settings): while it is on, the screen shows made-up callsigns
 * and hidden grid locators ([ScreenMask]), so screenshots and screen recordings can be shared
 * without blacking anything out.
 *
 * Display only: what is sent, stored, exported, shared or handed to other apps never changes.
 * Text views get it in one place ([ScreenshotWindows], for every window of the app); the few
 * things that draw text another way call [text] themselves: map labels, the waterfall's station
 * tags, notifications and toasts.
 */
object ScreenshotMode {
    const val PREF_ENABLED = "screenshot_mode"
    const val PREF_NEW_ALIASES = "screenshot_mode_new_aliases"
    private const val PREF_KEY = "screenshot_mode_key"

    @Volatile
    var enabled: Boolean = false
        private set

    /** Goes up every time what is shown changes (turned on or off, new aliases). */
    @Volatile
    var generation: Int = 0
        private set

    @Volatile
    private var mask: ScreenMask? = null
    private var maskKey: String? = null
    private var prefs: SharedPreferences? = null
    private val listeners = CopyOnWriteArraySet<Runnable>()

    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { p, key ->
        if (key == PREF_ENABLED || key == PREF_KEY) reload(p)
    }

    /** Reads the setting and follows it from now on. Safe to call from every entry point. */
    fun init(context: Context) {
        val p = PreferenceManager.getDefaultSharedPreferences(context.applicationContext)
        synchronized(this) {
            if (p === prefs) return
            prefs?.unregisterOnSharedPreferenceChangeListener(prefsListener)
            prefs = p
            p.registerOnSharedPreferenceChangeListener(prefsListener)
        }
        reload(p)
    }

    /** Gives every station a different alias from now on (a new key). */
    fun newAliases(context: Context) {
        PreferenceManager.getDefaultSharedPreferences(context.applicationContext).edit { putString(PREF_KEY, newKey()) }
    }

    /** [s] as the screen should show it. */
    fun text(s: String): String = mask?.maskString(s) ?: s

    /** [s] as the screen should show it, keeping its styling. */
    fun text(s: CharSequence): CharSequence {
        val chars = mask?.mask(s) ?: return s
        return if (s is Spanned) MaskedText(s, chars) else String(chars)
    }

    /** Calls [listener] on the main thread whenever [generation] changes. */
    fun addListener(listener: Runnable) {
        listeners.add(listener)
    }

    fun removeListener(listener: Runnable) {
        listeners.remove(listener)
    }

    private fun reload(p: SharedPreferences) {
        val on = p.getBoolean(PREF_ENABLED, false)
        var created: String? = null
        synchronized(this) {
            val key = if (on) p.getString(PREF_KEY, null) ?: newKey().also { created = it } else null
            if (on == enabled && key == maskKey) return
            maskKey = key
            mask = key?.let { k -> runCatching { ScreenMask(Base64.decode(k, Base64.NO_WRAP)) }.getOrNull() }
            enabled = mask != null
            generation++
        }
        // Saved after the switch-over, so the change listener this fires finds nothing new.
        created?.let { k -> p.edit { putString(PREF_KEY, k) } }
        val main = Looper.getMainLooper()
        if (Looper.myLooper() == main) listeners.forEach { it.run() } else Handler(main).post { listeners.forEach { it.run() } }
    }

    private fun newKey(): String = Base64.encodeToString(ByteArray(32).also { SecureRandom().nextBytes(it) }, Base64.NO_WRAP)
}
