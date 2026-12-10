package com.js8call.example.ui

import android.content.Context
import android.content.SharedPreferences
import android.hardware.usb.UsbManager
import android.media.AudioManager
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import com.js8call.example.service.JS8EngineService
import java.util.Locale
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/**
 * Saved radio setups, for operators who move between radios: a G90 on a Digirig one day, an X6200
 * the next. A profile holds the settings that belong to one radio (rig control, serial port and
 * baud, transmit mode, audio device, TX boost, VOX lead, the power for station learning) and the
 * media volume that drove that radio, which sets how loud the app's audio reaches it (TxVolume).
 * It also notes the USB devices that were plugged in when it was saved, so plugging the radio in
 * again can offer its profile. Nothing switches without the operator saying so.
 */
object RadioProfiles {
    private const val PREF_LIST = "radio_profiles"
    const val PREF_ACTIVE = "radio_profile_active"

    /** The settings that belong to a radio. Everything else (callsign, nets, map) stays put. */
    val KEYS = listOf(
        "rig_control_enabled",
        "rig_type",
        "transmit_mode",
        "rigctld_host",
        "rigctld_port",
        "rig_hamlib_model",
        "rig_hamlib_usb_port",
        "rig_serial_baud",
        "rig_serial_data_bits",
        "rig_serial_stop_bits",
        "rig_serial_parity",
        "rig_usb_device_id",
        "rig_usb_port_index",
        "cm108_device",
        "cm108_gpio",
        "rtlsdr_direct_sampling",
        "rtlsdr_ppm",
        "rtlsdr_gain",
        "qmx_band_profile",
        "qmx_cat_baud",
        "tx_boost_enabled",
        "vox_lead_seconds",
        "station_power_w",
        AudioDevices.PREF_SELECTED_NAME,
        AudioDevices.PREF_SELECTED_ID_KEY
    )

    /** Compared for "changed since saved": the audio device's ID is new at every plug-in */
    private val COMPARED = KEYS - AudioDevices.PREF_SELECTED_ID_KEY

    data class Profile(
        val id: String,
        val name: String,
        val settings: Map<String, Any>,
        /** Media volume index when saved, or null if it was unknown */
        val volume: Int?,
        /** "vvvv:pppp" of the USB devices plugged in when saved (keyboards and other HID left out) */
        val usb: List<String>
    )

    fun load(context: Context): List<Profile> = load(prefs(context))

    fun load(prefs: SharedPreferences): List<Profile> = runCatching {
        val arr = JSONArray(prefs.getString(PREF_LIST, "[]"))
        (0 until arr.length()).map { fromJson(arr.getJSONObject(it)) }
    }.getOrDefault(emptyList())

    private fun store(prefs: SharedPreferences, list: List<Profile>) {
        prefs.edit { putString(PREF_LIST, JSONArray(list.map { toJson(it) }).toString()) }
    }

    fun active(prefs: SharedPreferences): Profile? {
        val id = prefs.getString(PREF_ACTIVE, null) ?: return null
        return load(prefs).firstOrNull { it.id == id }
    }

    /** The radio settings as they are now */
    fun capture(prefs: SharedPreferences): Map<String, Any> = KEYS.mapNotNull { k -> prefs.all[k]?.let { k to it } }.toMap()

    /** Saves the current setup as a new profile and makes it the one in use */
    fun saveNew(prefs: SharedPreferences, name: String, volume: Int?, usb: List<String>): Profile {
        val p = Profile(UUID.randomUUID().toString(), name.trim(), capture(prefs), volume, usb)
        store(prefs, load(prefs) + p)
        prefs.edit { putString(PREF_ACTIVE, p.id) }
        return p
    }

    /** Replaces a profile's settings with the current ones (name kept) */
    fun update(prefs: SharedPreferences, id: String, volume: Int?, usb: List<String>) {
        store(prefs, load(prefs).map { if (it.id == id) it.copy(settings = capture(prefs), volume = volume, usb = usb) else it })
        prefs.edit { putString(PREF_ACTIVE, id) }
    }

    fun rename(prefs: SharedPreferences, id: String, name: String) {
        store(prefs, load(prefs).map { if (it.id == id) it.copy(name = name.trim()) else it })
    }

    fun delete(prefs: SharedPreferences, id: String) {
        store(prefs, load(prefs).filterNot { it.id == id })
        if (prefs.getString(PREF_ACTIVE, null) == id) prefs.edit { remove(PREF_ACTIVE) }
    }

