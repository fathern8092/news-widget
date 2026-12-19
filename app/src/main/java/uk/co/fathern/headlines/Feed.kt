package uk.co.fathern.headlines

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.StringReader
import java.net.URI
import java.net.URL
import java.security.MessageDigest
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection
import javax.xml.parsers.SAXParserFactory
import org.json.JSONArray
import org.json.JSONObject
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler

data class Story(
    val title: String,
    val url: String,
    val published: Long,
    val thumbnail: String?,
    val summary: String = ""
)

object Feed {
    private const val SOURCE = "https://feeds.bbci.co.uk/news/rss.xml"
    private const val LIMIT = 25
    private const val MEDIA = "http://search.yahoo.com/mrss/"
    private val newsHosts = setOf("www.bbc.co.uk", "bbc.co.uk", "www.bbc.com", "bbc.com")
    private val photoHosts = setOf("ichef.bbci.co.uk", "ichef.bbc.co.uk")
    private val htmlTag = Regex("""</?([a-zA-Z]+)\b[^<>]*>""")
    private val breaks = setOf("br", "p", "div", "li")
    private val spaces = Regex("""[\s\u00a0]+""")
    private fun summaryText(value: String): String = htmlTag.replace(value) {
        if (it.groupValues[1].lowercase() in breaks) " " else ""
    }.replace("&nbsp;", " ").replace("&quot;", "\"").replace("&#39;", "'")
        .replace("&apos;", "'").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")
        .replace(spaces, " ").trim()
    private val articlePath = Regex("/news/(?:(?:articles|live)/[a-zA-Z0-9-]+|(?:[a-zA-Z0-9-]+-)?[0-9]{6,})/?")
    private val promo = Regex(
        """^(?:download now$|(?:get|download|install) (?:the )?bbc news app\b|sign up (?:for|to)\b.*newsletter)""",
        RegexOption.IGNORE_CASE
    )

    private fun trusted(value: String, hosts: Set<String>): URI? {
        val uri = runCatching { URI(value.trim()) }.getOrNull() ?: return null
        return uri.takeIf {
            it.scheme.equals("https", ignoreCase = true) && it.host?.lowercase() in hosts &&
                it.rawUserInfo == null && it.port in listOf(-1, 443)
        }
    }

    private fun article(value: String): String? {
        val path = trusted(value, newsHosts)?.rawPath ?: return null
        if (!articlePath.matches(path)) return null
        // A story may appear twice with different tracking tags or edition domains.
        return "https://www.bbc.co.uk" + path.trimEnd('/')
    }

    internal fun parse(xml: String): List<Story> {
        // Android's SAX implementation does not support all the JDK's XML security flags.
        // Check the same decoded characters the parser receives, before it handles a DTD.
        require(!xml.contains("<!DOCTYPE", ignoreCase = true)) { "Unexpected RSS document type" }
        val stories = linkedMapOf<String, Story>()
        val handler = object : DefaultHandler() {
            var depth = 0
            var itemDepth = 0
            val text = StringBuilder()
            var title = ""
            var summary = ""
            var link = ""
            var published = 0L
            var photo: String? = null

            override fun startElement(uri: String, local: String, name: String, attrs: Attributes) {
                depth++
                if (uri.isEmpty() && local == "item" && itemDepth == 0) {
                    itemDepth = depth
                    title = ""
                    summary = ""
                    link = ""
                    published = 0L
                    photo = null
                } else if (itemDepth != 0 && depth == itemDepth + 1) {
                    text.setLength(0)
                    if (uri == MEDIA && local == "thumbnail" && photo == null) {
                        photo = trusted(attrs.getValue("url").orEmpty(), photoHosts)?.toASCIIString()
                    }
                } else if (itemDepth != 0 && local.lowercase() in breaks) {
                    text.append(' ')
                }
            }

            override fun characters(ch: CharArray, start: Int, length: Int) {
                if (itemDepth != 0 && depth > itemDepth) text.append(ch, start, length)
            }

            override fun endElement(uri: String, local: String, name: String) {
                if (itemDepth != 0 && depth == itemDepth + 1 && uri.isEmpty()) {
                    when (local) {
                        "title" -> title = text.toString().trim()
                        "description" -> summary = summaryText(text.toString())
                        "link" -> link = text.toString().trim()
                        "pubDate" -> published = runCatching {
                            ZonedDateTime.parse(text.toString().trim(), DateTimeFormatter.RFC_1123_DATE_TIME)
                                .toInstant().toEpochMilli()
                        }.getOrDefault(0L)
                    }
                } else if (depth == itemDepth) {
                    itemDepth = 0
                    val url = article(link)
                    if (url != null && stories.size < LIMIT && title.isNotBlank() && !promo.containsMatchIn(title)) {
                        stories.putIfAbsent(url, Story(title, url, published, photo, summary))
                    }
                }
                depth--
            }
        }
        SAXParserFactory.newInstance().apply { isNamespaceAware = true }
            .newSAXParser().parse(InputSource(StringReader(xml.removePrefix("\uFEFF"))), handler)
        return stories.values.toList()
    }

