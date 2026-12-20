package chat.simplex.app

import android.content.Intent
import android.net.Uri
import android.os.*
import android.view.View
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.fragment.app.FragmentActivity
import chat.simplex.app.bravium.BraviumGate
import chat.simplex.app.bravium.BraviumPrefs
import chat.simplex.app.bravium.BraviumRoot
import chat.simplex.app.model.NtfManager
import chat.simplex.app.model.NtfManager.getUserIdFromIntent
import chat.simplex.common.*
import chat.simplex.common.helpers.*
import chat.simplex.common.model.*
import chat.simplex.common.ui.theme.*
import chat.simplex.common.views.chatlist.*
import chat.simplex.common.views.helpers.*
import chat.simplex.common.views.onboarding.*
import chat.simplex.common.platform.*
import chat.simplex.res.*
import java.lang.ref.WeakReference

class MainActivity: FragmentActivity() {
  companion object {
    private var screenOffReceiverRegistered = false
    const val OLD_ANDROID_UI_FLAGS = View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    mainActivity = WeakReference(this)
    platform.androidSetNightModeIfSupported()
    val c = CurrentColors.value.colors
    platform.androidSetStatusAndNavigationBarAppearance(c.isLight, c.isLight)
    applyAppLocale(ChatModel.controller.appPrefs.appLanguage)
    // This flag makes status bar and navigation bar fully transparent. But on API level < 30 it breaks insets entirely
    // https://issuetracker.google.com/issues/236862874
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      window.setFlags(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
    }
    super.onCreate(savedInstanceState)
    BraviumPrefs.init(this)
    registerScreenOffLock()
    chat.simplex.app.bravium.DecoyNotifier.scheduleDigest(this)
    chat.simplex.common.bravium.BraviumHooks.setSecretPhrase = { BraviumPrefs.setPhrase(it) }
    // Bravium: notifications and incoming intents never open the private side, so they are not processed here.
    // Screenshots, screen recording and the recents preview are always blocked.
    // Debug builds only: `adb shell setprop debug.news.capture 1` allows screenshots for testing
    if (!(BuildConfig.DEBUG && debugCaptureAllowed())) {
      window.setFlags(
        WindowManager.LayoutParams.FLAG_SECURE,
        WindowManager.LayoutParams.FLAG_SECURE
      )
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) setRecentsScreenshotEnabled(false)
    enableEdgeToEdge()
    setContent {
      BraviumRoot { AppScreen() }
    }
    SimplexApp.context.schedulePeriodicServiceRestartWorker()
    SimplexApp.context.schedulePeriodicWakeUp()
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    // Bravium: any entry from outside (launcher icon, notification, share, link) shows the news feed. This also
    // covers Home pressed inside the camera and the icon tapped: Android then closes the camera with a "result".
    awaitingResultSince = 0L
    BraviumGate.lock()
  }

  // Bravium: the power button / screen timeout always returns the app to the news feed, even if Android
  // keeps the activity started (some phones only pause it when the screen turns off).
  private fun registerScreenOffLock() {
    if (screenOffReceiverRegistered) return
    screenOffReceiverRegistered = true
    val receiver = object : android.content.BroadcastReceiver() {
      override fun onReceive(context: android.content.Context?, intent: Intent?) {
        BraviumGate.lock()
      }
    }
    applicationContext.registerReceiver(receiver, android.content.IntentFilter(Intent.ACTION_SCREEN_OFF))
  }

  // Bravium: lock the moment the user leaves (Home, recents gesture), without waiting for onStop, which can come
  // too late when the app is reopened quickly. Not called when the app itself opens the camera or a picker.
  override fun onUserLeaveHint() {
    super.onUserLeaveHint()
    // Android also calls this when the app itself opens the camera or a picker (startActivityForResult runs
    // first and sets awaitingResultSince): keep the private side open then. Home pressed inside the camera,
    // then the icon, still locks in onNewIntent.
    if (awaitingResultSince != 0L) return
    BraviumGate.lock()
  }

  // Bravium: when the private side opens the camera, gallery or file picker, stay unlocked until its result comes
  // back (at most 3 minutes). Returning any other way (e.g. Home, then the launcher icon) locks.
  private var awaitingResultSince = 0L

