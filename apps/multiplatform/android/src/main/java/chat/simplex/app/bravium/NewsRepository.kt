package chat.simplex.app.bravium

import android.util.Xml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Locale

data class NewsItem(
  val title: String,
  val source: String,
  val link: String,
  val publishedMs: Long,
)

enum class NewsTopic(val label: String, val code: String?) {
  Top("Top stories", null),
  India("India", "NATION"),
  World("World", "WORLD"),
  Business("Business", "BUSINESS"),
  Technology("Technology", "TECHNOLOGY"),
  Sports("Sports", "SPORTS"),
  Entertainment("Entertainment", "ENTERTAINMENT"),
  Science("Science", "SCIENCE"),
  Health("Health", "HEALTH"),
}

/** Public Google News RSS feeds. No account, no key, nothing about the user is sent. */
object NewsRepository {
  private const val BASE = "https://news.google.com/rss"
  private const val LOCALE = "hl=en-IN&gl=IN&ceid=IN:en"

  suspend fun topic(topic: NewsTopic): List<NewsItem> {
    val url = if (topic.code == null) "$BASE?$LOCALE" else "$BASE/headlines/section/topic/${topic.code}?$LOCALE"
    return fetch(url)
  }

  suspend fun search(query: String): List<NewsItem> =
    fetch("$BASE/search?q=${URLEncoder.encode(query, "UTF-8")}&$LOCALE")

  /** A random real headline, used for disguised notifications. */
  suspend fun randomHeadline(): NewsItem? = runCatching { topic(NewsTopic.Top).randomOrNull() }.getOrNull()

  private suspend fun fetch(url: String): List<NewsItem> = withContext(Dispatchers.IO) {
    val conn = URL(url).openConnection() as HttpURLConnection
    conn.connectTimeout = 15_000
    conn.readTimeout = 15_000
    conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) NewsReader")
    try {
      conn.inputStream.use { parse(it) }
    } finally {
      conn.disconnect()
    }
  }

  private val dateFormat = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US)

  private fun parse(input: java.io.InputStream): List<NewsItem> {
    val parser = Xml.newPullParser()
    parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
    parser.setInput(input, null)
    val items = mutableListOf<NewsItem>()
    var inItem = false
    var title = ""; var link = ""; var source = ""; var date = ""
    var event = parser.eventType
    while (event != XmlPullParser.END_DOCUMENT) {
      when (event) {
        XmlPullParser.START_TAG -> when (parser.name) {
          "item" -> { inItem = true; title = ""; link = ""; source = ""; date = "" }
          "title" -> if (inItem) title = parser.nextText()
          "link" -> if (inItem) link = parser.nextText()
          "source" -> if (inItem) source = parser.nextText()
          "pubDate" -> if (inItem) date = parser.nextText()
        }
        XmlPullParser.END_TAG -> if (parser.name == "item") {
          inItem = false
          if (title.isNotBlank() && link.isNotBlank()) {
            // Google appends " - Source" to each title
            val clean = if (source.isNotBlank() && title.endsWith(" - $source")) title.removeSuffix(" - $source") else title
            val ms = synchronized(dateFormat) { runCatching { dateFormat.parse(date)?.time }.getOrNull() } ?: 0L
            items += NewsItem(clean.trim(), source.trim(), link.trim(), ms)
          }
        }
      }
      event = parser.next()
    }
    return items
  }
}
