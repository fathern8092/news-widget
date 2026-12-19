package uk.co.fathern.headlines

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.xml.sax.SAXException

class FeedTest {
    private val base = "https://www.bbc.co.uk/news"
    private val photo = "https://ichef.bbci.co.uk/ace/standard/240/cpsprodpb/image.jpg"

    private fun rss(items: String) = """
        <rss xmlns:media="http://search.yahoo.com/mrss/" version="2.0">
          <channel><title>BBC News</title><link>$base</link>$items</channel>
        </rss>
    """.trimIndent()

    private fun item(url: String, title: String = "Headline", extra: String = "") =
        "<item><title>$title</title><link>$url</link>$extra</item>"

    @Test fun readsBbcFormatAndKeepsEditorialOrder() {
        val xml = rss(
            item("$base/articles/c1?at_medium=RSS&amp;at_campaign=rss", "<![CDATA[ One & two ]]>",
                """<pubDate>Sat, 19 Dec 2026 17:22:40 GMT</pubDate>
                   <media:thumbnail width="240" height="135" url="$photo"/>""") +
            item("$base/live/c2", "Later &amp; lower", "<pubDate>Sat, 19 Dec 2026 18:00:00 GMT</pubDate>")
        )
        assertEquals(listOf(
            Story("One & two", "$base/articles/c1", Instant.parse("2026-12-19T17:22:40Z").toEpochMilli(), photo),
            Story("Later & lower", "$base/live/c2", Instant.parse("2026-12-19T18:00:00Z").toEpochMilli(), null)
        ), Feed.parse(xml))
    }

    @Test fun cleansDescriptionsAndDoesNotCarryThemOverToTheNextStory() {
        val xml = rss(
            item("$base/articles/c1", extra = """<description><![CDATA[
                <p> One&nbsp; <strong>detail</strong>.</p><p>Another &amp; more. </p>
            ]]></description>""") +
            item("$base/articles/c2") +
            item("$base/articles/c3", extra =
                "<description> A <em>new</em> story.<br/>Read &amp; listen. </description>")
        )
        assertEquals(listOf("One detail. Another & more.", "", "A new story. Read & listen."),
            Feed.parse(xml).map { it.summary })
    }

    @Test fun keepsFirstOccurrenceAcrossEditionsAndTrackingParameters() {
        val xml = rss(item("https://www.bbc.com/news/articles/c3/?at_medium=RSS", "First") +
            item("$base/articles/c3#latest", "Repeat") +
            item("$base/uk-politics-12345678", "Old URL", "<pubDate>invalid</pubDate>"))
        assertEquals(listOf(
            Story("First", "$base/articles/c3", 0L, null),
            Story("Old URL", "$base/uk-politics-12345678", 0L, null)
        ), Feed.parse(xml))
    }

    @Test fun skipsPromotionsOtherServicesAndMissingData() {
        val xml = rss(item("$base/articles/c32l4j47275eo", "Download now") +
            item("$base/articles/c1", "Download the BBC News app") +
            item("https://www.bbc.co.uk/sport/cricket/articles/abc") +
            item("https://www.bbc.co.uk/iplayer/episode/def") +
            item("$base/videos/c4") + item("$base/articles/c5", " ") +
            "<item><title>Missing link</title></item>")
        assertTrue(Feed.parse(xml).isEmpty())
    }

    @Test fun rejectsUntrustedArticleAndImageAddresses() {
        val bad = listOf(
            "http://www.bbc.co.uk/news/articles/a", "https://www.bbc.co.uk.evil.test/news/articles/a",
            "https://www.bbc.co.uk@evil.test/news/articles/a", "https://user@bbc.com/news/articles/a",
            "https://bbc.com:8888/news/articles/a", "$base/articles/../sport", "$base/articles/a%2fsport",
            "javascript:alert(1)", "/news/articles/a", "broken URI"
        )
        val xml = rss(bad.joinToString("") { item(it) } + item("$base/articles/ok", extra =
            """<media:thumbnail url="https://ichef.bbci.co.uk.evil.test/image.jpg"/>"""))
        assertEquals(listOf(Story("Headline", "$base/articles/ok", 0L, null)), Feed.parse(xml))
    }

    @Test fun capsUniqueStoriesAfterFiltering() {
        val items = (1..40).joinToString("") { item("$base/articles/c$it").repeat(2) }
        val result = Feed.parse(rss(items))
        assertEquals(25, result.size)
        assertEquals("$base/articles/c25", result.last().url)
    }

    @Test fun rejectsTruncatedXmlAndEntityDeclarations() {
        assertThrows(SAXException::class.java) { Feed.parse("<rss><channel><item>") }
        assertThrows(IllegalArgumentException::class.java) {
            Feed.parse("""<!DOCTYPE rss [<!ENTITY ext SYSTEM "file:///missing">]>""" + rss(""))
        }
    }
}