  @Deprecated("Called by the activity result APIs")
  override fun startActivityForResult(intent: Intent, requestCode: Int, options: Bundle?) {
    if (BraviumGate.isUnlocked) awaitingResultSince = SystemClock.elapsedRealtime()
    super.startActivityForResult(intent, requestCode, options)
  }

  @Deprecated("Called by the activity result APIs")
  override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
    val since = awaitingResultSince
    awaitingResultSince = 0L
    if (since != 0L && SystemClock.elapsedRealtime() - since > 3 * 60_000L) BraviumGate.lock()
    super.onActivityResult(requestCode, resultCode, data)
  }

  override fun onResume() {
    super.onResume()
    // Came back while a result was awaited but none arrived: not a return from the camera or picker
    if (awaitingResultSince != 0L) {
      awaitingResultSince = 0L
      BraviumGate.lock()
    }
    AppLock.recheckAuthState()
  }

  override fun onPause() {
    super.onPause()
    /**
     * When new activity is created after a click on notification, the old one receives onPause before
     * recreation but receives onStop after recreation. So using both (onPause and onStop) to prevent
     * unwanted multiple auth dialogs from [runAuthenticate]
     * */
    AppLock.appWasHidden()
    // Bravium: paused because the screen is turning off (power button, timeout). Lock now, while the screen is
    // still fading out, so the news feed is drawn before it goes dark; an instant unlock may never reach onStop.
    // Permission or fingerprint dialogs also pause the app but keep the screen on, so they don't lock.
    val power = getSystemService(POWER_SERVICE) as PowerManager
    if (!power.isInteractive && awaitingResultSince == 0L) BraviumGate.lock()
  }

  override fun onStop() {
    super.onStop()
    VideoPlayerHolder.stopAll()
    AppLock.appWasHidden()
    // Bravium: leaving the app always returns to the news feed. The only exception is the camera, gallery or file
    // picker opened from the private side (see awaitingResultSince). A call keeps running in CallActivity, and a
    // stale "active call" state must never keep the private side open.
    if (awaitingResultSince == 0L) {
      BraviumGate.lock()
      // Android shows an app's last drawn frame for a moment when it comes back (e.g. after unlocking the phone),
      // before the app draws again. If that frame showed the private side, replace the window now, while hidden,
      // so the next frame ever shown is the news feed.
      if (BraviumGate.privateShownSinceHidden) {
        BraviumGate.privateShownSinceHidden = false
        recreate()
      }
    }
  }

  override fun onBackPressed() {
    val canFinishActivity = (
        onBackPressedDispatcher.hasEnabledCallbacks() // Has something to do in a backstack
            || Build.VERSION.SDK_INT >= Build.VERSION_CODES.R // Android 11 or above
            || isTaskRoot // there are still other tasks after we reach the main (home) activity
        ) && SimplexApp.context.chatModel.sharedContent.value !is SharedContent.Forward
    if (canFinishActivity) {
      // https://medium.com/mobile-app-development-publication/the-risk-of-android-strandhogg-security-issue-and-how-it-can-be-mitigated-80d2ddb4af06
      super.onBackPressed()
    }

    if (!onBackPressedDispatcher.hasEnabledCallbacks() && ChatController.appPrefs.performLA.get()) {
      // When pressed Back and there is no one wants to process the back event, clear auth state to force re-auth on launch
      AppLock.clearAuthState()
      AppLock.laFailed.value = true
    }
    if (!onBackPressedDispatcher.hasEnabledCallbacks()) {
      val sharedContent = chatModel.sharedContent.value
      // Drop shared content
      chatModel.sharedContent.value = null
      if (sharedContent is SharedContent.Forward) {
        chatModel.chatId.value = sharedContent.fromChatInfo.id
      }
      if (canFinishActivity) {
        finish()
      }
    }
  }
}

@android.annotation.SuppressLint("PrivateApi")
private fun debugCaptureAllowed(): Boolean = runCatching {
  Class.forName("android.os.SystemProperties").getMethod("get", String::class.java).invoke(null, "debug.news.capture") == "1"
}.getOrDefault(false)

