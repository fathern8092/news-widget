package uk.co.fathern.headlines

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast

/** Only direct BBC links can be launched, even from a mutable widget row PendingIntent. */
class OpenStory : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        try {
            val url = intent.getStringExtra(EXTRA_URL) ?: return
            val uri = Uri.parse(url)
            if (uri.scheme != "https" || uri.authority != "www.bbc.co.uk" ||
                (uri.path != "/news" && uri.path?.startsWith("/news/") != true)) return
            val view = Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (launch(Intent(view).setPackage("bbc.mobile.news.uk")) || launch(view)) {
                if (url != HOME) ReadStories.mark(this, url)
            } else Toast.makeText(this, "No app could open this BBC link", Toast.LENGTH_LONG).show()
        } finally {
            finish()
        }
    }

    private fun launch(target: Intent): Boolean = try {
        startActivity(target)
        true
    } catch (_: ActivityNotFoundException) { false }
      catch (_: SecurityException) { false }

    companion object {
        const val EXTRA_URL = "storyUrl"
        const val HOME = "https://www.bbc.co.uk/news"
    }
}
