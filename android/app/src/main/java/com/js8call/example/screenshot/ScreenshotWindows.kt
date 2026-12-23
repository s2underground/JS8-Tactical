package com.js8call.example.screenshot

import android.content.Context
import android.text.Editable
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.LayoutInflaterCompat
import com.js8call.example.R
import com.js8call.example.util.quietly
import java.util.Collections
import java.util.WeakHashMap

/**
 * The one place text reaches the screen: every window of the app (the main screen, dialogs,
 * bottom sheets, menus, drop-downs) is watched just before it draws, and every text view in it
 * shows its text through [MaskingTransformation] while [ScreenshotMode] is on. Text views made
 * in code, recycled list rows and text set at any time are all covered, because the check runs
 * before each frame rather than when the text is set.
 *
 * Windows are found through the activity's layout inflater ([install]): dialogs, sheets and
 * menus inflate their frames with a copy of it, so the first view inflated for a new window
 * hooks that window before its first frame.
 *
 * Not covered here (they call [ScreenshotMode.text] themselves): the map (drawn by MapLibre),
 * views that draw text on a canvas, notifications and toasts (drawn by the system). Text boxes
 * being typed into are left alone, except for their hint: what you type is what you see.
 */
object ScreenshotWindows {
    /** Every window being watched (weakly: closed dialogs go away by themselves). */
    private val roots: MutableSet<View> = Collections.newSetFromMap(WeakHashMap())

    init {
        // Turned on or off, or new aliases: every open window draws again, through the check below.
        // (A new layout pass as well as a redraw: a window that has not drawn yet ignores invalidate.)
        ScreenshotMode.addListener {
            roots.toList().forEach {
                if (it.isAttachedToWindow) {
                    it.requestLayout()
                    it.invalidate()
                }
            }
        }
    }

    /** Call from the activity's onCreate before super.onCreate, so the inflater is ours first. */
    fun install(activity: AppCompatActivity) {
        val inflater = activity.layoutInflater
        if (inflater.factory2 != null) return
        val delegate = activity.delegate
        LayoutInflaterCompat.setFactory2(
            inflater,
            object : LayoutInflater.Factory2 {
                override fun onCreateView(parent: View?, name: String, context: Context, attrs: AttributeSet): View? {
                    // AppCompat makes the view as it would have with its own factory installed.
                    val view = delegate.createView(parent, name, context, attrs)
                    (parent ?: view)?.let { quietly { watch(it) } }
                    return view
                }

                override fun onCreateView(name: String, context: Context, attrs: AttributeSet): View? =
                    onCreateView(null, name, context, attrs)
            }
        )
    }

    /** Watches the window [view] is in, or will be in once it is attached. */
    fun watch(view: View) {
        if (view.isAttachedToWindow) {
            watchRoot(view.rootView)
        } else if (view.getTag(R.id.screenshot_pending) == null) {
            view.setTag(R.id.screenshot_pending, true)
            view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    v.removeOnAttachStateChangeListener(this)
                    v.setTag(R.id.screenshot_pending, null)
                    watchRoot(v.rootView)
                }

                override fun onViewDetachedFromWindow(v: View) = Unit
            })
        }
    }

    private fun watchRoot(root: View) {
        if (root.getTag(R.id.screenshot_root) != null) return
        val watcher = RootWatcher()
        root.setTag(R.id.screenshot_root, watcher)
        roots.add(root)
        // A dialog shown again gets a new tree observer: follow it.
        root.addOnAttachStateChangeListener(watcher)
        if (root.isAttachedToWindow) watcher.onViewAttachedToWindow(root)
    }

    private class RootWatcher :
        View.OnAttachStateChangeListener,
        ViewTreeObserver.OnPreDrawListener {
        private var root: View? = null
        private var seen = 0

        override fun onViewAttachedToWindow(v: View) {
            root = v
            seen = 0
            v.viewTreeObserver.addOnPreDrawListener(this)
        }

        override fun onViewDetachedFromWindow(v: View) {
            v.viewTreeObserver.removeOnPreDrawListener(this)
            root = null
        }

        /** Returns false (draw again) after changing anything, so no frame shows unmasked text. */
        override fun onPreDraw(): Boolean {
            val r = root ?: return true
            val on = ScreenshotMode.enabled
            val generation = ScreenshotMode.generation
            val fresh = generation != seen
            if (!on && !fresh) return true
            seen = generation
            return !runCatching { apply(r, on, fresh) }.getOrDefault(false)
        }
    }

    /**
     * Brings every view under [view] in line with the setting. [fresh]: the setting changed, so
     * views that draw their own text redraw. Returns whether anything changed.
     */
    internal fun apply(view: View, on: Boolean, fresh: Boolean): Boolean {
        var changed = false
        if (view is TextView) changed = applyTo(view, on, fresh)
        if (fresh) view.invalidate()
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                if (apply(view.getChildAt(i), on, fresh)) changed = true
            }
        }
        return changed
    }

    private fun applyTo(tv: TextView, on: Boolean, fresh: Boolean): Boolean {
        var changed = false
        val current = tv.transformationMethod
        // A view's own text is masked only when it is not being edited (see the class comment).
        val maskText = on && tv !is EditText && tv.text !is Editable
        if (maskText) {
            if (current !is MaskingTransformation) {
                tv.transformationMethod = MaskingTransformation(current)
                changed = true
            } else if (fresh) {
                // New aliases: show the text through the new ones.
                tv.transformationMethod = MaskingTransformation(current.inner)
                changed = true
            }
        } else if (current is MaskingTransformation) {
            tv.transformationMethod = current.inner
            changed = true
        }
        if (applyToHint(tv, on)) changed = true
        return changed
    }

    /** Hints ("To Q1ABC") are swapped for their masked text, and put back when it is turned off. */
    private fun applyToHint(tv: TextView, on: Boolean): Boolean {
        val hint = tv.hint
        var saved = tv.getTag(R.id.screenshot_hint) as HintState?
        // The app set a new hint since: that is the real one now.
        if (saved != null && hint?.toString() != saved.shown) saved = null
        val original = saved?.original ?: hint
        if (original == null) {
            if (saved != null) tv.setTag(R.id.screenshot_hint, null)
            return false
        }
        val want = if (on) ScreenshotMode.text(original) else original
        val showing = hint?.toString()
        val wantText = want.toString()
        tv.setTag(R.id.screenshot_hint, if (on && wantText != original.toString()) HintState(original, wantText) else null)
        if (showing == wantText) return false
        tv.hint = want
        return true
    }

    private class HintState(val original: CharSequence, val shown: String)
}