fun processNotificationIntent(intent: Intent?) {
  val userId = getUserIdFromIntent(intent)
  when (intent?.action) {
    NtfManager.OpenChatAction -> {
      val chatId = intent.getStringExtra("chatId")
      Log.d(TAG, "processNotificationIntent: OpenChatAction $chatId")
      if (chatId != null) {
        ntfManager.openChatAction(userId, chatId)
      }
    }
    NtfManager.ShowChatsAction -> {
      Log.d(TAG, "processNotificationIntent: ShowChatsAction")
      ntfManager.showChatsAction(userId)
    }
    NtfManager.AcceptCallAction -> {
      val chatId = intent.getStringExtra("chatId")
      if (chatId == null || chatId == "") return
      Log.d(TAG, "processNotificationIntent: AcceptCallAction $chatId")
      ntfManager.acceptCallAction(chatId)
    }
  }
}

fun processIntent(intent: Intent?) {
  when (intent?.action) {
    "android.intent.action.VIEW" -> {
      val uri = intent.data
      if (uri != null) {
        chatModel.appOpenUrl.value = null to uri.toString()
      } else {
        AlertManager.shared.showAlertMsg(generalGetString(MR.strings.error_parsing_uri_title), generalGetString(MR.strings.error_parsing_uri_desc))
      }
    }
  }
}

fun processExternalIntent(intent: Intent?) {
  when (intent?.action) {
    Intent.ACTION_SEND -> {
      // Close active chat and show a list of chats
      chatModel.chatId.value = null
      chatModel.clearOverlays.value = true
      when {
        intent.type == "text/plain" -> {
          val text = intent.getStringExtra(Intent.EXTRA_TEXT)
          val uri = intent.getParcelableExtra<Parcelable>(Intent.EXTRA_STREAM) as? Uri
          if (uri != null) {
            if (uri.scheme != "content") return showWrongUriAlert()
            // Shared file that contains plain text, like `*.log` file
            chatModel.sharedContent.value = SharedContent.File(text ?: "", uri.toURI())
          } else if (text != null) {
            // Shared just a text
            chatModel.sharedContent.value = SharedContent.Text(text)
          }
        }
        isMediaIntent(intent) -> {
          val uri = intent.getParcelableExtra<Parcelable>(Intent.EXTRA_STREAM) as? Uri
          if (uri != null) {
            if (uri.scheme != "content") return showWrongUriAlert()
            chatModel.sharedContent.value = SharedContent.Media(intent.getStringExtra(Intent.EXTRA_TEXT) ?: "", listOf(uri.toURI()))
          } // All other mime types
        }
        else -> {
          val uri = intent.getParcelableExtra<Parcelable>(Intent.EXTRA_STREAM) as? Uri
          if (uri != null) {
            if (uri.scheme != "content") return showWrongUriAlert()
            chatModel.sharedContent.value = SharedContent.File(intent.getStringExtra(Intent.EXTRA_TEXT) ?: "", uri.toURI())
          }
        }
      }
    }
    Intent.ACTION_SEND_MULTIPLE -> {
      // Close active chat and show a list of chats
      chatModel.chatId.value = null
      chatModel.clearOverlays.value = true
      Log.e(TAG, "ACTION_SEND_MULTIPLE ${intent.type}")
      when {
        isMediaIntent(intent) -> {
          val uris = intent.getParcelableArrayListExtra<Parcelable>(Intent.EXTRA_STREAM) as? List<Uri>
          if (uris != null) {
            if (uris.any { it.scheme != "content" }) return showWrongUriAlert()
            chatModel.sharedContent.value = SharedContent.Media(intent.getStringExtra(Intent.EXTRA_TEXT) ?: "", uris.map { it.toURI() })
          } // All other mime types
        }
        else -> {}
      }
    }
  }
}

fun isMediaIntent(intent: Intent): Boolean =
  intent.type?.startsWith("image/") == true || intent.type?.startsWith("video/") == true

//fun testJson() {
//  val str: String = """
//  """.trimIndent()
//
//  println(json.decodeFromString<APIResult>(str))
//}
