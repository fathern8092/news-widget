package uk.co.fathern.headlines

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import androidx.core.content.FileProvider
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.URI
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

object Updates {
    private const val REPO = "fathern8092/news-widget"
    private const val LATEST = "https://api.github.com/repos/$REPO/releases/latest"
    private const val APK = "Headlines.apk"
    private const val MAX_APK = 100L * 1024 * 1024
    private val tag = Regex("""v1\.0\.([1-9][0-9]*)""")
    private val cachedApk = Regex("""Headlines-([1-9][0-9]*)\.apk""")
    private val digestFormat = Regex("sha256:[0-9a-f]{64}")
    private val assetHosts = setOf(
        "release-assets.githubusercontent.com", "objects.githubusercontent.com",
        "github-releases.githubusercontent.com"
    )

    data class Release(val code: Int, val size: Long, val digest: String?) {
        val name get() = "1.0.$code"
        internal val url get() = "https://github.com/$REPO/releases/download/v$name/$APK"
    }

    /** Blocking. A failed check throws, so the UI only reports 'current' after a successful check. */
    fun check(context: Context): Release? {
        val installed = context.packageManager.getPackageInfo(context.packageName, 0).code()
        return fetch(LATEST) { stream ->
            val body = ByteArrayOutputStream()
            transfer(stream, body, 1024 * 1024L)
            parse(body.toString("UTF-8"), installed)
        }
    }

    internal fun parse(json: String, installed: Long): Release? {
        try {
            val data = JSONObject(json)
            if (data.getBoolean("draft") || data.getBoolean("prerelease")) {
                throw IOException("No stable release was found.")
            }
            val code = tag.matchEntire(data.getString("tag_name"))?.groupValues?.get(1)?.toIntOrNull()
                ?: throw IOException("Unrecognised release version.")
            if (code <= installed) return null
            val assets = data.getJSONArray("assets")
            val asset = (0 until assets.length()).map { assets.getJSONObject(it) }
                .singleOrNull { it.getString("name") == APK }
                ?: throw IOException("The release is missing a unique $APK download.")
            val digest = if (asset.isNull("digest")) null else asset.getString("digest")
            val release = Release(code, asset.getLong("size"), digest)
            if (asset.getString("state") != "uploaded" || asset.getString("browser_download_url") != release.url ||
                release.size !in 1..MAX_APK || (digest != null && !digestFormat.matches(digest))
            ) throw IOException("Invalid update download details.")
            return release
        } catch (e: JSONException) {
            throw IOException("GitHub returned incomplete release details.", e)
        }
    }

    /** Blocking. Only fully verified APKs are promoted into the FileProvider directory. */
    fun download(context: Context, release: Release, progress: (Int) -> Unit): File {
        val dir = File(context.cacheDir, "updates")
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Cannot create update folder.")
        val temp = File.createTempFile("download-", ".apk", context.cacheDir)
        try {
            progress(0)
            fetch(release.url) { input ->
                temp.outputStream().buffered().use { copyApk(input, it, release, progress) }
            }
            verifyApk(context, temp, release.code)
            val result = File(dir, "Headlines-${release.code}.apk")
            if (!temp.renameTo(result)) throw IOException("Cannot save the verified update.")
            dir.listFiles()?.filter { it != result && cachedApk.matches(it.name) }
                ?.forEach { it.delete() }
            progress(100)
            return result
        } finally {
            temp.delete()
        }
    }

