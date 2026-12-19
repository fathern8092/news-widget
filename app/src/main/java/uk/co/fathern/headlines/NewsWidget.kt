package uk.co.fathern.headlines

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal object ReadStories {
    private fun prefs(c: Context) = c.getSharedPreferences("opened", Context.MODE_PRIVATE)
    fun contains(c: Context, url: String) = prefs(c).contains(url)
    fun mark(c: Context, url: String) {
        val store = prefs(c)
        val old = store.all.entries.sortedByDescending { it.value as? Long ?: 0 }.drop(99)
        store.edit().apply {
            old.forEach { remove(it.key) }
            putLong(url, System.currentTimeMillis())
        }.apply()
        NewsWidget.render(c)
    }
}

class NewsWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        render(context)
        WidgetSettings.schedule(context)
        if (Feed.read(context).isEmpty()) WidgetSettings.refresh(context)
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager,
                                            appWidgetId: Int, options: Bundle) = render(context)

    override fun onDisabled(context: Context) = WidgetSettings.schedule(context)

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_REFRESH -> WidgetSettings.refresh(context)
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                render(context)
                WidgetSettings.schedule(context)
            }
            else -> super.onReceive(context, intent)
        }
    }

    companion object {
        private const val ACTION_REFRESH = "uk.co.fathern.headlines.REFRESH"
        private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        fun ids(c: Context) = AppWidgetManager.getInstance(c)
            .getAppWidgetIds(ComponentName(c, NewsWidget::class.java))

        @Suppress("DEPRECATION")
        @Synchronized
        fun render(c: Context) {
            val manager = AppWidgetManager.getInstance(c)
            val widgets = ids(c)
            if (widgets.isEmpty()) return
            val items = Feed.read(c)
            for (id in widgets) {
                val options = manager.getAppWidgetOptions(id)
                val width = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 320)
                val layout = views(c, items, width in 1..276)
                manager.updateAppWidget(id, layout)
            }
            if (Build.VERSION.SDK_INT < 31) manager.notifyAppWidgetViewDataChanged(widgets, R.id.stories)
        }

        @Suppress("DEPRECATION")
        internal fun views(c: Context, items: List<Story>, compact: Boolean): RemoteViews {
            val remote = RemoteViews(c.packageName, R.layout.widget)
            val prefs = Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
            val tap = Intent(c, OpenStory::class.java)
            val refresh = Intent(c, NewsWidget::class.java).setAction(ACTION_REFRESH)
            val home = Intent(tap).putExtra(OpenStory.EXTRA_URL, OpenStory.HOME)
            remote.setOnClickPendingIntent(R.id.source, PendingIntent.getActivity(c, 1, home, FLAGS))
            remote.setOnClickPendingIntent(R.id.refresh, PendingIntent.getBroadcast(c, 2, refresh, FLAGS))
            remote.setOnClickPendingIntent(R.id.preferences, PendingIntent.getActivity(c, 3, prefs, FLAGS))
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            remote.setPendingIntentTemplate(R.id.stories, PendingIntent.getActivity(c, 4, tap, flags))
            val text = WidgetSettings.text(c)
            val empty = c.getString(if (WidgetSettings.failed(c)) R.string.retry else R.string.loading)
            text.widget(remote, c.getString(R.string.source), WidgetSettings.status(c), empty)
            remote.setViewVisibility(R.id.status, if (compact) View.INVISIBLE else View.VISIBLE)
            remote.setEmptyView(R.id.stories, R.id.empty)
            if (Build.VERSION.SDK_INT >= 31) {
                val rows = RemoteViews.RemoteCollectionItems.Builder().setHasStableIds(true).setViewTypeCount(1)
                items.forEach { story -> rows.addItem(story.id(), row(c, story, compact, text)) }
                remote.setRemoteAdapter(R.id.stories, rows.build())
            } else {
                // Intent comparison ignores extras. Use a separate adapter for narrow widgets.
                val service = Intent(c, StoryService::class.java).setAction(if (compact) "compact" else "wide")
                remote.setRemoteAdapter(R.id.stories, service)
            }
            return remote
        }

        internal fun row(c: Context, story: Story, compact: Boolean,
                         text: WidgetText = WidgetSettings.text(c)): RemoteViews {
            val remote = RemoteViews(c.packageName, R.layout.story)
            val age = age(story.published, System.currentTimeMillis(), WidgetSettings.interval(c) == 0)
            text.story(remote, story.title, story.summary, age)
            val colour = if (ReadStories.contains(c, story.url)) R.color.muted else R.color.ink
            if (Build.VERSION.SDK_INT >= 31) {
                // Resolve the colour in the launcher when it applies the current wallpaper palette.
                remote.setColor(R.id.headline, "setTextColor", colour)
            } else {
                remote.setTextColor(R.id.headline, c.getColor(colour))
            }
            remote.setViewVisibility(R.id.summary, if (WidgetSettings.summaries(c) &&
                story.summary.isNotBlank() && story.summary != story.title) View.VISIBLE else View.GONE)
            remote.setViewVisibility(R.id.age, if (age.isEmpty()) View.GONE else View.VISIBLE)
            val image = if (!compact && WidgetSettings.photos(c)) Feed.image(c, story) else null
            remote.setViewVisibility(R.id.photo, if (image == null) View.GONE else View.VISIBLE)
            if (image != null) remote.setImageViewBitmap(R.id.photo, image)
            remote.setOnClickFillInIntent(R.id.story, Intent().putExtra(OpenStory.EXTRA_URL, story.url))
            return remote
        }

        internal fun age(time: Long, now: Long, absolute: Boolean): String {
            if (time <= 0) return ""
            val minutes = (now - time).coerceAtLeast(0) / 60_000
            return when {
                absolute || minutes >= 1440 -> Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault())
                    .format(DateTimeFormatter.ofPattern("d MMM · HH:mm"))
                minutes < 1 -> "Just now"
                minutes < 60 -> "${minutes}m ago"
                else -> "${minutes / 60}h ago"
            }
        }
    }
}

private fun Story.id(): Long = url.fold(7L) { hash, ch -> hash * 31 + ch.code }

class StoryService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent) = object : RemoteViewsFactory {
        private val compact = intent.action == "compact"
        private var items = emptyList<Story>()
        override fun onCreate() = onDataSetChanged()
        override fun onDataSetChanged() { items = Feed.read(applicationContext) }
        override fun getCount() = items.size
        override fun getItemId(position: Int) = items.getOrNull(position)?.id() ?: -1L
        override fun hasStableIds() = true
        override fun getViewTypeCount() = 1
        override fun getLoadingView(): RemoteViews? = null
        override fun getViewAt(position: Int) = items.getOrNull(position)?.let {
            NewsWidget.row(applicationContext, it, compact)
        }
        override fun onDestroy() { items = emptyList() }
    }
}
