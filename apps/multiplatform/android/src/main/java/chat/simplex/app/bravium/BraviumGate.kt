package chat.simplex.app.bravium

import androidx.compose.runtime.mutableStateOf

enum class GateStage {
  News,          // the decoy news reader
  SetupPin,      // first run: choose a PIN
  SetupConfirm,  // first run: repeat the PIN
  SetupBio,      // first run: link the fingerprint
  Bio,           // unlock step 1: fingerprint
  Pin,           // unlock step 2: PIN
  ReauthPin,     // fingerprints changed on the phone: PIN first, then a fresh fingerprint
  ReauthBio,
  Unlocked,      // the private side
}

/**
 * Order: secret phrase in news search -> fingerprint -> PIN.
 * Any failure returns to the news feed without saying why.
 */
object BraviumGate {
  val stage = mutableStateOf(GateStage.News)
  internal var pendingPin: String? = null
  internal val setupMismatch = mutableStateOf(false)

  /** Called with every news search. Returns true when the search was the secret phrase and was consumed. */
  fun onSearch(query: String): Boolean {
    if (stage.value != GateStage.News) return false
    if (!BraviumPrefs.matchesPhrase(query)) return false
    if (!BraviumPrefs.isSetupDone) {
      stage.value = GateStage.SetupPin
      return true
    }
    if (BraviumPrefs.isLockedOut) return false // behaves like any other search
    stage.value = when (BioKey.state()) {
      is BioKey.State.Ready -> GateStage.Bio
      else -> GateStage.ReauthPin
    }
    return true
  }

  fun fail(countAsFailure: Boolean = true) {
    if (countAsFailure && BraviumPrefs.isSetupDone) BraviumPrefs.registerFailure()
    lock()
  }

  fun unlock() {
    BraviumPrefs.resetFailures()
    pendingPin = null
    privateShownSinceHidden = true
    stage.value = GateStage.Unlocked
  }

  /** True once the private side was shown, until the window that drew it is replaced (see MainActivity.onStop). */
  var privateShownSinceHidden = false

  fun lock() {
    pendingPin = null
    stage.value = GateStage.News
  }

  val isUnlocked: Boolean get() = stage.value == GateStage.Unlocked
}

@androidx.compose.runtime.Composable
fun BraviumRoot(privateContent: @androidx.compose.runtime.Composable () -> Unit) {
  when (val stage = BraviumGate.stage.value) {
    GateStage.Unlocked -> {
      androidx.compose.runtime.LaunchedEffect(Unit) { ThirtySecondRule.enforceLoop() }
      privateContent()
    }
    GateStage.News -> NewsScreen()
    else -> GateFlow(stage)
  }
}
