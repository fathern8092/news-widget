package uk.co.fathern.headlines

import android.content.Context
import android.text.format.DateFormat
import android.util.Log
import androidx.work.*
import java.util.Date
import java.util.concurrent.TimeUnit

object WidgetSettings {
    private const val PERIODIC = "top-stories-periodic"
    private const val IMMEDIATE = "top-stories-now"

    private fun prefs(c: Context) = c.getSharedPreferences("widget", Context.MODE_PRIVATE)
    fun interval(context: Context) = prefs(context).getInt("minutes", 30)
    fun photos(context: Context) = prefs(context).getBoolean("photos", true)
    fun summaries(context: Context) = prefs(context).getBoolean("summaries", true)

    internal fun text(context: Context): WidgetText {
        val prefs = prefs(context)
        val size = prefs.getString("textSize", null)
        val style = prefs.getString("textStyle", null)
        return WidgetText(
            WidgetText.Size.entries.firstOrNull { it.name == size } ?: WidgetText.Size.DEFAULT,
            WidgetText.Style.entries.firstOrNull { it.name == style } ?: WidgetText.Style.REGULAR
        )
    }

    internal fun setText(context: Context, text: WidgetText) {
        prefs(context).edit().putString("textSize", text.size.name)
            .putString("textStyle", text.style.name).apply()
        NewsWidget.render(context)
    }

    fun setInterval(context: Context, minutes: Int) {
        require(minutes in listOf(0, 15, 30, 60))
        prefs(context).edit().putInt("minutes", minutes).apply()
        schedule(context)
        NewsWidget.render(context)
    }

    fun setPhotos(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("photos", enabled).apply()
        NewsWidget.render(context)
        if (enabled && Feed.read(context).any { it.thumbnail != null }) refresh(context)
    }

    fun setSummaries(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("summaries", enabled).apply()
        NewsWidget.render(context)
    }

    fun schedule(c: Context) {
        val work = WorkManager.getInstance(c)
        val minutes = interval(c).toLong()
        if (minutes == 0L || NewsWidget.ids(c).isEmpty()) {
            work.cancelUniqueWork(PERIODIC)
            return
        }
        val request = PeriodicWorkRequestBuilder<RefreshWorker>(minutes, TimeUnit.MINUTES)
            .setInitialDelay(minutes, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        work.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    fun refresh(context: Context) {
        WorkManager.getInstance(context).enqueueUniqueWork(IMMEDIATE, ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<RefreshWorker>().build())
    }

    internal fun mark(context: Context, busy: Boolean, failed: Boolean = false) {
        prefs(context).edit().putLong("began", if (busy) System.currentTimeMillis() else 0L)
            .putBoolean("failed", failed).apply()
    }

    fun failed(c: Context) = prefs(c).getBoolean("failed", false)

    fun status(context: Context): String {
        val began = prefs(context).getLong("began", 0L)
        val time = Feed.refreshedAt(context)
        return when {
            began > 0 && System.currentTimeMillis() - began in 0..120_000L -> "Refreshing…"
            failed(context) -> "Refresh failed"
            time == 0L -> "Not refreshed yet"
            else -> "Updated " + DateFormat.getTimeFormat(context).format(Date(time))
        }
    }
}

class RefreshWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result = synchronized(lock) {
        val c = applicationContext
        WidgetSettings.mark(c, busy = true)
        NewsWidget.render(c)
        try {
            Feed.refresh(c) { NewsWidget.render(c) }
            WidgetSettings.mark(c, busy = false)
            Result.success()
        } catch (e: Exception) {
            Log.w("Headlines", "Keeping cached headlines", e)
            WidgetSettings.mark(c, busy = false, failed = true)
            Result.failure()
        } finally {
            NewsWidget.render(c)
        }
    }
    private companion object { val lock = Any() }
}
