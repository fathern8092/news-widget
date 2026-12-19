package uk.co.fathern.headlines

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RemoteViews
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import java.io.File
import java.io.IOException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlin.concurrent.thread
import kotlin.math.roundToInt

class MainActivity : Activity() {
    private lateinit var feedStatus: TextView
    private lateinit var refreshButton: Button
    private lateinit var updateStatus: TextView
    private lateinit var updateButton: Button
    private lateinit var updates: UpdateState
    private val narrow get() = resources.configuration.run { screenWidthDp < 360 * fontScale }
    private fun dp(n: Int) = (n * resources.displayMetrics.density).roundToInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        updates = lastNonConfigurationInstance as? UpdateState ?: UpdateState(applicationContext, savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightNavigationBars =
            resources.getBoolean(R.bool.light_system)
        val scroll = ScrollView(this).apply {
            id = android.R.id.list
            setBackgroundColor(getColor(R.color.canvas))
        }
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        val preview = FrameLayout(this)
        fun showPreview(text: WidgetText) {
            val sample = RemoteViews(packageName, R.layout.story)
            text.story(sample, "Northern lights brighten the night sky",
                "Stargazers share photos from across the UK.", "5m ago")
            sample.setViewVisibility(R.id.photo, View.GONE)
            sample.setViewVisibility(R.id.summary, if (WidgetSettings.summaries(this)) View.VISIBLE else View.GONE)
            if (preview.childCount == 0) preview.addView(sample.apply(this, preview))
            else sample.reapply(this, preview.getChildAt(0))
        }
        val content = column().apply {
            setPadding(dp(20), dp(30), dp(20), dp(32))
            header()
            group("Appearance") {
                toggle("Photos", WidgetSettings.photos(context)) { WidgetSettings.setPhotos(context, it) }
                addView(View(context).apply { setBackgroundColor(getColor(R.color.rule)) }, MATCH_PARENT, dp(1))
                toggle("Short summaries", WidgetSettings.summaries(context)) {
                    WidgetSettings.setSummaries(context, it)
                    showPreview(WidgetSettings.text(context))
                }
            }
            group("Widget text") {
                var text = WidgetSettings.text(context)
                fun change(value: WidgetText) {
                    text = value
                    WidgetSettings.setText(context, text)
                    showPreview(text)
                }
                addView(label("Size", 16).apply { setPadding(0, dp(6), 0, 0) })
                choices(WidgetText.Size.entries.map { it to it.label }, text.size) {
                    change(text.copy(size = it))
                }
                addView(label("Style", 16).apply { setPadding(0, dp(16), 0, 0) })
                choices(WidgetText.Style.entries.map { it to it.label }, text.style) {
                    change(text.copy(style = it))
                }
                addView(label("Preview", 14, R.color.muted).apply { setPadding(0, dp(16), 0, dp(6)) })
                preview.background = shape(R.color.canvas, 12)
                addView(preview, MATCH_PARENT, WRAP_CONTENT)
                showPreview(text)
            }
            group("Refresh interval") {
                choices(listOf(15 to "15 min", 30 to "30 min", 60 to "1 hour", 0 to "Manual"),
                    WidgetSettings.interval(context)) { WidgetSettings.setInterval(context, it) }
                feedStatus = label("", 14, R.color.muted)
                refreshButton = button("Refresh now") { WidgetSettings.refresh(context) }.apply {
                    val icon = getDrawable(R.drawable.ic_refresh)?.mutate()
                    icon?.setTint(getColor(R.color.accent))
                    setCompoundDrawablesWithIntrinsicBounds(icon, null, null, null)
                    compoundDrawablePadding = dp(7)
                }
                addView(row().apply {
                    setPadding(0, dp(6), 0, 0)
                    addView(feedStatus, weight())
                    addView(refreshButton)
                })
            }
            group("App updates") {
                val installed = packageManager.getPackageInfo(packageName, 0).versionName
                addView(row().apply {
                    setPadding(0, dp(11), 0, dp(13))
                    addView(label("Installed version", 16), weight())
                    addView(label(installed.orEmpty(), 16, R.color.muted))
                })
                updateStatus = label("", 14).apply {
                    setPadding(0, 0, 0, dp(14))
                    accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
                }
                addView(updateStatus)
                updateButton = button("Check for updates") {
                    if (updates.file == null) updates.fetch() else requestInstall()
                }
                addView(updateButton, MATCH_PARENT, WRAP_CONTENT)
            }
        }
        val width = if (resources.configuration.screenWidthDp >= 600) dp(560) else MATCH_PARENT
        scroll.addView(content, FrameLayout.LayoutParams(width, WRAP_CONTENT, Gravity.CENTER_HORIZONTAL))
        setContentView(scroll)
    }

