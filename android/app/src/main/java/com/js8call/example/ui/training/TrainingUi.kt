package com.js8call.example.ui.training

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.text.util.Linkify
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import com.google.android.material.R as MaterialR
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.js8call.example.R
import com.js8call.example.model.EngineState
import com.js8call.example.training.Scenario
import com.js8call.example.training.ScenarioException
import com.js8call.example.training.ScenarioLibrary
import com.js8call.example.training.ScenarioPlayer
import com.js8call.example.training.TrainingSession
import com.js8call.example.ui.MonitorViewModel
import com.js8call.example.ui.RadioControls
import java.lang.ref.WeakReference
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The JS8-Training build's screens: a small bar at the top of every screen (scenario, clock,
 * play/pause), a sheet to pick a scenario and control playback, history notes that pop up as the
 * scenario reaches them, and a History screen with the briefing, the notes so far, the lessons
 * learned and the sources. Only installed when [TrainingSession.enabled].
 */
object TrainingUi {

    // Replaced by each install(), so at most one finished activity is held until the next one.
    // (Nothing else holds the launcher, so it can't be a weak reference.)
    private var importer: ActivityResultLauncher<Array<String>>? = null

    // Weak references: this object outlives the activity, and the dialogs point back to it.
    private var sheetRef: WeakReference<BottomSheetDialog>? = null
    private var noteDialogRef: WeakReference<AlertDialog>? = null
    private var sheet: BottomSheetDialog?
        get() = sheetRef?.get()
        set(value) {
            sheetRef = value?.let { WeakReference(it) }
        }
    private var noteDialog: AlertDialog?
        get() = noteDialogRef?.get()
        set(value) {
            noteDialogRef = value?.let { WeakReference(it) }
        }

