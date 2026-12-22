package com.js8call.example.ui

import android.content.res.Configuration
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.google.android.material.chip.ChipGroup
import com.google.android.material.snackbar.Snackbar
import com.js8call.example.R

/** Below this width (at normal text size) a title, chips and buttons don't fit on one line. */
private const val ONE_LINE_HEADER_DP = 480

/**
 * True on a phone held upright (360 dp wide on a Galaxy S23), where a screen's header needs two
 * lines. Large system text counts as less width.
 */
internal fun isNarrow(c: Configuration): Boolean = c.screenWidthDp / c.fontScale.coerceAtLeast(1f) < ONE_LINE_HEADER_DP

internal val Fragment.narrow: Boolean get() = isNarrow(resources.configuration)

/**
 * A screen's header: title, a row of chips and buttons on one line, or on a phone the chips on a
 * line of their own, where they aren't squeezed out by the buttons.
 */
internal fun Fragment.chipHeader(title: View, chips: ChipGroup, buttons: List<View>): LinearLayout {
    val ctx = requireContext()
    val d = resources.displayMetrics.density
    fun dp(v: Int) = (v * d).toInt()
    val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
    val scroll = HorizontalScrollView(ctx).apply {
        isHorizontalScrollBarEnabled = false
        addView(chips)
    }
    val line = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    val header = if (narrow) {
        line.addView(title, LinearLayout.LayoutParams(0, wrap, 1f))
        LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(line, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, wrap))
            addView(scroll)
        }
    } else {
        line.addView(title)
        line.addView(scroll, LinearLayout.LayoutParams(0, wrap, 1f).apply { marginStart = dp(12) })
        line
    }
    buttons.forEach(line::addView)
    header.setBackgroundColor(ContextCompat.getColor(ctx, R.color.tac_panel))
    header.setPadding(dp(16), dp(6), dp(8), dp(6))
    return header
}

/** Room for the longest notice on a phone (Snackbar cuts text off after two lines). */
private const val NOTICE_LINES = 6

/**
 * Shows [text] in a Snackbar, in full, above the message box when the screen has one, so it covers
 * neither Send nor the tabs.
 */
internal fun View.notice(text: CharSequence, duration: Int) {
    val bar = Snackbar.make(this, text, duration)
    bar.setTextMaxLines(NOTICE_LINES)
    listOf(R.id.tpl_row, R.id.compose_container)
        .firstNotNullOfOrNull { id -> rootView.findViewById<View>(id)?.takeIf { it.isShown } }
        ?.let { bar.anchorView = it }
    // Material holds a waiting Snackbar only weakly: one shown while another is still up could be
    // garbage collected before its turn, and the notice was lost.
    rootView.setTag(R.id.latest_notice, bar)
    bar.show()
}

internal fun View.notice(text: Int, duration: Int) = notice(resources.getText(text), duration)