    private fun LinearLayout.header() {
        val appName = getString(R.string.app_name)
        val stackPin = resources.configuration.run { screenWidthDp < 400 * fontScale }
        val hint = label("Touch and hold a blank area on your home screen, choose Widgets, then drag $appName into place.", 15, R.color.muted)
        hint.visibility = View.GONE
        hint.setPadding(0, dp(14), 0, 0)
        val pin = button("Add widget") {
            val requested = runCatching {
                val manager = AppWidgetManager.getInstance(this@MainActivity)
                manager.isRequestPinAppWidgetSupported &&
                    manager.requestPinAppWidget(ComponentName(this@MainActivity, NewsWidget::class.java), null, null)
            }.getOrDefault(false)
            hint.visibility = if (requested) View.GONE else View.VISIBLE
        }.apply {
            setTextColor(getColor(R.color.on_action))
            background = ripple(R.color.action)
        }
        addView(row().apply {
            addView(View(context).apply { setBackgroundResource(R.drawable.flag) }, dp(5), dp(50))
            addView(column().apply {
                setPadding(dp(13), 0, dp(6), 0)
                addView(label(appName, 32).apply {
                    typeface = resources.getFont(R.font.google_sans_semibold)
                    letterSpacing = -0.03f
                })
                addView(label("BBC News · Top Stories", 14, R.color.muted))
            }, weight())
            if (!stackPin) addView(pin)
        })
        if (stackPin) addView(pin, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(18) })
        addView(hint)
    }

    private fun LinearLayout.group(title: String, block: LinearLayout.() -> Unit) {
        addView(label(title, 15, R.color.muted).apply {
            typeface = resources.getFont(R.font.google_sans_medium)
            setPadding(dp(3), dp(26), 0, dp(9))
        })
        addView(column().apply {
            background = shape(R.color.paper, 18)
            setPadding(dp(16), dp(10), dp(16), dp(10))
            block()
        })
    }

    private fun LinearLayout.toggle(title: String, enabled: Boolean, save: (Boolean) -> Unit) {
        fun tint(off: Int) = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(getColor(R.color.accent), getColor(off))
        )
        addView(Switch(context).apply {
            text = title
            typeface = resources.getFont(R.font.google_sans_regular)
            setTextColor(getColor(R.color.ink))
            textSize = 16f
            minHeight = dp(54)
            switchPadding = dp(12)
            thumbTintList = tint(R.color.muted)
            trackTintList = tint(R.color.rule).withAlpha(110)
            isChecked = enabled
            setOnCheckedChangeListener { _, checked -> save(checked) }
        }, MATCH_PARENT, WRAP_CONTENT)
    }

    private fun <T> LinearLayout.choices(options: List<Pair<T, String>>, selected: T, save: (T) -> Unit) {
        val buttons = mutableMapOf<T, Button>()
        fun select(value: T) = buttons.forEach { (key, choice) ->
            choice.isSelected = key == value
            choice.background = ripple(if (choice.isSelected) R.color.paper else R.color.canvas)
            choice.setTextColor(getColor(if (choice.isSelected) R.color.accent else R.color.muted))
        }
        addView(column().apply {
            background = shape(R.color.canvas, 12)
            setPadding(dp(4), dp(4), dp(4), dp(4))
            options.chunked(if (narrow) 2 else 4).forEach { line ->
                addView(row().apply {
                    line.forEach { (value, title) ->
                        val choice = button(title) {
                            if (buttons[value]?.isSelected != true) {
                                save(value)
                                select(value)
                            }
                        }.apply { setPadding(dp(2), 0, dp(2), 0) }
                        buttons[value] = choice
                        addView(choice, weight())
                    }
                })
            }
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(6) })
        select(selected)
    }

    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun row() = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
    private fun weight() = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
    private fun label(value: String, size: Int, colour: Int = R.color.ink) = TextView(this).apply {
        text = value
        typeface = resources.getFont(R.font.google_sans_regular)
        textSize = size.toFloat()
        setTextColor(getColor(colour))
    }
    private fun shape(colour: Int, radius: Int) = GradientDrawable().apply {
        setColor(getColor(colour))
        cornerRadius = dp(radius).toFloat()
    }
    private fun ripple(colour: Int) = RippleDrawable(ColorStateList.valueOf(0x22000000), shape(colour, 10), null)
    private fun button(title: String, action: () -> Unit) = Button(this).apply {
        text = title
        typeface = resources.getFont(R.font.google_sans_medium)
        setAllCaps(false)
        textSize = 14f
        letterSpacing = 0f
        setTextColor(getColor(R.color.accent))
        background = ripple(R.color.soft)
        stateListAnimator = null
        setPadding(dp(14), dp(8), dp(14), dp(8))
        minHeight = dp(48)
        setOnClickListener { action() }
    }

    private val poll = object : Runnable {
        override fun run() {
            val status = WidgetSettings.status(this@MainActivity)
            if (feedStatus.text != status) feedStatus.text = status
            refreshButton.isEnabled = !status.startsWith("Refreshing")
            refreshButton.alpha = if (refreshButton.isEnabled) 1f else 0.5f
            feedStatus.postDelayed(this, 1_000)
        }
    }

    override fun onStart() {
        super.onStart()
        poll.run()
        updates.render = {
            updateStatus.text = updates.message
            updateStatus.visibility = if (updates.message.isBlank()) View.GONE else View.VISIBLE
            updateStatus.setTextColor(getColor(if (updates.error) R.color.accent else R.color.muted))
            updateButton.isEnabled = !updates.busy
            updateButton.alpha = if (updates.busy) 0.65f else 1f
            updateButton.text = when {
                updates.file != null -> "Install update"
                updates.release != null -> if (updates.busy) "Downloading…" else "Download update"
                updates.busy -> "Checking…"
                else -> "Check for updates"
            }
        }
        updates.render?.invoke()
    }

    override fun onStop() {
        feedStatus.removeCallbacks(poll)
        updates.render = null
        super.onStop()
    }

    private fun requestInstall() {
        val file = updates.file ?: return
        if (!packageManager.canRequestPackageInstalls()) {
            updates.awaitingPermission = true
            updates.show("Allow installs from ${getString(R.string.app_name)}, then return here.")
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            } catch (_: RuntimeException) {
                updates.awaitingPermission = false
                updates.show("Enable ‘Install unknown apps’ for ${getString(R.string.app_name)} in Android settings.", true)
            }
            return
        }
        try {
            Updates.install(this, file)
            updates.show("Confirm the update in the Android installer.")
        } catch (e: Exception) {
            updates.file = null
            updates.show(if (e is IOException) e.message.orEmpty() else "Couldn’t open the Android installer.", true)
        }
    }

    override fun onResume() {
        super.onResume()
        if (updates.awaitingPermission) {
            updates.awaitingPermission = false
            if (packageManager.canRequestPackageInstalls()) requestInstall()
            else updates.show("Installation wasn’t allowed. Tap Install update to try again.", true)
        }
    }

    override fun onRetainNonConfigurationInstance(): Any = updates
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("apk", updates.file?.name)
        outState.putBoolean("permission", updates.awaitingPermission)
    }

    // Retain the worker across rotation. Only the visible activity owns the render callback.
    private class UpdateState(private val app: Context, saved: Bundle?) {
        var file = saved?.getString("apk")?.let { File(app.cacheDir, "updates/$it") }?.takeIf { it.isFile }
        var awaitingPermission = file != null && saved?.getBoolean("permission") == true
        var release: Updates.Release? = null
        var render: (() -> Unit)? = null
        var busy = false
        var error = false
        var message = if (file != null) "Update ready to install." else ""
        private val main = Handler(Looper.getMainLooper())

        fun show(text: String, failed: Boolean = false) {
            message = text
            error = failed
            render?.invoke()
        }

        fun fetch() {
            if (busy) return
            busy = true
            val target = release
            show(if (target == null) "Checking GitHub for a new version…" else "Downloading ${target.name}…")
            thread(name = "App update") {
                try {
                    val latest = target ?: Updates.check(app)
                    val apk = target?.let {
                        Updates.download(app, it) { percent -> main.post { show("Version ${it.name} · $percent%") } }
                    }
                    main.post {
                        busy = false
                        release = latest
                        file = apk
                        show(when {
                            latest == null -> "${app.getString(R.string.app_name)} is up to date."
                            apk == null -> "Version ${latest.name} is available."
                            else -> "Version ${latest.name} is ready to install."
                        })
                    }
                } catch (e: Exception) {
                    main.post {
                        busy = false
                        release = null
                        show(when (e) {
                            is UnknownHostException, is SocketException, is SocketTimeoutException -> "Couldn’t reach GitHub. Check your connection."
                            is IOException -> e.message ?: "Couldn’t retrieve the update."
                            else -> "Update failed. Please try again."
                        }, true)
                    }
                }
            }
        }
    }
}