    fun install(context: Context, file: File) {
        val code = cachedApk.matchEntire(file.name)?.groupValues?.get(1)?.toIntOrNull()
        val expected = File(context.cacheDir.canonicalFile, "updates/${file.name}")
        if (code == null || !file.isFile || file.canonicalFile != expected) {
            throw IOException("Please download the update again.")
        }
        verifyApk(context, file, code)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        context.startActivity(Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        })
    }

    @Suppress("DEPRECATION")
    private fun PackageInfo.code() = if (Build.VERSION.SDK_INT >= 28) longVersionCode else versionCode.toLong()

    @Suppress("DEPRECATION")
    private fun PackageInfo.signers(): Set<Signature> {
        if (Build.VERSION.SDK_INT < 28) return signatures?.toSet().orEmpty()
        val info = signingInfo ?: return emptySet()
        return info.apkContentsSigners?.toSet().orEmpty()
    }

    @Suppress("DEPRECATION")
    private fun verifyApk(context: Context, file: File, code: Int) {
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES
                    else PackageManager.GET_SIGNATURES
        val pm = context.packageManager
        val current = pm.getPackageInfo(context.packageName, flags)
        val update = pm.getPackageArchiveInfo(file.absolutePath, flags)
            ?: throw IOException("Android could not read the downloaded APK.")
        if (update.packageName != context.packageName || update.code() != code.toLong() || code <= current.code()) {
            throw IOException("The APK does not match the expected app or update version.")
        }
        val trusted = current.signers()
        if (trusted.isEmpty() || trusted != update.signers()) {
            throw IOException("The APK signing certificate does not match the installed app.")
        }
    }

    internal fun copyApk(input: InputStream, output: OutputStream, release: Release, progress: (Int) -> Unit) {
        if (release.size !in 1..MAX_APK) throw IOException("Invalid download size.")
        val hash = MessageDigest.getInstance("SHA-256")
        var last = 0
        val bytes = transfer(input, output, release.size) { buffer, count, total ->
            hash.update(buffer, 0, count)
            val percent = (total * 100 / release.size).toInt().coerceAtMost(99)
            if (percent > last) {
                progress(percent)
                last = percent
            }
        }
        if (bytes != release.size) throw IOException("The update download was incomplete.")
        if (release.digest != null && release.digest != hash.digest().joinToString("", "sha256:") { "%02x".format(it) }) {
            throw IOException("The download failed the GitHub checksum check.")
        }
    }

    private fun transfer(
        input: InputStream, output: OutputStream, limit: Long,
        onChunk: (ByteArray, Int, Long) -> Unit = { _, _, _ -> }
    ): Long {
        val buffer = ByteArray(32 * 1024)
        var total = 0L
        while (true) {
            if (Thread.currentThread().isInterrupted) throw IOException("Download cancelled.")
            val n = input.read(buffer)
            if (n < 0) return total
            total += n
            if (total > limit) throw IOException("Update data exceeded the expected size.")
            output.write(buffer, 0, n)
            onChunk(buffer, n, total)
        }
    }

    internal fun assetRedirect(uri: URI): Boolean =
        uri.scheme == "https" && uri.host in assetHosts && uri.port in setOf(-1, 443) &&
            uri.userInfo == null && uri.fragment == null

    private fun <T> fetch(url: String, read: (InputStream) -> T): T {
        val metadata = url == LATEST
        var next = URI(url)
        repeat(4) {
            val connection = next.toURL().openConnection() as HttpsURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.useCaches = false
                connection.connectTimeout = 15_000
                connection.readTimeout = 30_000
                connection.setRequestProperty("User-Agent", "Headlines-Android")
                connection.setRequestProperty("Accept", if (metadata) "application/vnd.github+json" else "application/octet-stream")
                when (val status = connection.responseCode) {
                    200 -> return connection.inputStream.use(read)
                    301, 302, 303, 307, 308 -> {
                        val location = connection.getHeaderField("Location") ?: throw IOException("Missing download URL.")
                        next = next.resolve(location)
                        if (metadata || !assetRedirect(next)) throw IOException("Unexpected update redirect.")
                    }
                    403, 429 -> throw IOException("GitHub refused the request. Please try again later.")
                    else -> throw IOException("GitHub update request failed (HTTP $status).")
                }
            } finally {
                connection.disconnect()
            }
        }
        throw IOException("Too many update redirects.")
    }
}
