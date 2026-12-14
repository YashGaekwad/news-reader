package chat.simplex.app.bravium

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.pullrefresh.PullRefreshIndicator
import androidx.compose.material.pullrefresh.pullRefresh
import androidx.compose.material.pullrefresh.rememberPullRefreshState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.runtime.saveable.rememberSaveable

private data class NewsColors(
  val bg: Color, val surface: Color, val fg: Color, val muted: Color, val accent: Color,
  val chip: Color, val chipSelected: Color, val chipSelectedFg: Color, val divider: Color,
)

private val Light = NewsColors(
  bg = Color(0xFFF5F6F8), surface = Color.White, fg = Color(0xFF15181D), muted = Color(0xFF6B7280),
  accent = Color(0xFF2563EB), chip = Color(0xFFE9ECF1), chipSelected = Color(0xFF15181D),
  chipSelectedFg = Color.White, divider = Color(0xFFE5E7EB),
)
private val Dark = NewsColors(
  bg = Color(0xFF0E1116), surface = Color(0xFF171B22), fg = Color(0xFFE8EAED), muted = Color(0xFF9AA1AB),
  accent = Color(0xFF6EA0FF), chip = Color(0xFF1F2530), chipSelected = Color(0xFFE8EAED),
  chipSelectedFg = Color(0xFF0E1116), divider = Color(0xFF242A33),
)

private sealed class FeedState {
  object Loading : FeedState()
  class Loaded(val items: List<NewsItem>) : FeedState()
  object Error : FeedState()
}

@Composable
fun NewsScreen() {
  val c = if (isSystemInDarkTheme()) Dark else Light
  var topic by rememberSaveable { mutableStateOf(NewsTopic.Top) }
  var searchQuery by rememberSaveable { mutableStateOf<String?>(null) }
  var state by remember { mutableStateOf<FeedState>(FeedState.Loading) }
  var refreshing by remember { mutableStateOf(false) }
  var reloadKey by remember { mutableStateOf(0) }

  val appContext = LocalContext.current.applicationContext
  LaunchedEffect(topic, searchQuery, reloadKey) {
    val q = searchQuery
    // Show the saved feed at once, then replace it when the fresh one arrives
    val cached = if (q == null) HeadlineCache.load(appContext, topic.name) else emptyList()
    if (cached.isNotEmpty()) state = FeedState.Loaded(cached)
    else if (!refreshing) state = FeedState.Loading
    val fresh = runCatching {
      if (q != null) NewsRepository.search(q) else NewsRepository.topic(topic)
    }.onFailure { android.util.Log.w("NewsFeed", "load failed", it) }.getOrNull()
    if (fresh != null) {
      if (q == null) HeadlineCache.save(appContext, topic.name, fresh)
      state = FeedState.Loaded(fresh)
    } else if (cached.isEmpty()) {
      state = FeedState.Error
    }
    refreshing = false
  }

  val pullState = rememberPullRefreshState(refreshing, { refreshing = true; reloadKey++ })

  Column(Modifier.fillMaxSize().background(c.bg).statusBarsPadding()) {
    // Header
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
      if (searchQuery != null) {
        Icon(
          Icons.Outlined.ArrowBack, "Back", tint = c.fg,
          modifier = Modifier.clip(CircleShape).clickable { searchQuery = null }.padding(4.dp)
        )
        Spacer(Modifier.width(10.dp))
      }
      Text(
        if (searchQuery != null) "Results" else "News",
        color = c.fg, fontSize = 28.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Serif,
      )
    }

    SearchField(c) { q ->
      if (!BraviumGate.onSearch(q)) {
        if (q.isNotBlank()) searchQuery = q.trim()
      }
    }

    if (searchQuery == null) {
      LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        items(NewsTopic.values().toList()) { t ->
          val sel = t == topic
          Box(
            Modifier.clip(RoundedCornerShape(18.dp))
              .background(if (sel) c.chipSelected else c.chip)
              .clickable { topic = t }
              .padding(horizontal = 14.dp, vertical = 8.dp)
          ) {
            Text(t.label, color = if (sel) c.chipSelectedFg else c.fg, fontSize = 14.sp, fontWeight = FontWeight.Medium)
          }
        }
      }
    } else {
      Text(
        "“$searchQuery”", color = c.muted, fontSize = 14.sp,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
      )
    }

    Box(Modifier.fillMaxSize().pullRefresh(pullState)) {
      when (val s = state) {
        FeedState.Loading -> SkeletonList(c)
        FeedState.Error -> CenterMessage(c, "Couldn't load news", "Check your connection and pull down to retry.")
        is FeedState.Loaded -> if (s.items.isEmpty()) {
          CenterMessage(c, "No stories found", "Try a different search.")
        } else {
          val context = LocalContext.current
          LazyColumn(
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxSize().navigationBarsPadding(),
          ) {
            itemsIndexed(s.items) { i, item ->
              StoryCard(c, item, featured = i == 0 && searchQuery == null) { openArticle(context, item.link) }
            }
          }
        }
      }
      PullRefreshIndicator(refreshing, pullState, Modifier.align(Alignment.TopCenter), backgroundColor = c.surface, contentColor = c.accent)
    }
  }
}

