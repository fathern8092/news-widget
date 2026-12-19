package uk.co.fathern.headlines

import android.appwidget.AppWidgetHostView
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.ColorDrawable
import android.os.Parcel
import android.text.Spanned
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.util.TypedValue
import android.view.View
import android.widget.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
class WidgetTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val story = Story("A news headline", "https://www.bbc.co.uk/news/articles/abc123",
        1000000, null, "The summary gives a little more detail.")
    private fun inflate(view: RemoteViews) = view.apply(context, AppWidgetHostView(context))

    @Test fun launcherUsesFullBleedAdaptiveIcon() {
        val icon = context.getDrawable(context.applicationInfo.icon) as AdaptiveIconDrawable
        assertEquals(context.getColor(R.color.launcher_red), (icon.background as ColorDrawable).color)
        assertNotNull(icon.foreground)
        assertNotNull(icon.monochrome)
    }

    @Test fun lightPaletteUsesSystemColours() {
        RuntimeEnvironment.setQualifiers("+notnight")
        checkPalette(android.R.color.system_accent2_50, android.R.color.system_accent1_600,
            android.R.color.system_neutral1_900, android.R.color.system_neutral2_700)
    }

    @Test fun darkPaletteUsesSystemColours() {
        RuntimeEnvironment.setQualifiers("+night")
        checkPalette(android.R.color.system_accent2_900, android.R.color.system_accent1_200,
            android.R.color.system_neutral1_50, android.R.color.system_neutral2_200)
    }

    private fun checkPalette(paper: Int, action: Int, ink: Int, muted: Int) {
        val widget = inflate(NewsWidget.views(context, emptyList(), false))
        val background = widget.background as android.graphics.drawable.GradientDrawable
        assertEquals(context.getColor(paper), background.color!!.defaultColor)
        assertEquals(context.getColor(action), context.getColor(R.color.action))
        fun headlineColour() = inflate(NewsWidget.row(context, story, true))
            .findViewById<TextView>(R.id.headline).currentTextColor
        assertEquals(context.getColor(ink), headlineColour())
        ReadStories.mark(context, story.url)
        assertEquals(context.getColor(muted), headlineColour())
    }

    private fun launchSettings() = run {
        // Robolectric skips automatic startup providers for this application.
        if (!androidx.work.WorkManager.isInitialized()) {
            androidx.work.WorkManager.initialize(context, androidx.work.Configuration.Builder().build())
        }
        Robolectric.buildActivity(MainActivity::class.java).setup()
    }

    @Test fun settingsLaunchWithDefaultOptions() {
        val controller = launchSettings()
        try {
            val root = controller.get().findViewById<FrameLayout>(android.R.id.content)
            val hits = arrayListOf<View>()
            assertEquals("News Widget", context.applicationInfo.loadLabel(context.packageManager).toString())
            root.findViewsWithText(hits, "News Widget", View.FIND_VIEWS_WITH_TEXT)
            assertEquals(1, hits.size)
            hits.clear()
            root.findViewsWithText(hits, "Check for updates", View.FIND_VIEWS_WITH_TEXT)
            assertEquals(1, hits.size)
            assertEquals(30, WidgetSettings.interval(context))
            assertTrue(WidgetSettings.photos(context))
            assertTrue(WidgetSettings.summaries(context))
            hits.clear()
            root.findViewsWithText(hits, "Manual", View.FIND_VIEWS_WITH_TEXT)
            hits.single().performClick()
            assertEquals(0, WidgetSettings.interval(context))
        } finally { controller.pause().stop().destroy() }
    }

    private fun sp(value: Int) = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP, value.toFloat(), context.resources.displayMetrics)

    @Test fun textChoicesUpdatePreviewAndSurviveRecreation() {
        val controller = launchSettings()
        fun choice(label: String): View {
            val hits = arrayListOf<View>()
            controller.get().findViewById<View>(android.R.id.content)
                .findViewsWithText(hits, label, View.FIND_VIEWS_WITH_TEXT)
            return hits.single()
        }
        fun preview() = controller.get().findViewById<TextView>(R.id.headline)
        try {
            assertTrue(choice("Default").isSelected)
            assertTrue(choice("Regular").isSelected)
            assertEquals(sp(14), preview().textSize, 0.1f)
            choice("Large").performClick()
            choice("Bold").performClick()
            assertEquals(sp(16), preview().textSize, 0.1f)
            val title = preview().text as Spanned
            assertEquals(Typeface.BOLD, title.getSpans(0, title.length, StyleSpan::class.java).single().style)
            choice("Short summaries").performClick()
            assertEquals(View.GONE, controller.get().findViewById<View>(R.id.summary).visibility)
            controller.recreate()
            assertTrue(choice("Large").isSelected)
            assertTrue(choice("Bold").isSelected)
            val row = inflate(NewsWidget.row(context, story, true))
            assertEquals(preview().textSize, row.findViewById<TextView>(R.id.headline).textSize, 0.1f)
            choice("Regular").performClick()
            choice("Default").performClick()
            assertEquals(WidgetText(), WidgetSettings.text(context))
            assertEquals(sp(14), preview().textSize, 0.1f)
        } finally { controller.pause().stop().destroy() }
    }

    @Test fun stylesSurviveDeliveryToLauncherAndRecycledRows() {
        val row = inflate(NewsWidget.row(context, story, false))
        for (style in listOf(WidgetText.Style.BOLD, WidgetText.Style.ITALIC,
                WidgetText.Style.SERIF, WidgetText.Style.REGULAR)) {
            WidgetSettings.setText(context, WidgetText(WidgetText.Size.SMALL, style))
            val parcel = Parcel.obtain()
            try {
                NewsWidget.row(context, story, false).writeToParcel(parcel, 0)
                parcel.setDataPosition(0)
                RemoteViews.CREATOR.createFromParcel(parcel).reapply(context, row)
            } finally { parcel.recycle() }
            for (id in listOf(R.id.headline, R.id.summary, R.id.age)) {
                val view = row.findViewById<TextView>(id)
                assertEquals(sp(if (id == R.id.headline) 13 else 11), view.textSize, 0.1f)
                val text = android.text.SpannedString(view.text)
                val weights = text.getSpans(0, text.length, StyleSpan::class.java)
                val families = text.getSpans(0, text.length, TypefaceSpan::class.java)
                when (style) {
                    WidgetText.Style.BOLD -> assertEquals(Typeface.BOLD, weights.single().style)
                    WidgetText.Style.ITALIC -> assertEquals(Typeface.ITALIC, weights.single().style)
                    WidgetText.Style.SERIF -> assertEquals("serif", families.single().family)
                    WidgetText.Style.REGULAR -> assertTrue(weights.isEmpty() && families.isEmpty())
                }
            }
        }
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun extraLargeTextLeavesRoomForControlsOnNarrowWidgets() {
        WidgetSettings.setText(context, WidgetText(WidgetText.Size.EXTRA_LARGE, WidgetText.Style.BOLD))
        val widget = inflate(NewsWidget.views(context, emptyList(), true))
        val width = (220 * context.resources.displayMetrics.density).toInt()
        widget.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY))
        widget.layout(0, 0, width, width)
        assertEquals(sp(20), widget.findViewById<TextView>(R.id.source).textSize, 0.1f)
        val settings = widget.findViewById<View>(R.id.preferences)
        assertTrue(settings.width > 0 && settings.right <= width)
        assertTrue(widget.findViewById<View>(R.id.refresh).right <= settings.left)
    }

    @Test fun widgetInflatesAsRemoteViewsWithAnEmptyAndAPopulatedList() {
        val empty = inflate(NewsWidget.views(context, emptyList(), true))
        assertNotNull(empty.findViewById<TextView>(R.id.empty))
        val items = listOf(story, story.copy(url = story.url + "2"))
        val widget = inflate(NewsWidget.views(context, items, false))
        assertEquals(2, widget.findViewById<ListView>(R.id.stories).adapter.count)
        assertEquals("BBC News", widget.findViewById<TextView>(R.id.source).text.toString())
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun headlineWrapsBesidePhotoWithoutTruncation() {
        val title = "Less than half of voters back Burnham bid to abolish House of Lords"
        val row = inflate(NewsWidget.row(context, story.copy(title = title), false))
        row.findViewById<ImageView>(R.id.photo).visibility = View.VISIBLE
        val headline = row.findViewById<TextView>(R.id.headline)
        assertFalse(headline.typeface.isBold)
        for (widthDp in listOf(408, 280)) {
            val width = (widthDp * context.resources.displayMetrics.density).toInt()
            row.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            row.layout(0, 0, width, row.measuredHeight)
            val layout = headline.layout
            if (widthDp == 408) assertEquals(2, layout.lineCount)
            else assertTrue(layout.lineCount > 2)
            assertEquals(title.length, layout.getLineEnd(layout.lineCount - 1))
            assertTrue(layout.height <= headline.height)
        }
    }

    @Test fun rowsHandleMissingPhotosAndSummaryToggle() {
        val first = inflate(NewsWidget.row(context, story, false))
        assertEquals(story.title, first.findViewById<TextView>(R.id.headline).text.toString())
        assertEquals(View.GONE, first.findViewById<ImageView>(R.id.photo).visibility)
        assertEquals(story.summary, first.findViewById<TextView>(R.id.summary).text.toString())
        WidgetSettings.setSummaries(context, false)
        val second = inflate(NewsWidget.row(context, story, false))
        assertEquals(View.GONE, second.findViewById<TextView>(R.id.summary).visibility)
    }

    @Test fun relativeAgeAndManualTime() {
        assertEquals("Just now", NewsWidget.age(100, 100, false))
        assertEquals("1h ago", NewsWidget.age(100, 3600100, false))
        assertEquals("", NewsWidget.age(0, 100, false))
        assertTrue(NewsWidget.age(100, 3600100, true).contains("·"))
    }
}
