package com.js8call.example.ui

import android.content.Context
import android.text.InputType
import android.widget.LinearLayout
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.js8call.example.R
import java.util.Locale

/**
 * The operator's own frequencies, each with a name ("GhostNet", "Local Net"), listed after the
 * presets wherever a band is picked (issue #65). Any frequency, any name: nothing here limits
 * where the radio may go. Replaces the single "Custom Frequency" setting, which is carried over.
 */
object CustomFrequencies {

    const val PREF = "custom_frequencies"

    /** The old single custom frequency (MHz), read once and carried over. */
    const val LEGACY_PREF = "custom_frequency_mhz"
    const val MAX_LABEL = 32
    const val MAX_ENTRIES = 50

    data class Entry(val hz: Long, val label: String)

    /** One entry per line: "hz<TAB>label". */
    fun parse(raw: String?): List<Entry> = raw.orEmpty().lines().mapNotNull { line ->
        val tab = line.indexOf('\t')
        val hz = (if (tab < 0) line else line.substring(0, tab)).trim().toLongOrNull() ?: return@mapNotNull null
        if (hz <= 0) return@mapNotNull null
        Entry(hz, cleanLabel(if (tab < 0) "" else line.substring(tab + 1)))
    }.distinctBy { it.hz }.take(MAX_ENTRIES)

    fun encode(list: List<Entry>): String = list.joinToString("\n") { "${it.hz}\t${cleanLabel(it.label)}" }

    /** Labels are one line, no tabs, and short enough for a band list. */
    fun cleanLabel(label: String): String = label.replace(Regex("[\\t\\r\\n]+"), " ").trim().take(MAX_LABEL)

    /** From here up, a figure in the MHz box is more likely kHz (or Hz) than MHz. */
    const val KHZ_SUSPECT_MHZ = 1_000.0

    /** Nothing the app tunes goes this high; the Net Switcher has the same limit. */
    const val MAX_MHZ = 3_000.0

    /** What the operator typed in the MHz box. */
    sealed interface Typed {
        data class Ok(val hz: Long) : Typed

        /**
         * A kHz or Hz figure in the MHz box, such as "7110" (issue #124: saved as 7,110 MHz, and
         * the radio never moved). [guessHz] is what was most likely meant (7.110 MHz).
         * [asMhzHz] is the figure taken as MHz, when that is still a frequency the app could
         * tune (1,000 to 3,000 MHz); the operator can keep it by typing it again.
         */
        data class LooksLikeKhz(val guessHz: Long, val asMhzHz: Long?) : Typed

        data object Bad : Typed
    }

    /**
     * Reads the MHz box. Figures of 1,000 and up are taken as kHz (or Hz) typed by mistake,
     * unless [confirmedAsMhz] (the operator typed the same figure again after being asked).
     */
    fun readTyped(text: String, confirmedAsMhz: Boolean = false): Typed {
        val mhz = text.trim().replace(',', '.').toDoubleOrNull() ?: return Typed.Bad
        if (!mhz.isFinite() || mhz <= 0) return Typed.Bad
        val hz = Math.round(mhz * 1_000_000.0)
        if (hz <= 0) return Typed.Bad
        if (mhz < KHZ_SUSPECT_MHZ || (confirmedAsMhz && mhz < MAX_MHZ)) return Typed.Ok(hz)
        var guess = mhz
        while (guess >= KHZ_SUSPECT_MHZ) guess /= 1_000.0
        val guessHz = Math.round(guess * 1_000_000.0)
        if (guessHz <= 0) return Typed.Bad
        return Typed.LooksLikeKhz(guessHz, hz.takeIf { mhz < MAX_MHZ })
    }

    /** MHz typed by the operator to Hz; null unless it reads as a frequency in MHz (see [readTyped]). */
    fun parseMhz(text: String): Long? = (readTyped(text) as? Typed.Ok)?.hz

    /** 7107000 → "7.107"; 14078500 → "14.0785". */
    fun mhzText(hz: Long): String = String.format(Locale.US, "%.6f", hz / 1_000_000.0).trimEnd('0').trimEnd('.')

    /** How an entry reads in a band list, in the presets' "name - freq MHz" form. */
    fun bandLabel(e: Entry): String = "${e.label.ifBlank { "Custom" }} - ${mhzText(e.hz)} MHz"

