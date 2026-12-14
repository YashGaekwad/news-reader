package chat.simplex.app.bravium

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.*
import chat.simplex.app.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/**
 * Every notification the app shows is a real, random news headline. Tapping it opens that article in the
 * browser: it never opens the app's private side, and it carries no chat or call data.
 */
object DecoyNotifier {
  const val NEWS_CHANNEL = "news_top"
  const val SYNC_CHANNEL = "news_sync"
  private const val FIRST_ID = 7100
  private const val ID_COUNT = 4
  private const val MIN_GAP_MS = 20_000L

  private val oldChannels = listOf(
    "chat.simplex.app.MESSAGE_NOTIFICATION",
    "chat.simplex.app.CALL_NOTIFICATION_2",
    "chat.simplex.app.CALL_NOTIFICATION",
    "chat.simplex.app.CALL_NOTIFICATION_1",
    "chat.simplex.app.LOCK_SCREEN_CALL_NOTIFICATION",
    "chat.simplex.app.SIMPLEX_SERVICE_NOTIFICATION",
    "chat.simplex.app.CALL_SERVICE_NOTIFICATION",
  )

  @Volatile private var lastPostMs = 0L
  private var nextId = 0

  fun ensureChannels(context: Context) {
    val m = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    m.createNotificationChannel(NotificationChannel(NEWS_CHANNEL, "Top stories", NotificationManager.IMPORTANCE_DEFAULT))
    m.createNotificationChannel(NotificationChannel(SYNC_CHANNEL, "Feed updates", NotificationManager.IMPORTANCE_LOW).apply {
      setShowBadge(false)
      lockscreenVisibility = android.app.Notification.VISIBILITY_SECRET
    })
    oldChannels.forEach { m.deleteNotificationChannel(it) }
  }

  /** Shows one random headline. Bursts are merged so that a busy chat looks like one news update. */
  fun post(context: Context) {
    val now = System.currentTimeMillis()
    if (now - lastPostMs < MIN_GAP_MS) return
    lastPostMs = now
    val app = context.applicationContext
    CoroutineScope(Dispatchers.IO).launch {
      val item = NewsRepository.randomHeadline() ?: HeadlineCache.random(app) ?: return@launch
      show(app, item)
    }
  }

  fun show(context: Context, item: NewsItem) {
    ensureChannels(context)
    if (ActivityCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
    val id = FIRST_ID + (nextId++ % ID_COUNT)
    val open = PendingIntent.getActivity(
      context, id,
      Intent(Intent.ACTION_VIEW, Uri.parse(item.link)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    val n = NotificationCompat.Builder(context, NEWS_CHANNEL)
      .setSmallIcon(R.drawable.ntf_icon)
      .setColor(0x2F5BEA)
      .setContentTitle(item.source.ifBlank { "Top stories" })
      .setContentText(item.title)
      .setStyle(NotificationCompat.BigTextStyle().bigText(item.title))
      .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
      .setAutoCancel(true)
      .setContentIntent(open)
      .build()
    NotificationManagerCompat.from(context).notify(id, n)
  }

  /** A few genuine headline notifications a day, so the ones caused by messages don't stand out. */
  fun scheduleDigest(context: Context) {
    val req = PeriodicWorkRequestBuilder<DigestWorker>(7, TimeUnit.HOURS, 2, TimeUnit.HOURS)
      .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
      .build()
    WorkManager.getInstance(context).enqueueUniquePeriodicWork("news_digest", ExistingPeriodicWorkPolicy.KEEP, req)
  }

  class DigestWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
      val item = NewsRepository.randomHeadline() ?: return Result.success()
      show(applicationContext, item)
      return Result.success()
    }
  }
}