    fun install(activity: AppCompatActivity, monitor: MonitorViewModel) {
        importer = activity.registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) importScenario(activity, uri)
        }

        val bar = barView(activity)
        activity.addContentView(
            bar,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END)
                .apply { setMargins(0, dp(activity, 6), dp(activity, 8), 0) }
        )
        bar.setOnClickListener { showSheet(activity, monitor) }
        TrainingSession.state.observe(activity) { renderBar(activity, bar, it) }

        TrainingSession.note.observe(activity) { note ->
            noteDialog?.dismiss()
            noteDialog = null
            if (note != null && !activity.isFinishing) noteDialog = showNote(activity, note)
        }

        // First run: nothing picked yet, so open the picker.
        if (PreferenceManager.getDefaultSharedPreferences(activity).getString(TrainingSession.PREF_SCENARIO, null) == null) {
            activity.window.decorView.post { if (!activity.isFinishing) showSheet(activity, monitor) }
        }
    }

    // ------------------------------------------------------------------ bar

    private fun barView(ctx: Context) = TextView(ctx).apply {
        textSize = 12f
        setTextColor(color(ctx, R.color.tac_ground))
        setTypeface(typeface, Typeface.BOLD)
        setPadding(dp(ctx, 10), dp(ctx, 4), dp(ctx, 10), dp(ctx, 4))
        background = GradientDrawable().apply {
            cornerRadius = dp(ctx, 12).toFloat()
            setColor(color(ctx, R.color.tac_accent))
        }
        elevation = dp(ctx, 4).toFloat()
        contentDescription = ctx.getString(R.string.training_bar_description)
    }

    private fun renderBar(ctx: Context, bar: TextView, s: TrainingSession.State) {
        val hidden = PreferenceManager.getDefaultSharedPreferences(ctx).getBoolean(TrainingSession.PREF_BAR_HIDDEN, false)
        bar.visibility = if (hidden) View.GONE else View.VISIBLE
        val scenario = s.scenario
        bar.text = if (scenario == null) {
            ctx.getString(R.string.training_bar_pick)
        } else {
            val icon = when {
                s.finished -> "■"
                s.playing -> "▶"
                else -> "❚❚"
            }
            ctx.getString(R.string.training_bar, icon, clock(scenario, s.elapsedMs, short = true), speedLabel(s.speed))
        }
    }

    // ------------------------------------------------------------------ sheet

    /** Open the scenario controls (from Settings, when the bar is hidden). */
    fun open(activity: AppCompatActivity) =
        showSheet(activity, androidx.lifecycle.ViewModelProvider(activity)[MonitorViewModel::class.java])

    private fun showSheet(activity: AppCompatActivity, monitor: MonitorViewModel) {
        sheet?.dismiss()
        val dialog = BottomSheetDialog(activity)
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(activity, 18), dp(activity, 14), dp(activity, 18), dp(activity, 24))
        }
        dialog.setContentView(ScrollView(activity).apply { addView(content) })

        fun render() {
            content.removeAllViews()
            val s = TrainingSession.state.value ?: TrainingSession.State()
            content.addView(text(activity, activity.getString(R.string.training_title), 20f, bold = true))
            content.addView(
                text(activity, activity.getString(R.string.training_intro), 13f, R.color.tac_text_dim).apply {
                    pad(activity, 4, 12)
                }
            )

            s.scenario?.let { content.addView(controls(activity, monitor, it, s) { render() }) }

            content.addView(text(activity, activity.getString(R.string.training_pick), 15f, bold = true).apply { pad(activity, 14, 6) })
            val entries = ScenarioLibrary.all(activity)
            if (entries.isEmpty()) content.addView(text(activity, activity.getString(R.string.training_none), 13f, R.color.tac_text_dim))
            entries.forEach { e -> content.addView(scenarioRow(activity, e, e.scenario.id == s.scenario?.id) { render() }) }
            content.addView(
                button(activity, activity.getString(R.string.training_import)) {
                    importer?.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
                }
            )

            content.addView(
                switch(activity, R.string.training_popups, TrainingSession.PREF_POPUPS, default = true)
            )
            content.addView(
                switch(activity, R.string.training_hide_bar, TrainingSession.PREF_BAR_HIDDEN, default = false) { TrainingSession.refresh() }
            )
        }
        render()
        val observer = androidx.lifecycle.Observer<TrainingSession.State> { st ->
            // Only the clock and buttons move while open; a full redraw is cheap at once a second.
            if (dialog.isShowing) content.findViewWithTag<TextView>(CLOCK_TAG)?.let { it.text = clockLine(activity, st) } ?: render()
            content.findViewWithTag<LinearProgressIndicator>(PROGRESS_TAG)?.let { setProgress(it, st) }
            content.findViewWithTag<MaterialButton>(PLAY_TAG)?.let { it.text = playLabel(activity, st) }
        }
        TrainingSession.state.observe(activity, observer)
        dialog.setOnDismissListener {
            TrainingSession.state.removeObserver(observer)
            if (sheet === dialog) sheet = null
        }
        sheet = dialog
        dialog.show()
    }

    private fun controls(
        activity: AppCompatActivity,
        monitor: MonitorViewModel,
        scenario: Scenario,
        s: TrainingSession.State,
        rerender: () -> Unit
    ): View {
        val box = card(activity)
        box.addView(text(activity, scenario.title, 16f, bold = true))
        box.addView(text(activity, scenario.kind.label, 12f, R.color.tac_accent))
        box.addView(text(activity, clockLine(activity, s), 13f, R.color.tac_text_dim).apply { tag = CLOCK_TAG })
        box.addView(
            LinearProgressIndicator(activity).apply {
                tag = PROGRESS_TAG
                max = 1000
                setProgress(this, s)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { topMargin = dp(activity, 8) }
            }
        )

        val buttons = row(activity)
        buttons.addView(
            button(activity, playLabel(activity, s), outlined = false) {
                val st = TrainingSession.state.value ?: return@button
                if (st.wantPlaying) {
                    TrainingSession.pause()
                } else {
                    // Play turns the (scenario) receiver on too.
                    val engine = monitor.status.value?.state
                    if (engine != EngineState.RUNNING && engine != EngineState.STARTING) RadioControls.start(activity, monitor)
                    TrainingSession.play()
                }
            }.apply { tag = PLAY_TAG }
        )
        buttons.addView(button(activity, activity.getString(R.string.training_skip)) { TrainingSession.skipToNext() })
        buttons.addView(
            button(activity, activity.getString(R.string.training_restart)) {
                TrainingSession.restart(activity)
                rerender()
            }
        )
        box.addView(buttons)

        val speeds = ChipGroup(activity).apply { isSingleSelection = true }
        ScenarioPlayer.SPEEDS.forEach { sp ->
            speeds.addView(
                Chip(activity).apply {
                    text = speedLabel(sp)
                    isCheckable = true
                    isChecked = sp == s.speed
                    setOnClickListener {
                        TrainingSession.setSpeed(sp)
                        isChecked = true
                    }
                }
            )
        }
        box.addView(speeds)

        val more = row(activity)
        more.addView(button(activity, activity.getString(R.string.training_history)) { showHistory(activity, scenario) })
        box.addView(more)
        return box
    }

    private fun scenarioRow(activity: AppCompatActivity, entry: ScenarioLibrary.Entry, current: Boolean, rerender: () -> Unit): View {
        val sc = entry.scenario
        val box = card(activity, selected = current)
        box.addView(text(activity, sc.title, 15f, bold = true))
        val meta = buildList {
            add(sc.kind.label)
            add(activity.getString(R.string.training_length, duration(sc.durationMs)))
            if (entry.imported) add(activity.getString(R.string.training_imported))
        }.joinToString(" · ")
        box.addView(text(activity, meta, 12f, R.color.tac_accent))
        box.addView(text(activity, sc.summary, 13f, R.color.tac_text_dim, max = 4))
        box.setOnClickListener {
            if (current) return@setOnClickListener
            confirmStart(activity, sc) {
                TrainingSession.select(activity, sc)
                rerender()
                if (sc.briefing.isNotEmpty()) showHistory(activity, sc)
            }
        }
        if (entry.imported) {
            box.setOnLongClickListener {
                MaterialAlertDialogBuilder(activity)
                    .setTitle(R.string.training_delete_title)
                    .setMessage(sc.title)
                    .setPositiveButton(R.string.training_delete) { _, _ ->
                        ScenarioLibrary.delete(activity, sc.id)
                        rerender()
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
                true
            }
        }
        return box
    }

    /** A historical scenario says what is reconstructed before it starts. */
    private fun confirmStart(activity: AppCompatActivity, scenario: Scenario, start: () -> Unit) {
        val disclaimer = scenario.disclaimer
        if (disclaimer == null) {
            start()
            return
        }
        MaterialAlertDialogBuilder(activity)
            .setTitle(scenario.title)
            .setMessage(disclaimer)
            .setPositiveButton(R.string.training_start) { _, _ -> start() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun importScenario(activity: AppCompatActivity, uri: Uri) {
        try {
            val sc = ScenarioLibrary.import(activity, uri)
            android.widget.Toast.makeText(
                activity,
                activity.getString(R.string.training_import_done, sc.title),
                android.widget.Toast.LENGTH_SHORT
            )
                .show()
            sheet?.let { it.dismiss() }
        } catch (e: ScenarioException) {
            MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.training_import_failed)
                .setMessage(e.problems.take(12).joinToString("\n"))
                .setPositiveButton(android.R.string.ok, null)
                .show()
        } catch (e: java.io.IOException) {
            MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.training_import_failed)
                .setMessage(e.message ?: e.toString())
                .setPositiveButton(android.R.string.ok, null)
                .show()
        }
    }

    // ------------------------------------------------------------------ notes and history

    private fun showNote(activity: AppCompatActivity, note: Scenario.Event.Note): AlertDialog {
        val scenario = TrainingSession.state.value?.scenario
        val body = SpannableStringBuilder(note.body)
        note.sources.mapNotNull { scenario?.sources?.getOrNull(it) }.forEach { source ->
            body.append("\n\n")
            body.append(
                activity.getString(R.string.training_source, source.title),
                StyleSpan(Typeface.ITALIC),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            source.url?.let { body.append("\n").append(it) }
        }
        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle(note.kind?.let { "$it · ${note.title}" } ?: note.title)
            .setView(scrollingText(activity, body))
            .setPositiveButton(if (note.pause) R.string.training_note_continue else R.string.training_note_close, null)
            .setCancelable(true)
            .create()
        dialog.setOnDismissListener { if (noteDialog === dialog) TrainingSession.dismissNote() }
        dialog.show()
        return dialog
    }

    /** Briefing, the notes reached so far, lessons learned and sources, in one scrolling page. */
    private fun showHistory(activity: AppCompatActivity, scenario: Scenario, all: Boolean = false) {
        val b = SpannableStringBuilder()
        fun heading(t: String) {
            if (b.isNotEmpty()) b.append("\n\n")
            b.append(t, StyleSpan(Typeface.BOLD), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            b.setSpan(RelativeSizeSpan(1.15f), b.length - t.length, b.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            b.append("\n")
        }
        fun section(t: String, body: String) {
            b.append("\n").append(t, StyleSpan(Typeface.BOLD), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE).append("\n").append(body).append("\n")
        }
        scenario.disclaimer?.let {
            heading(activity.getString(R.string.training_about))
            b.append(it).append("\n")
        }
        if (scenario.briefing.isNotEmpty()) {
            heading(activity.getString(R.string.training_briefing))
            scenario.briefing.forEach { section(it.title, it.body) }
        }
        val current = TrainingSession.state.value?.scenario?.id == scenario.id
        val reached = if (current) TrainingSession.notesSoFar() else emptyList()
        val allNotes = scenario.events.filterIsInstance<Scenario.Event.Note>()
        val notes = if (all) allNotes else reached
        if (notes.isNotEmpty()) {
            heading(activity.getString(if (all) R.string.training_notes_all else R.string.training_notes_so_far))
            notes.forEach { n ->
                section("${clock(scenario, n.atMs, short = true)}  ${n.kind?.let { "$it · " }.orEmpty()}${n.title}", n.body)
            }
        }
        if (scenario.debrief.isNotEmpty()) {
            heading(activity.getString(R.string.training_debrief))
            scenario.debrief.forEach { section(it.title, it.body) }
        }
        if (scenario.sources.isNotEmpty()) {
            heading(activity.getString(R.string.training_sources))
            scenario.sources.forEachIndexed { i, src ->
                b.append("${i + 1}. ").append(src.title)
                src.note?.let { b.append(" (").append(it).append(")") }
                src.url?.let { b.append("\n   ").append(it) }
                b.append("\n")
            }
        }
        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle(scenario.title)
            .setView(scrollingText(activity, b))
            .setPositiveButton(R.string.training_note_close, null)
        // Every note at once, for reading the history without playing it (it gives the story away).
        if (!all && allNotes.size > reached.size) {
            dialog.setNeutralButton(R.string.training_show_all) { _, _ -> showHistory(activity, scenario, all = true) }
        }
        dialog.show()
    }

    private fun scrollingText(ctx: Context, body: CharSequence) = ScrollView(ctx).apply {
        addView(
            TextView(ctx).apply {
                text = body
                textSize = 14f
                setTextColor(color(ctx, R.color.tac_text))
                setPadding(dp(ctx, 22), dp(ctx, 8), dp(ctx, 22), dp(ctx, 8))
                setTextIsSelectable(true)
                Linkify.addLinks(this, Linkify.WEB_URLS)
            }
        )
    }

    // ------------------------------------------------------------------ formatting

    private fun clockLine(ctx: Context, s: TrainingSession.State): String {
        val sc = s.scenario ?: return ""
        val state = when {
            s.finished -> ctx.getString(R.string.training_state_finished)
            s.playing -> ctx.getString(R.string.training_state_playing)
            s.wantPlaying && !s.radioOn -> ctx.getString(R.string.training_state_radio_off)
            s.wantPlaying -> ctx.getString(R.string.training_state_note)
            else -> ctx.getString(R.string.training_state_paused)
        }
        return ctx.getString(
            R.string.training_clock,
            clock(sc, s.elapsedMs, short = false),
            duration(s.elapsedMs),
            duration(s.durationMs),
            state
        )
    }

    /** The scenario's own clock (its start time plus elapsed time, in its time zone), or elapsed time. */
    internal fun clock(scenario: Scenario, elapsedMs: Long, short: Boolean): String {
        val start = scenario.startUtcMs ?: return "T+${duration(elapsedMs)}"
        val zone = scenario.timeZone?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: ZoneId.of("UTC")
        val pattern = if (short) "HH:mm" else "EEE d MMM yyyy, HH:mm z"
        return DateTimeFormatter.ofPattern(pattern, Locale.US).withZone(zone).format(Instant.ofEpochMilli(start + elapsedMs))
    }

    internal fun duration(ms: Long): String {
        val total = ms / 1000
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s) else String.format(Locale.US, "%d:%02d", m, s)
    }

    private fun speedLabel(speed: Double) = if (speed == Math.floor(speed)) "${speed.toInt()}×" else "$speed×"

    private fun playLabel(ctx: Context, s: TrainingSession.State) = ctx.getString(
        when {
            s.wantPlaying -> R.string.training_pause
            s.elapsedMs > 0 -> R.string.training_resume
            else -> R.string.training_play
        }
    )

    private fun setProgress(bar: LinearProgressIndicator, s: TrainingSession.State) {
        bar.progress = if (s.durationMs > 0) ((s.elapsedMs * 1000) / s.durationMs).toInt().coerceIn(0, 1000) else 0
    }

    // ------------------------------------------------------------------ views

    private const val CLOCK_TAG = "training_clock"
    private const val PROGRESS_TAG = "training_progress"
    private const val PLAY_TAG = "training_play"

    private fun dp(ctx: Context, v: Int) = (v * ctx.resources.displayMetrics.density).toInt()
    private fun color(ctx: Context, id: Int) = ContextCompat.getColor(ctx, id)

    private fun TextView.pad(ctx: Context, top: Int, bottom: Int) = setPadding(0, dp(ctx, top), 0, dp(ctx, bottom))

    private fun card(ctx: Context, selected: Boolean = false) = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(ctx, 14), dp(ctx, 12), dp(ctx, 14), dp(ctx, 12))
        background = GradientDrawable().apply {
            cornerRadius = dp(ctx, 10).toFloat()
            setColor(color(ctx, if (selected) R.color.tac_card_selected else R.color.tac_card))
            setStroke(dp(ctx, 1), color(ctx, if (selected) R.color.tac_accent else R.color.tac_border))
        }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { bottomMargin = dp(ctx, 10) }
    }

    private fun text(ctx: Context, s: CharSequence, size: Float, c: Int = R.color.tac_text, bold: Boolean = false, max: Int = 0) =
        TextView(ctx).apply {
            text = s
            textSize = size
            setTextColor(color(ctx, c))
            if (bold) setTypeface(typeface, Typeface.BOLD)
            if (max > 0) {
                maxLines = max
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
        }

    private fun button(ctx: Context, label: String, outlined: Boolean = true, onClick: () -> Unit) = MaterialButton(
        ctx,
        null,
        if (outlined) MaterialR.attr.materialButtonOutlinedStyle else MaterialR.attr.materialButtonStyle
    ).apply {
        text = label
        isAllCaps = false
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { marginEnd = dp(ctx, 8) }
    }

    private fun row(ctx: Context) = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(ctx, 6), 0, 0)
    }

    private fun switch(ctx: Context, label: Int, key: String, default: Boolean, changed: () -> Unit = {}) = MaterialSwitch(ctx).apply {
        text = ctx.getString(label)
        setTextColor(color(ctx, R.color.tac_text))
        val prefs = PreferenceManager.getDefaultSharedPreferences(ctx)
        isChecked = prefs.getBoolean(key, default)
        setOnCheckedChangeListener { _, on ->
            prefs.edit { putBoolean(key, on) }
            changed()
        }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(ctx, 8) }
    }
}
