package com.js8call.example

/**
 * Which settings a diagnostic report may show.
 *
 * An allowlist: a setting is shown only if it is named here (or starts with one of [PREFIXES]),
 * so a setting added later stays out of reports until someone decides it is safe. A denylist got
 * this wrong once: the LAN dashboard PIN and the screenshot-mode HMAC key went out in every report
 * because neither name matched it.
 *
 * Kept out on purpose: anything that identifies the operator or their team (callsign, grid, info,
 * status, groups, roster, net names, ATAK and rigctld hosts, profile names, log file names) and
 * every secret (the dashboard PIN, the screenshot-mode key, the restart token).
 * [NEVER] is a second check on top of the list, so a secret added to the list by mistake still
 * stays out.
 */
object DiagnosticSettings {

    /** Settings that help with a bug report and say nothing about who or where the operator is. */
    val ALLOWED: Set<String> = setOf(
        // Radio, audio and rig control
        "audio_device", "last_audio_device_id", "last_audio_device_name",
        "cm108_device", "cm108_gpio",
        "qmx_band_profile", "qmx_cat_baud",
        "rig_control_enabled", "rig_type", "rig_hamlib_model", "rig_hamlib_usb_port",
        "rig_serial_baud", "rig_serial_data_bits", "rig_serial_parity", "rig_serial_stop_bits",
        "rig_usb_device_id", "rig_usb_port_index", "rigctld_port",
        "rtlsdr_direct_sampling", "rtlsdr_gain", "rtlsdr_ppm",
        "sdr_offer_audio_name_before", "sdr_offer_rig_enabled_before", "sdr_offer_rig_type_before",
        "trusdx_diagnostics_enabled",
        // Transmitting and frequencies
        "transmit_mode", "tx_submode", "tx_offset_hz", "tx_boost_enabled", "tx_volume_reminder", "vox_lead_seconds",
        "heartbeat_interval", "hb_offset_mode", "hb_offset_fixed_hz", "hb_offset_next_hz",
        "last_frequency", "custom_frequencies", "custom_frequency_mhz",
        "autoreply_enabled", "auto_reply_safeguard", "relay_enabled", "psk_reporter",
        // Receiver, clock and app behaviour
        "receiver_wanted", "keep_receiving_when_closed", "keep_screen_on", "exited_at_ms", "notifications_asked",
        "traffic_waterfall_open", "traffic_list_open",
        "time_sync_auto", "time_sync_gps", "time_drift_ms",
        "log_messages_to_file", "persist_decodes", "history_keep_hours",
        "interference_watch", "interference_warn_tx",
        "sf_hold_enabled", "sf_serve_enabled", "sf_post_notice_shown",
        "net_switcher_enabled", "net_switcher_hold_min", "net_switcher_last_dial", "net_switcher_override_until",
        "user_role",
        "screenshot_mode",
        // Map and propagation
        "map_mode", "map_band_filter", "map_panel_collapsed", "map_bands_reset_v2",
        "prop_band", "prop_chart_open", "prop_model", "voacap_noise",
        "station_adjust", "station_antenna", "station_learn", "station_power_w", "station_speed",
        "swx_source", "swx_updated", "swx_k", "swx_sfi",
        // AI
        "ai_enabled", "ai_double_check", "ai_model",
        // ATAK and the LAN dashboard: whether they are on and on which port, never where to or the PIN
        "atak_enabled", "atak_port", "atak_stale_hours", "atak_stations", "atak_target",
        "dashboard_enabled", "dashboard_port", "dashboard_pin_enabled",
        // Training build
        "training_bar_hidden", "training_popups", "training_scenario"
    )

    /** Families of settings named after an AI model (download, verified, rejected). */
    val PREFIXES: List<String> = listOf("ai_download_", "ai_verified_", "ai_rejected_")

    /** Never shown, whatever the list says: identifying settings and anything that looks like a secret. */
    val NEVER = Regex(
        "(?i)call|grid|info|status|group|roster|host|sent_uids|location|lat|lon|token|secret|passw|passcode|(^|_)pin$|(^|_)key$"
    )

    fun reportable(key: String): Boolean = (key in ALLOWED || PREFIXES.any { key.startsWith(it) }) && !NEVER.containsMatchIn(key)
}
