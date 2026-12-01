package com.js8call.example.ui

import android.content.Context
import android.text.InputType
import android.widget.FrameLayout
import android.widget.Toast
import androidx.preference.PreferenceManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.js8call.example.R

/** The screens for [RadioProfiles]: Settings > Radio > Radio profiles, and the offer when a known radio is plugged in. */
object RadioProfilesDialog {
    private const val MAX_NAME = 32

    /** The Settings summary: the profile in use, whether it changed, or how to start */
    fun summary(context: Context): String {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val list = RadioProfiles.load(prefs)
        val active = RadioProfiles.active(prefs)
        return when {
            list.isEmpty() -> context.getString(R.string.radio_profiles_summary_none)
            active == null -> context.resources.getQuantityString(R.plurals.radio_profiles_summary_count, list.size, list.size)
            RadioProfiles.changedSince(prefs, active) -> context.getString(R.string.radio_profiles_summary_changed, active.name)
            else -> context.getString(R.string.radio_profiles_summary_active, active.name)
        }
    }

    fun manage(context: Context, onChanged: () -> Unit) {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val list = RadioProfiles.load(prefs)
        val active = RadioProfiles.active(prefs)
        val b = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.radio_profiles_title)
            .setPositiveButton(R.string.radio_profiles_save_new) { _, _ ->
                askName(context, R.string.radio_profiles_save_new, "") { name ->
                    RadioProfiles.saveNew(prefs, name, RadioProfiles.mediaVolume(context), RadioProfiles.attachedUsb(context))
                    onChanged()
                    manage(context, onChanged)
                }
            }
            .setNegativeButton(R.string.radio_profiles_done, null)
        if (list.isEmpty()) {
            b.setMessage(R.string.radio_profiles_empty)
        } else {
            val items = list.map { p ->
                when {
                    p.id != active?.id -> p.name
                    RadioProfiles.changedSince(prefs, p) -> context.getString(R.string.radio_profiles_item_changed, p.name)
                    else -> context.getString(R.string.radio_profiles_item_active, p.name)
                }
            }.toTypedArray()
            b.setItems(items) { _, which -> actions(context, list[which], onChanged) }
        }
        b.show()
    }

    private fun actions(context: Context, profile: RadioProfiles.Profile, onChanged: () -> Unit) {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val labels = arrayOf(
            context.getString(R.string.radio_profiles_switch),
            context.getString(R.string.radio_profiles_update),
            context.getString(R.string.radio_profiles_rename),
            context.getString(R.string.radio_profiles_delete)
        )
        MaterialAlertDialogBuilder(context)
            .setTitle(profile.name)
            .setItems(labels) { _, which ->
                when (which) {
                    0 -> {
                        switchTo(context, profile)
                        onChanged()
                    }

                    1 -> MaterialAlertDialogBuilder(context)
                        .setTitle(profile.name)
                        .setMessage(R.string.radio_profiles_update_text)
                        .setPositiveButton(R.string.radio_profiles_update) { _, _ ->
                            RadioProfiles.update(prefs, profile.id, RadioProfiles.mediaVolume(context), RadioProfiles.attachedUsb(context))
                            onChanged()
                            manage(context, onChanged)
                        }
                        .setNegativeButton(android.R.string.cancel, null)
                        .show()

                    2 -> askName(context, R.string.radio_profiles_rename, profile.name) { name ->
                        RadioProfiles.rename(prefs, profile.id, name)
                        onChanged()
                        manage(context, onChanged)
                    }

                    3 -> MaterialAlertDialogBuilder(context)
                        .setTitle(profile.name)
                        .setMessage(R.string.radio_profiles_delete_text)
                        .setPositiveButton(R.string.radio_profiles_delete) { _, _ ->
                            RadioProfiles.delete(prefs, profile.id)
                            onChanged()
                            manage(context, onChanged)
                        }
                        .setNegativeButton(android.R.string.cancel, null)
                        .show()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /**
     * Applies [profile]. Its media volume goes back only while its radio is plugged in: otherwise
     * the volume Android changes is the speaker's, not the radio's.
     */
    fun switchTo(context: Context, profile: RadioProfiles.Profile) {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        RadioProfiles.apply(prefs, profile)
        val plugged = profile.usb.isNotEmpty() && RadioProfiles.attachedUsb(context).containsAll(profile.usb)
        val volume = plugged && RadioProfiles.restoreVolume(context, profile)
        Toast.makeText(
            context,
            context.getString(if (volume) R.string.radio_profiles_switched_volume else R.string.radio_profiles_switched, profile.name),
            Toast.LENGTH_LONG
        ).show()
    }

    /**
     * A radio was plugged in: if saved profiles fit the USB devices now attached, and the one in
     * use isn't among them, offer to switch. True when it offered (so other offers can stand back).
     */
    fun offerOnAttach(context: Context, onChanged: () -> Unit = {}): Boolean {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val fits = RadioProfiles.matching(RadioProfiles.load(prefs), RadioProfiles.attachedUsb(context).toSet())
        if (fits.isEmpty()) return false
        val active = RadioProfiles.active(prefs)
        if (active != null && fits.any { it.id == active.id }) return false
        if (fits.size == 1) {
            val p = fits.first()
            MaterialAlertDialogBuilder(context)
                .setTitle(context.getString(R.string.radio_profiles_offer_title, p.name))
                .setMessage(context.getString(R.string.radio_profiles_offer_text, p.name))
                .setPositiveButton(R.string.radio_profiles_switch) { _, _ ->
                    switchTo(context, p)
                    onChanged()
                }
                .setNegativeButton(R.string.radio_profiles_not_now, null)
                .show()
        } else {
            // Radios with the same USB chips (an X6100 and an X6200, two Digirigs): the operator knows which
            MaterialAlertDialogBuilder(context)
                .setTitle(R.string.radio_profiles_which)
                .setItems(fits.map { it.name }.toTypedArray()) { _, which ->
                    switchTo(context, fits[which])
                    onChanged()
                }
                .setNegativeButton(R.string.radio_profiles_not_now, null)
                .show()
        }
        return true
    }

    private fun askName(context: Context, title: Int, current: String, onName: (String) -> Unit) {
        val pad = (16 * context.resources.displayMetrics.density).toInt()
        val field = TextInputEditText(context).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            setText(current)
            setSelection(current.length)
        }
        val layout = TextInputLayout(context).apply {
            hint = context.getString(R.string.radio_profiles_name_hint)
            counterMaxLength = MAX_NAME
            isCounterEnabled = true
            addView(field)
        }
        val box = FrameLayout(context).apply {
            setPadding(pad, pad / 2, pad, 0)
            addView(layout)
        }
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(title)
            .setView(box)
            .setPositiveButton(R.string.radio_profiles_save, null)
            .setNegativeButton(android.R.string.cancel, null)
            .show()
        // Kept open until there is a name
        dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val name = field.text?.toString().orEmpty().trim().take(MAX_NAME)
            if (name.isEmpty()) {
                layout.error = context.getString(R.string.radio_profiles_name_needed)
            } else {
                dialog.dismiss()
                onName(name)
            }
        }
    }
}
