package chat.simplex.app.bravium

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** The last loaded headlines per feed, so the news screen opens instantly on a slow connection. */
object HeadlineCache {
  private const val PREFS = "feed_cache"

  fun save(context: Context, key: String, items: List<NewsItem>) {
    if (items.isEmpty()) return
    val arr = JSONArray()
    items.take(60).forEach {
      arr.put(JSONObject().put("t", it.title).put("s", it.source).put("l", it.link).put("p", it.publishedMs))
    }
    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(key, arr.toString()).apply()
  }

  fun load(context: Context, key: String): List<NewsItem> {
    val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(key, null) ?: return emptyList()
    return runCatching {
      val arr = JSONArray(raw)
      (0 until arr.length()).map { i ->
        val o = arr.getJSONObject(i)
        NewsItem(o.getString("t"), o.optString("s"), o.getString("l"), o.optLong("p"))
      }
    }.getOrDefault(emptyList())
  }

  fun random(context: Context): NewsItem? = load(context, NewsTopic.Top.name).randomOrNull()
}
