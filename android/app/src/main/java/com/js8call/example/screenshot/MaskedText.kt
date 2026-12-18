package com.js8call.example.screenshot

import android.graphics.Rect
import android.text.GetChars
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.method.TransformationMethod
import android.view.View

/**
 * Styled text with some characters replaced: the characters come from [chars] (as long as
 * [source]), the styling and links straight from [source], live, as the platform's own
 * single-line transformation does it. Taps on links still land on the right words.
 */
internal class MaskedText(private val source: Spanned, private val chars: CharArray) :
    CharSequence,
    GetChars,
    Spanned {

    override val length: Int get() = chars.size

    override fun get(index: Int): Char = chars[index]

    override fun subSequence(startIndex: Int, endIndex: Int): CharSequence {
        val out = SpannableString(String(chars, startIndex, endIndex - startIndex))
        TextUtils.copySpansFrom(source, startIndex, endIndex, Any::class.java, out, 0)
        return out
    }

    override fun toString(): String = String(chars)

    override fun getChars(start: Int, end: Int, dest: CharArray, destoff: Int) {
        System.arraycopy(chars, start, dest, destoff, end - start)
    }

    override fun <T : Any?> getSpans(start: Int, end: Int, type: Class<T>): Array<T> = source.getSpans(start, end, type)

    override fun getSpanStart(tag: Any?): Int = source.getSpanStart(tag)

    override fun getSpanEnd(tag: Any?): Int = source.getSpanEnd(tag)

    override fun getSpanFlags(tag: Any?): Int = source.getSpanFlags(tag)

    override fun nextSpanTransition(start: Int, limit: Int, type: Class<*>?): Int = source.nextSpanTransition(start, limit, type)
}

/**
 * Shows a text view's text through [ScreenshotMode.text], after whatever transformation the view
 * already had ([inner]: single line, all caps), which keeps working (an all-caps transformation
 * was already enabled by the view when it was set). The view's own text, the
 * one the app reads back, copies and sends, is never changed.
 */
internal class MaskingTransformation(val inner: TransformationMethod?) : TransformationMethod {
    override fun getTransformation(source: CharSequence?, view: View?): CharSequence? {
        val shown = inner?.getTransformation(source, view) ?: source ?: return null
        return ScreenshotMode.text(shown)
    }

    override fun onFocusChanged(view: View?, sourceText: CharSequence?, focused: Boolean, direction: Int, previouslyFocusedRect: Rect?) {
        inner?.onFocusChanged(view, sourceText, focused, direction, previouslyFocusedRect)
    }
}