    /**
     * Writes [profile]'s settings. A setting the profile doesn't have is removed, so it falls back
     * to its default as it was when the profile was saved. The audio input is found again by name,
     * since a USB sound card gets a new ID each time (an SDR keeps its fixed one).
     */
    fun apply(prefs: SharedPreferences, profile: Profile) {
        prefs.edit {
            for (k in KEYS) {
                when (val v = profile.settings[k]) {
                    null -> remove(k)
                    is Boolean -> putBoolean(k, v)
                    is Int -> putInt(k, v)
                    is Long -> putLong(k, v)
                    is Float -> putFloat(k, v)
                    is String -> putString(k, v)
                    is Set<*> -> putStringSet(k, v.filterIsInstance<String>().toSet())
                }
            }
            val savedId = profile.settings[AudioDevices.PREF_SELECTED_ID_KEY] as? Int
            if (savedId != JS8EngineService.RTLSDR_AUDIO_ID) putInt(AudioDevices.PREF_SELECTED_ID_KEY, Int.MIN_VALUE)
            putString(PREF_ACTIVE, profile.id)
        }
    }

    /** True when a radio setting differs from what [profile] saved */
    fun changedSince(prefs: SharedPreferences, profile: Profile): Boolean {
        val now = capture(prefs)
        return COMPARED.any { now[it] != profile.settings[it] }
    }

    /**
     * The profiles that fit the USB devices plugged in now: all of a profile's devices present,
     * the ones naming the most devices first. Profiles saved with no USB device (Bluetooth, the
     * network) never match.
     */
    fun matching(list: List<Profile>, attached: Set<String>): List<Profile> {
        val fits = list.filter { it.usb.isNotEmpty() && attached.containsAll(it.usb) }
        val best = fits.maxOfOrNull { it.usb.size } ?: return emptyList()
        return fits.filter { it.usb.size == best }
    }

    /** The USB devices plugged in now, as "vvvv:pppp", leaving out keyboards, mice and other HID-only devices */
    fun attachedUsb(context: Context): List<String> {
        val usb = context.getSystemService(Context.USB_SERVICE) as? UsbManager ?: return emptyList()
        return runCatching { usb.deviceList.values.toList() }.getOrDefault(emptyList())
            .filterNot { d -> d.interfaceCount > 0 && (0 until d.interfaceCount).all { d.getInterface(it).interfaceClass == HID_CLASS } }
            .map { usbId(it.vendorId, it.productId) }
            .distinct()
            .sorted()
    }

    fun usbId(vendorId: Int, productId: Int): String = "%04x:%04x".format(Locale.US, vendorId, productId)

    /** The media volume index now, or null if the device fixes it */
    fun mediaVolume(context: Context): Int? = com.js8call.example.service.TxVolume.read(context)?.takeIf { !it.fixed }?.index

    /** Sets the media volume the profile saved; false if it couldn't */
    fun restoreVolume(context: Context, profile: Profile): Boolean {
        val v = profile.volume ?: return false
        return runCatching {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            if (am.isVolumeFixed) return false
            am.setStreamVolume(
                AudioManager.STREAM_MUSIC,
                v.coerceIn(0, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)),
                AudioManager.FLAG_SHOW_UI
            )
            true
        }.getOrDefault(false)
    }

    private const val HID_CLASS = 3

    private fun prefs(context: Context) = PreferenceManager.getDefaultSharedPreferences(context)

    private fun toJson(p: Profile): JSONObject = JSONObject().apply {
        put("id", p.id)
        put("name", p.name)
        p.volume?.let { put("volume", it) }
        put("usb", JSONArray(p.usb))
        put(
            "settings",
            JSONObject().apply {
                // Typed, so an Int setting comes back an Int, not a Long or a String
                p.settings.forEach { (k, v) ->
                    val (t, value) = when (v) {
                        is Boolean -> "b" to v
                        is Int -> "i" to v
                        is Long -> "l" to v
                        is Float -> "f" to v.toDouble()
                        is String -> "s" to v
                        is Set<*> -> "ss" to JSONArray(v.filterIsInstance<String>().sorted())
                        else -> return@forEach
                    }
                    put(k, JSONObject().put("t", t).put("v", value))
                }
            }
        )
    }

    private fun fromJson(o: JSONObject): Profile {
        val s = o.optJSONObject("settings") ?: JSONObject()
        val settings = buildMap<String, Any> {
            for (k in s.keys()) {
                val e = s.getJSONObject(k)
                val v: Any = when (e.getString("t")) {
                    "b" -> e.getBoolean("v")
                    "i" -> e.getInt("v")
                    "l" -> e.getLong("v")
                    "f" -> e.getDouble("v").toFloat()
                    "s" -> e.getString("v")
                    "ss" -> e.getJSONArray("v").let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }
                    else -> continue
                }
                put(k, v)
            }
        }
        val usb = o.optJSONArray("usb")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
        return Profile(
            id = o.getString("id"),
            name = o.optString("name", "Radio"),
            settings = settings,
            volume = if (o.has("volume")) o.getInt("volume") else null,
            usb = usb
        )
    }
}
