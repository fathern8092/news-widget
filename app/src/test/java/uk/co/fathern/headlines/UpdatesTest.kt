package uk.co.fathern.headlines

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URI

class UpdatesTest {
    private val digest = "sha256:ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
    private val json = """
        {
            "tag_name":"v1.0.10","draft":false,"prerelease":false,
            "assets":[{"name":"notes.txt"},{
                "name":"Headlines.apk","state":"uploaded","size":3,"digest":"$digest",
                "browser_download_url":"https://github.com/fathern8092/news-widget/releases/download/v1.0.10/Headlines.apk"
            }]
        }
    """.trimIndent()

    @Test fun comparesNumericCodesAndOnlyOffersNewerVersions() {
        val release = Updates.parse(json, 9)!!
        assertEquals(10, release.code)
        assertEquals("1.0.10", release.name)
        assertEquals(digest, release.digest)
        assertNull(Updates.parse(json, 10))
        assertNull(Updates.parse(json, 11))
    }

    @Test fun rejectsUnexpectedReleaseMetadata() {
        listOf(
            json.replace("v1.0.10", "v1.0.10-beta"),
            json.replace("v1.0.10", "v1.0.99999999999"),
            json.replaceFirst("false", "true"),
            json.replace("\"prerelease\":false", "\"prerelease\":true"),
            json.replace("Headlines.apk", "Other.apk"),
            json.replace("uploaded", "starter"),
            json.replace("github.com/", "github.com.example.org/"),
            json.replace("/download/v1.0.10", "/download/v1.0.9"),
            json.replace("fathern8092", "someone"),
            json.replace("\"size\":3", "\"size\":0"),
            json.replace("\"size\":3", "\"size\":999999999"),
            json.replace(digest, "sha256:ab"),
            json.replace(digest, "md5:abc"),
            "{}"
        ).forEach { invalid ->
            assertThrows(IOException::class.java) { Updates.parse(invalid, 9) }
        }
    }

    @Test fun rejectsUnsafeRedirects() {
        val host = "release-assets.githubusercontent.com"
        assertTrue(Updates.assetRedirect(URI("https://$host/path?sig=test")))
        listOf(
            "http://$host/path", "https://$host.evil.org/path", "https://$host@evil.org/path",
            "https://user@$host/path", "https://$host:8888/path", "https://raw.githubusercontent.com/path",
            "file:///etc/example", "//evil.org"
        ).forEach { assertFalse(it, Updates.assetRedirect(URI(it))) }
    }

    @Test fun acceptsKnownSha256AndReservesCompletionUntilApkVerification() {
        val release = Updates.parse(json, 9)!!
        val output = ByteArrayOutputStream()
        val progress = mutableListOf<Int>()
        Updates.copyApk("abc".byteInputStream(), output, release) { progress.add(it) }
        assertArrayEquals("abc".toByteArray(), output.toByteArray())
        assertEquals(listOf(99), progress)
    }

    @Test fun rejectsTruncatedOversizedAndModifiedDownloads() {
        val release = Updates.parse(json, 9)!!
        for (data in listOf("ab", "abcd", "abd")) {
            assertThrows(IOException::class.java) {
                Updates.copyApk(data.byteInputStream(), ByteArrayOutputStream(), release) {}
            }
        }
    }

    @Test fun absentDigestStillRequiresExpectedLength() {
        val old = Updates.parse(json.replace("\"$digest\"", "null"), 9)!!
        assertNull(old.digest)
        assertNull(Updates.parse(json.replace("\"digest\":\"$digest\",", ""), 9)!!.digest)
        Updates.copyApk("abc".byteInputStream(), ByteArrayOutputStream(), old) {}
        assertThrows(IOException::class.java) {
            Updates.copyApk("ab".byteInputStream(), ByteArrayOutputStream(), old) {}
        }
    }
}