private fun <T> androidx.compose.foundation.lazy.LazyListScope.itemsIndexed(list: List<T>, content: @Composable (Int, T) -> Unit) {
  items(list.size) { i -> content(i, list[i]) }
}

@Composable
private fun SearchField(c: NewsColors, onSubmit: (String) -> Unit) {
  Row(
    Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth().height(48.dp)
      .clip(RoundedCornerShape(24.dp)).background(c.surface).padding(horizontal = 16.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Icon(Icons.Outlined.Search, null, tint = c.muted)
    Spacer(Modifier.width(10.dp))
    val fg = c.fg.toArgb()
    val hint = c.muted.toArgb()
    AndroidView(
      modifier = Modifier.weight(1f),
      factory = { ctx ->
        EditText(ctx).apply {
          background = null
          setPadding(0, 0, 0, 0)
          isSingleLine = true
          textSize = 16f
          this.hint = "Search topics, places and sources"
          inputType = InputType.TYPE_CLASS_TEXT
          // A plain search keyboard: IME_FLAG_NO_PERSONALIZED_LEARNING would show an "incognito" keyboard, a giveaway
          imeOptions = EditorInfo.IME_ACTION_SEARCH
          isSaveEnabled = false
          setOnEditorActionListener { v, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
              val q = text.toString()
              setText("")
              clearFocus()
              (ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(v.windowToken, 0)
              onSubmit(q)
              true
            } else false
          }
        }
      },
      update = { it.setTextColor(fg); it.setHintTextColor(hint) },
    )
  }
}

@Composable
private fun StoryCard(c: NewsColors, item: NewsItem, featured: Boolean, onClick: () -> Unit) {
  Column(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.surface).clickable(onClick = onClick)
      .padding(horizontal = 16.dp, vertical = if (featured) 18.dp else 14.dp)
  ) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Box(Modifier.size(18.dp).clip(CircleShape).background(sourceColor(item.source)), contentAlignment = Alignment.Center) {
        Text(item.source.firstOrNull()?.uppercase() ?: "•", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
      }
      Spacer(Modifier.width(8.dp))
      Text(item.source, color = c.muted, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, false))
      if (item.publishedMs > 0) {
        Text("  ·  ${relativeTime(item.publishedMs)}", color = c.muted, fontSize = 13.sp, maxLines = 1)
      }
    }
    Spacer(Modifier.height(8.dp))
    Text(
      item.title, color = c.fg,
      fontSize = if (featured) 22.sp else 17.sp,
      lineHeight = if (featured) 28.sp else 23.sp,
      fontWeight = if (featured) FontWeight.Bold else FontWeight.SemiBold,
      fontFamily = if (featured) FontFamily.Serif else FontFamily.Default,
      maxLines = 4, overflow = TextOverflow.Ellipsis,
    )
  }
}

@Composable
private fun SkeletonList(c: NewsColors) {
  Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
    repeat(6) { i ->
      Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.surface).padding(16.dp)) {
        Box(Modifier.width(110.dp).height(12.dp).clip(RoundedCornerShape(6.dp)).background(c.chip))
        Spacer(Modifier.height(12.dp))
        Box(Modifier.fillMaxWidth().height(if (i == 0) 20.dp else 16.dp).clip(RoundedCornerShape(6.dp)).background(c.chip))
        Spacer(Modifier.height(8.dp))
        Box(Modifier.fillMaxWidth(0.7f).height(if (i == 0) 20.dp else 16.dp).clip(RoundedCornerShape(6.dp)).background(c.chip))
      }
    }
  }
}

@Composable
private fun CenterMessage(c: NewsColors, title: String, body: String) {
  // Scrollable so pull-to-refresh still works on an empty or error screen
  LazyColumn(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
    item {
      Spacer(Modifier.height(120.dp))
      Text(title, color = c.fg, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
      Spacer(Modifier.height(6.dp))
      Text(body, color = c.muted, fontSize = 14.sp)
    }
  }
}

private val sourcePalette = listOf(
  Color(0xFF2563EB), Color(0xFFDC2626), Color(0xFF059669), Color(0xFFD97706),
  Color(0xFF7C3AED), Color(0xFF0891B2), Color(0xFFDB2777), Color(0xFF4B5563),
)

private fun sourceColor(source: String) = sourcePalette[(source.hashCode() and 0x7fffffff) % sourcePalette.size]

private fun relativeTime(ms: Long): String {
  val diff = (System.currentTimeMillis() - ms).coerceAtLeast(0) / 60_000
  return when {
    diff < 1 -> "now"
    diff < 60 -> "${diff}m"
    diff < 24 * 60 -> "${diff / 60}h"
    else -> "${diff / (24 * 60)}d"
  }
}

fun openArticle(context: Context, url: String) {
  runCatching {
    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
  }
}
