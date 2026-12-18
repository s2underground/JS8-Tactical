package com.js8call.example.ui

import android.app.Dialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isEmpty
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentManager
import androidx.preference.PreferenceManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.js8call.example.AppBroadcasts
import com.js8call.example.R
import com.js8call.example.service.JS8EngineService
import com.js8call.example.wwv.WwvCheck
import com.js8call.example.wwv.WwvDecoder
import com.js8call.example.wwv.WwvFamily
import com.js8call.example.wwv.WwvFormat
import com.js8call.example.wwv.WwvSignal
import com.js8call.example.wwv.WwvStation
import com.js8call.example.wwv.WwvSync
import com.js8call.example.wwv.WwvSyncState
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Sync clock from WWV / WWVH / CHU (issue #141): listens to a time station through the radio, shows
 * how far this device's clock is from the station's time, and on the operator's word sets the app's
 * time correction. With rig control the app tunes the radio there and back; without it the operator
 * tunes by hand. Nothing is sent while it listens (the service holds every send, heartbeats and
 * automatic replies included), and the device clock itself is not changed.
 *
 * The decoder is adapted from doodlecomms' GPS UTC Clock + WWV Decoder (MIT); the rules live in
 * [WwvSync], the radio side in JS8EngineService.
 */
class WwvTimeSyncDialog : DialogFragment() {

    private lateinit var body: TextView
    private lateinit var choices: RadioGroup
    private lateinit var progress: LinearProgressIndicator

    /** From the service's last answer. */
    private var canTune: Boolean? = null
    private var dialHz = 0L
    private var refused: String? = null

    /** Frequencies on the radio buttons, by view id; 0 = tuned by hand. */
    private val choiceHz = HashMap<Int, Long>()

    /** What was last started, for "Measure again". */
    private var lastStartHz = -1L

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            canTune = intent.getBooleanExtra(JS8EngineService.EXTRA_WWV_CAN_TUNE, false)
            dialHz = intent.getLongExtra(JS8EngineService.EXTRA_WWV_DIAL_HZ, dialHz)
            intent.getStringExtra(JS8EngineService.EXTRA_WWV_REFUSED)?.let { refused = it }
            render()
        }
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val ctx = requireContext()
        val pad = (24 * ctx.resources.displayMetrics.density).toInt()
        body = TextView(ctx).apply {
            textSize = 15f
            setLineSpacing(0f, 1.15f)
        }
        choices = RadioGroup(ctx).apply { orientation = RadioGroup.VERTICAL }
        progress = LinearProgressIndicator(ctx).apply { isIndeterminate = true }
        val content = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 3, pad, 0)
            addView(body)
            addView(
                choices,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin =
                        pad / 3
                }
            )
            addView(
                progress,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin =
                        pad / 2
                }
            )
        }
        val dialog = MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.wwv_title)
            .setView(ScrollView(ctx).apply { addView(content) })
            // Labels and actions are set in render(); null listeners keep the dialog open.
            .setPositiveButton(R.string.wwv_start, null)
            .setNeutralButton(R.string.wwv_use_now, null)
            .setNegativeButton(R.string.wwv_close, null)
            .create()
        // Closing goes through the buttons, so the service always hears that the sync is over.
        isCancelable = false
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { onPositive() }
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { onNeutral() }
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener { onNegative() }
            render()
        }
        return dialog
    }

    override fun onStart() {
        super.onStart()
        AppBroadcasts.register(requireContext(), receiver, IntentFilter(JS8EngineService.ACTION_WWV_SYNC_STATE))
        // Only a running receiver is asked: asking would otherwise start the service for nothing.
        if (JS8EngineService.engineRunning) send(JS8EngineService.ACTION_WWV_SYNC_QUERY)
        render()
    }

    override fun onStop() {
        AppBroadcasts.unregister(receiver)
        super.onStop()
    }

    private fun send(action: String, extras: Intent.() -> Unit = {}) {
        val ctx = context ?: return
        ctx.startService(Intent(ctx, JS8EngineService::class.java).setAction(action).apply(extras))
    }

    // ---------------------------------------------------------------- stages

    private enum class Stage { NOT_RUNNING, CHECKING, REFUSED, SETUP, TUNING, LISTENING, RESULT, FAILED }

    private fun stage(): Stage {
        val st = JS8EngineService.wwvState
        return when {
            st != null && st.phase == WwvSyncState.Phase.TUNING -> Stage.TUNING
            st != null && st.phase == WwvSyncState.Phase.LISTENING -> Stage.LISTENING
            st != null && st.phase == WwvSyncState.Phase.DONE -> Stage.RESULT
            st != null -> Stage.FAILED
            refused != null -> Stage.REFUSED
            !JS8EngineService.engineRunning -> Stage.NOT_RUNNING
            canTune == null -> Stage.CHECKING
            else -> Stage.SETUP
        }
    }

    private fun onPositive() {
        val st = JS8EngineService.wwvState
        when (stage()) {
            Stage.SETUP -> {
                val hz = choiceHz[choices.checkedRadioButtonId] ?: 0L
                start(hz)
            }

            Stage.RESULT -> {
                val r = st?.result ?: return
                if (!WwvSync.usable(r)) return
                val offset = WwvSync.offsetMs(r)
                send(JS8EngineService.ACTION_SET_TIME_DRIFT) { putExtra(JS8EngineService.EXTRA_TIME_DRIFT_MS, offset) }
                Toast.makeText(
                    requireContext(),
                    getString(R.string.wwv_applied, r.station.label, signedSeconds(offset)),
                    Toast.LENGTH_SHORT
                ).show()
                close()
            }

            Stage.FAILED -> if (st != null && !st.tunedByApp) {
                // Still tuned by hand: listen again straight away (sends stay held throughout).
                start(0L)
            } else {
                // Back to the choices: this sync is over and the radio is back.
                send(JS8EngineService.ACTION_WWV_SYNC_FINISH)
            }

            Stage.REFUSED -> {
                refused = null
                render()
            }

            else -> Unit
        }
    }

    private fun onNeutral() {
        when (stage()) {
            Stage.LISTENING -> send(JS8EngineService.ACTION_WWV_SYNC_STOP) { putExtra(JS8EngineService.EXTRA_WWV_USE_NOW, true) }

            // The same choice again; the service starts afresh without letting sends through in between.
            Stage.RESULT -> start(JS8EngineService.wwvState?.frequencyHz ?: lastStartHz.coerceAtLeast(0L))

            else -> Unit
        }
    }

    private fun onNegative() {
        when (stage()) {
            Stage.TUNING, Stage.LISTENING -> send(JS8EngineService.ACTION_WWV_SYNC_STOP) {
                putExtra(JS8EngineService.EXTRA_WWV_USE_NOW, false)
            }

            Stage.RESULT, Stage.FAILED -> close()

            else -> dismissAllowingStateLoss()
        }
    }

    private fun start(hz: Long) {
        lastStartHz = hz
        refused = null
        send(JS8EngineService.ACTION_WWV_SYNC_START) {
            putExtra(JS8EngineService.EXTRA_WWV_FREQUENCY_HZ, hz)
            putExtra(JS8EngineService.EXTRA_WWV_FAMILY, ((if (hz > 0) WwvSignal.familyOf(hz) else null) ?: WwvFamily.ANY).name)
        }
    }

    /** The operator is done with this sync (the radio is back, or they put it back): sends may go again. */
    private fun close() {
        send(JS8EngineService.ACTION_WWV_SYNC_FINISH)
        dismissAllowingStateLoss()
    }

    // ---------------------------------------------------------------- render

    private fun render() {
        if (!isAdded) return
        val d = dialog as? AlertDialog ?: return
        val positive = d.getButton(AlertDialog.BUTTON_POSITIVE) ?: return
        val neutral = d.getButton(AlertDialog.BUTTON_NEUTRAL)
        val negative = d.getButton(AlertDialog.BUTTON_NEGATIVE)
        val st = JS8EngineService.wwvState
        val stage = stage()
        progress.visibility = if (stage == Stage.TUNING || stage == Stage.LISTENING || stage == Stage.CHECKING) View.VISIBLE else View.GONE
        choices.visibility = if (stage == Stage.SETUP) View.VISIBLE else View.GONE
        positive.visibility = View.VISIBLE
        neutral?.visibility = View.GONE
        negative?.setText(R.string.wwv_close)
        when (stage) {
            Stage.NOT_RUNNING -> {
                body.setText(R.string.wwv_refused_not_running)
                positive.visibility = View.GONE
            }

            Stage.CHECKING -> {
                body.setText(R.string.wwv_checking)
                positive.visibility = View.GONE
            }

            Stage.REFUSED -> {
                body.text = refused
                positive.setText(R.string.wwv_back)
            }

            Stage.SETUP -> renderSetup(positive)

            Stage.TUNING -> {
                body.text = getString(R.string.wwv_tuning, WwvFormat.mhz(st!!.frequencyHz))
                positive.visibility = View.GONE
                negative?.setText(R.string.wwv_stop)
            }

            Stage.LISTENING -> renderListening(st!!, positive, neutral, negative)

            Stage.RESULT -> renderResult(st!!, positive, neutral, negative)

            Stage.FAILED -> renderFailed(st!!, positive)
        }
    }

    private fun renderSetup(positive: Button) {
        positive.setText(R.string.wwv_start)
        val tune = canTune == true
        body.text = getString(if (tune) R.string.wwv_setup_tune else R.string.wwv_setup_by_hand)
        if (choices.isEmpty() || choices.tag != tune) {
            choices.removeAllViews()
            choiceHz.clear()
            choices.tag = tune
            val ctx = requireContext()
            fun add(label: String, hz: Long) {
                val b = RadioButton(ctx).apply {
                    id = View.generateViewId()
                    text = label
                }
                choiceHz[b.id] = hz
                choices.addView(b)
            }
            if (tune) {
                val hour = Calendar.getInstance(TimeZone.getTimeZone("UTC")).get(Calendar.HOUR_OF_DAY)
                for (hz in WwvFormat.offered(hour)) {
                    val name = getString(if (WwvSignal.familyOf(hz) == WwvFamily.CHU) R.string.wwv_choice_chu else R.string.wwv_choice_wwv)
                    add(getString(R.string.wwv_choice, name, WwvFormat.mhz(hz)), hz)
                }
            }
            add(getString(R.string.wwv_choice_by_hand), 0L)
            choices.check(choices.getChildAt(0).id)
        }
    }

    private fun renderListening(st: WwvSyncState, positive: Button, neutral: Button?, negative: Button?) {
        positive.visibility = View.GONE
        negative?.setText(R.string.wwv_stop)
        val p = st.progress
        val r = p?.result
        val where = if (st.tunedByApp) {
            getString(R.string.wwv_listening_on, WwvFormat.mhz(st.frequencyHz))
        } else {
            getString(R.string.wwv_listening_by_hand)
        }
        val lines = mutableListOf(
            where + " " + getString(R.string.wwv_listening_time, (p?.secondsHeard ?: 0.0).roundToInt(), WwvSync.MAX_LISTEN_S.roundToInt())
        )
        if (p != null) {
            lines +=
                getString(
                    R.string.wwv_listening_meter,
                    p.levelDbfs.roundToInt(),
                    p.tickSnr.roundToInt(),
                    WwvDecoder.MIN_TICK_SNR.roundToInt()
                )
        }
        lines += when {
            r == null -> getString(R.string.wwv_status_starting)

            !r.ok -> getString(R.string.wwv_status_problem, r.reason)

            !r.minuteFound -> getString(R.string.wwv_status_ticks, r.station.label)

            r.check == WwvCheck.SECONDS && abs(r.clockErrorS) > WwvSync.SECONDS_ONLY_MAX_S ->
                if (r.station == WwvStation.CHU) getString(R.string.wwv_status_big_chu) else getString(R.string.wwv_status_big)

            r.check == WwvCheck.SECONDS -> getString(R.string.wwv_status_minute, r.station.label)

            else -> getString(R.string.wwv_status_code)
        }
        lines += getString(R.string.wwv_sending_paused)
        body.text = lines.joinToString("\n\n")
        neutral?.visibility = if (WwvSync.usable(r)) View.VISIBLE else View.GONE
        neutral?.setText(R.string.wwv_use_now)
    }

    private fun renderResult(st: WwvSyncState, positive: Button, neutral: Button?, negative: Button?) {
        val r = st.result ?: return
        val current = PreferenceManager.getDefaultSharedPreferences(requireContext()).getLong(JS8EngineService.PREF_TIME_DRIFT_MS, 0L)
        val grid = PreferenceManager.getDefaultSharedPreferences(requireContext()).getString("grid", "").orEmpty()
        val lines = mutableListOf<String>()
        val station = r.station.label
        val usable = WwvSync.usable(r)
        if (usable) {
            val errMs = (r.clockErrorS * 1000).roundToInt()
            lines += when {
                abs(errMs) < 50 -> getString(R.string.wwv_clock_right, station)
                errMs > 0 -> getString(R.string.wwv_clock_fast, seconds(abs(errMs).toLong()), station)
                else -> getString(R.string.wwv_clock_slow, seconds(abs(errMs).toLong()), station)
            }
            lines += getString(R.string.gps_time_correction, signedSeconds(current), signedSeconds(WwvSync.offsetMs(r)))
        } else {
            lines += getString(R.string.wwv_fraction_only)
        }
        val checkedBy = getString(
            when (r.check) {
                WwvCheck.DATE -> R.string.wwv_checked_code
                WwvCheck.SECONDS -> if (r.station == WwvStation.CHU) R.string.wwv_checked_pulse else R.string.wwv_checked_tone
                WwvCheck.FRACTION -> R.string.wwv_checked_fraction
            }
        )
        val band = if (st.tunedByApp) " · " + WwvFormat.mhz(st.frequencyHz) else ""
        lines += getString(
            R.string.wwv_quality,
            station + band,
            checkedBy,
            r.snr.roundToInt(),
            String.format(Locale.US, "%.1f ms", r.spreadMs),
            r.secondsHeard.roundToInt()
        )
        if (usable) {
            WwvSync.concerns(r, current, WwvSignal.gridToLatLon(grid) != null).forEach { c ->
                lines += "⚠ " + getString(
                    when (c) {
                        WwvSync.Concern.MINUTE_UNCONFIRMED -> R.string.wwv_concern_minute
                        WwvSync.Concern.UNSTEADY -> R.string.wwv_concern_unsteady
                        WwvSync.Concern.TIME_CODE_UNCONFIRMED -> R.string.wwv_concern_code
                        WwvSync.Concern.NO_GRID -> R.string.wwv_concern_grid
                        WwvSync.Concern.LARGE_CHANGE -> R.string.gps_time_concern_large
                    }
                )
            }
        }
        radioLine(st)?.let { lines += it }
        lines += getString(R.string.wwv_note)
        body.text = lines.joinToString("\n\n")
        val concerns = if (usable) WwvSync.concerns(r, current, true) else emptyList()
        positive.visibility = if (usable) View.VISIBLE else View.GONE
        positive.setText(if (WwvSync.needsCare(concerns)) R.string.gps_time_apply_anyway else R.string.gps_time_apply)
        // Measuring again needs the radio back first when the app moved it.
        neutral?.visibility = if (!st.restoring && !st.restoreFailed) View.VISIBLE else View.GONE
        neutral?.setText(R.string.gps_time_again)
        negative?.setText(R.string.wwv_discard)
    }

    private fun renderFailed(st: WwvSyncState, positive: Button) {
        val lines = mutableListOf(getString(R.string.wwv_failed, st.failure ?: getString(R.string.wwv_failed_unknown)))
        lines += getString(R.string.wwv_failed_hints)
        radioLine(st)?.let { lines += it }
        body.text = lines.joinToString("\n\n")
        positive.setText(R.string.wwv_try_again)
        positive.visibility = if (st.restoring || st.restoreFailed) View.GONE else View.VISIBLE
    }

    /** Where the radio is, and what the operator has to do about it. */
    private fun radioLine(st: WwvSyncState): String? {
        val back = if (st.restoreDialHz > 0) WwvFormat.mhz(st.restoreDialHz) else getString(R.string.wwv_working_frequency)
        return when {
            !st.tunedByApp -> getString(R.string.wwv_radio_by_hand, back)
            st.restoring -> getString(R.string.wwv_radio_restoring, back)
            st.restoreFailed -> getString(R.string.wwv_radio_restore_failed, back)
            st.tuneFailed -> null
            else -> getString(R.string.wwv_radio_restored, back)
        }
    }

    private fun seconds(ms: Long) = String.format(Locale.US, "%.2f s", ms / 1000.0)
    private fun signedSeconds(ms: Long) = String.format(Locale.US, "%+.2f s", ms / 1000.0)

    companion object {
        const val TAG = "WwvTimeSync"

        fun show(fm: FragmentManager) {
            if (fm.findFragmentByTag(TAG) != null || fm.isStateSaved) return
            WwvTimeSyncDialog().show(fm, TAG)
        }
    }
}
