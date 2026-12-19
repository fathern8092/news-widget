package uk.co.fathern.headlines

import android.appwidget.AppWidgetHostView
import android.content.Context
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

    @Test fun settingsLaunchWithDefaultOptions() {
        // Robolectric skips automatic startup providers for this application.
        if (!androidx.work.WorkManager.isInitialized()) {
            androidx.work.WorkManager.initialize(context, androidx.work.Configuration.Builder().build())
        }
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            val root = controller.get().findViewById<FrameLayout>(android.R.id.content)
            val hits = arrayListOf<View>()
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