    private fun cache(context: Context) = context.getSharedPreferences("headlines_feed", Context.MODE_PRIVATE)

    fun refreshedAt(context: Context): Long = cache(context).getLong("refreshed", 0L)

    fun read(context: Context): List<Story> = runCatching {
        val rows = JSONArray(cache(context).getString("stories", "[]") ?: "[]")
        List(rows.length()) { i ->
            val row = rows.getJSONObject(i)
            Story(row.getString("title"), row.getString("url"), row.getLong("published"),
                row.optString("thumbnail").takeIf { it.isNotEmpty() }, row.optString("summary", ""))
        }
    }.getOrDefault(emptyList())

    // Called on a worker thread. Never replace usable headlines with an error page or an empty feed.
    @Synchronized
    fun refresh(context: Context, onHeadlines: () -> Unit = {}) {
        val stories = parse(fetch(SOURCE, 1_048_576, 10_000).toString(Charsets.UTF_8))
        if (stories.isEmpty()) throw IOException("No BBC News articles in RSS response")
        val rows = JSONArray()
        stories.forEach { story ->
            rows.put(JSONObject().put("title", story.title).put("url", story.url)
                .put("published", story.published).put("thumbnail", story.thumbnail)
                .put("summary", story.summary))
        }
        val saved = cache(context).edit().putString("stories", rows.toString())
            .putLong("refreshed", System.currentTimeMillis()).commit()
        if (!saved) throw IOException("Could not save headlines")
        onHeadlines()
        if (WidgetSettings.photos(context)) cachePhotos(context, stories)
    }

    private fun fetch(address: String, limit: Int, timeout: Int): ByteArray {
        val http = URL(address).openConnection() as HttpsURLConnection
        try {
            http.instanceFollowRedirects = false
            http.connectTimeout = timeout
            http.readTimeout = timeout
            if (http.responseCode != 200) throw IOException("BBC returned HTTP ${http.responseCode}")
            if (http.contentLengthLong > limit) throw IOException("BBC response too large")
            return http.inputStream.use { stream ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val n = stream.read(buffer)
                    if (n < 0) break
                    if (output.size() + n > limit) throw IOException("BBC response too large")
                    output.write(buffer, 0, n)
                }
                output.toByteArray()
            }
        } finally {
            http.disconnect()
        }
    }

    private fun photoFile(context: Context, url: String): File {
        val hash = MessageDigest.getInstance("SHA-256").digest(url.toByteArray())
        return File(File(context.cacheDir, "news_photos"), Base64.getUrlEncoder().withoutPadding().encodeToString(hash))
    }

    fun image(context: Context, story: Story): Bitmap? {
        val file = photoFile(context, story.thumbnail ?: return null)
        if (!file.isFile) return null
        return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.RGB_565
        })
    }

    private fun cachePhotos(context: Context, stories: List<Story>) {
        val dir = File(context.cacheDir, "news_photos")
        if (!dir.isDirectory && !dir.mkdirs()) return
        val files = stories.mapNotNull { it.thumbnail }.associateWith { photoFile(context, it) }
        val current = files.values.toSet()
        dir.listFiles()?.filterNot { it in current }?.forEach { it.delete() }
        val jobs = files.filterValues { !it.isFile }.map { (url, file) ->
            Callable { savePhoto(url, file) }
        }
        if (jobs.isEmpty()) return
        val pool = Executors.newFixedThreadPool(3)
        try {
            // Individual failures stay in the futures. A missing thumbnail must not fail the feed.
            pool.invokeAll(jobs, 18, TimeUnit.SECONDS)
        } finally {
            pool.shutdownNow()
        }
    }

    private fun savePhoto(url: String, file: File) {
        val bytes = fetch(url, 524_288, 4_000)
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        if (opts.outWidth !in 1..4096 || opts.outHeight !in 1..4096) return
        // Bound the size of all bitmaps sent through the widget's RemoteViews transaction.
        opts.inJustDecodeBounds = false
        opts.inSampleSize = 1
        while (opts.outWidth / opts.inSampleSize > 320 || opts.outHeight / opts.inSampleSize > 192) {
            opts.inSampleSize *= 2
        }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return
        val scale = minOf(1f, 160f / decoded.width, 96f / decoded.height)
        val bitmap = Bitmap.createScaledBitmap(decoded, (decoded.width * scale).toInt().coerceAtLeast(1),
            (decoded.height * scale).toInt().coerceAtLeast(1), true)
        if (decoded !== bitmap) decoded.recycle()
        val temp = File.createTempFile("photo", ".part", file.parentFile)
        try {
            val ok = temp.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            if (ok && !Thread.currentThread().isInterrupted) temp.renameTo(file)
        } finally {
            temp.delete()
            bitmap.recycle()
        }
    }
}
