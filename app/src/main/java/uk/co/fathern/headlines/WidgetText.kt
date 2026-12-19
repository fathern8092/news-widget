package uk.co.fathern.headlines

import android.graphics.Typeface
import android.text.SpannableString
import android.text.Spanned
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.util.TypedValue
import android.widget.RemoteViews

internal data class WidgetText(val size: Size = Size.DEFAULT, val style: Style = Style.REGULAR) {
    enum class Size(val label: String, val headlineSp: Int) {
        SMALL("Small", 13), DEFAULT("Default", 14), LARGE("Large", 16), EXTRA_LARGE("XL", 18)
    }

    enum class Style(val label: String) {
        REGULAR("Regular"), BOLD("Bold"), ITALIC("Italic"), SERIF("Serif")
    }

    // Framework spans survive RemoteViews parceling and keep the text accessible.
    private fun styled(value: String): CharSequence {
        if (value.isEmpty()) return value
        val span = when (style) {
            Style.REGULAR -> return value
            Style.BOLD -> StyleSpan(Typeface.BOLD)
            Style.ITALIC -> StyleSpan(Typeface.ITALIC)
            Style.SERIF -> TypefaceSpan("serif")
        }
        return SpannableString(value).apply {
            setSpan(span, 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private fun RemoteViews.text(id: Int, value: String, offset: Int) {
        setTextViewTextSize(id, TypedValue.COMPLEX_UNIT_SP, (size.headlineSp + offset).toFloat())
        setTextViewText(id, styled(value))
    }

    fun widget(views: RemoteViews, source: String, status: String, empty: String) {
        views.text(R.id.source, source, 2)
        views.text(R.id.status, status, -2)
        views.text(R.id.empty, empty, 1)
    }

    fun story(views: RemoteViews, title: String, summary: String, age: String) {
        views.text(R.id.headline, title, 0)
        views.text(R.id.summary, summary, -2)
        views.text(R.id.age, age, -2)
    }
}