    /** The saved list, carrying over the old single custom frequency the first time. */
    fun load(context: Context): List<Entry> {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        if (prefs.contains(PREF)) return parse(prefs.getString(PREF, null))
        val legacy = prefs.getString(LEGACY_PREF, null)?.let {
            when (val t = readTyped(it)) {
                is Typed.Ok -> t.hz
                is Typed.LooksLikeKhz -> t.guessHz
                Typed.Bad -> null
            }
        }
        val list = listOfNotNull(legacy?.let { Entry(it, "") })
        prefs.edit { putString(PREF, encode(list)) }
        return list
    }

    fun save(context: Context, list: List<Entry>) {
        PreferenceManager.getDefaultSharedPreferences(context).edit {
            putString(PREF, encode(list.distinctBy { it.hz }.take(MAX_ENTRIES)))
            remove(LEGACY_PREF)
        }
    }

    /** The list, with add, edit and delete. [onChanged] runs after every change. */
    fun manage(context: Context, onChanged: () -> Unit = {}) {
        val list = load(context)
        val items = list.map { bandLabel(it) }.toTypedArray()
        val b = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.custom_freq_title)
            .setPositiveButton(R.string.custom_freq_add) { _, _ ->
                edit(context, null) {
                    onChanged()
                    manage(context, onChanged)
                }
            }
            .setNegativeButton(R.string.custom_freq_done, null)
        if (items.isEmpty()) {
            b.setMessage(R.string.custom_freq_empty)
        } else {
            b.setItems(items) { _, which ->
                edit(context, list[which]) {
                    onChanged()
                    manage(context, onChanged)
                }
            }
        }
        b.show()
    }

    /** Add (entry null) or edit one frequency. */
    fun edit(context: Context, entry: Entry?, onChanged: () -> Unit) {
        val pad = (16 * context.resources.displayMetrics.density).toInt()
        val freqField = TextInputEditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setText(entry?.let { mhzText(it.hz) }.orEmpty())
        }
        val labelField = TextInputEditText(context).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            setText(entry?.label.orEmpty())
        }
        val freqLayout = TextInputLayout(context).apply {
            hint = context.getString(R.string.custom_freq_mhz_hint)
            addView(freqField)
        }
        val labelLayout = TextInputLayout(context).apply {
            hint = context.getString(R.string.custom_freq_label_hint)
            counterMaxLength = MAX_LABEL
            isCounterEnabled = true
            addView(labelField)
        }
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
            addView(freqLayout)
            addView(labelLayout)
        }
        val b = MaterialAlertDialogBuilder(context)
            .setTitle(if (entry == null) R.string.custom_freq_add_title else R.string.custom_freq_edit_title)
            .setView(box)
            .setPositiveButton(R.string.custom_freq_save, null)
            .setNegativeButton(android.R.string.cancel, null)
        if (entry != null) {
            b.setNeutralButton(R.string.custom_freq_delete) { _, _ ->
                save(context, load(context).filterNot { it.hz == entry.hz })
                onChanged()
            }
        }
        val dialog = b.create()
        // The figure last flagged as looking like kHz: typing it again keeps it as MHz
        var flagged: String? = null
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val text = freqField.text?.toString().orEmpty().trim()
                val hz = when (val t = readTyped(text, confirmedAsMhz = text == flagged)) {
                    is Typed.Ok -> t.hz

                    Typed.Bad -> {
                        freqLayout.error = context.getString(R.string.custom_freq_bad)
                        return@setOnClickListener
                    }

                    is Typed.LooksLikeKhz -> {
                        // Put the likely meaning in the box; one more tap on Save keeps it
                        val guess = mhzText(t.guessHz)
                        flagged = text.takeIf { t.asMhzHz != null }
                        freqField.setText(guess)
                        freqField.setSelection(guess.length)
                        freqLayout.error = if (t.asMhzHz != null) {
                            context.getString(R.string.custom_freq_khz_or_mhz, text, guess)
                        } else {
                            context.getString(R.string.custom_freq_khz, text, guess)
                        }
                        return@setOnClickListener
                    }
                }
                val updated = Entry(hz, cleanLabel(labelField.text?.toString().orEmpty()))
                val rest = load(context).filterNot { it.hz == entry?.hz || it.hz == hz }
                // Edits keep their place in the list; new ones go at the end.
                val at = entry?.let { e -> load(context).indexOfFirst { it.hz == e.hz } }?.takeIf { it >= 0 } ?: rest.size
                save(context, rest.toMutableList().apply { add(at.coerceAtMost(size), updated) })
                dialog.dismiss()
                onChanged()
            }
        }
        dialog.show()
    }
}
