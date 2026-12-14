package chat.simplex.app.bravium

import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricPrompt
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Backspace
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import javax.crypto.Cipher

private val GateBg = Color(0xFF0E1116)
private val GateFg = Color(0xFFE8EAED)
private val GateMuted = Color(0xFF8A9099)
private val GateAccent = Color(0xFF4C8DFF)
private val KeyBg = Color(0xFF1A1F27)

@Composable
fun GateFlow(stage: GateStage) {
  BackHandler { BraviumGate.fail(countAsFailure = false) }
  Box(Modifier.fillMaxSize().background(GateBg).systemBarsPadding()) {
    when (stage) {
      GateStage.SetupPin -> PinEntry(
        title = "Create a PIN",
        subtitle = if (BraviumGate.setupMismatch.value) "PINs didn't match. Choose a PIN again."
        else "At least ${BraviumPrefs.MIN_PIN_LENGTH} digits. There is no way to recover it.",
        subtitleColor = if (BraviumGate.setupMismatch.value) Color(0xFFFF6B6B) else GateMuted,
        minLength = BraviumPrefs.MIN_PIN_LENGTH,
      ) { pin ->
        BraviumGate.setupMismatch.value = false
        BraviumGate.pendingPin = pin
        BraviumGate.stage.value = GateStage.SetupConfirm
      }
      GateStage.SetupConfirm -> PinEntry(
        title = "Repeat your PIN",
        subtitle = "Enter the same PIN again.",
        minLength = BraviumPrefs.MIN_PIN_LENGTH,
      ) { pin ->
        if (pin == BraviumGate.pendingPin) BraviumGate.stage.value = GateStage.SetupBio
        else {
          BraviumGate.setupMismatch.value = true
          BraviumGate.pendingPin = null
          BraviumGate.stage.value = GateStage.SetupPin
        }
      }
      GateStage.SetupBio -> FingerprintStep(
        title = "Link your fingerprint",
        subtitle = "Touch the sensor to confirm. From now on you'll need your fingerprint and your PIN.",
        createKey = true,
      ) {
        BraviumPrefs.setPinAndFinishSetup(BraviumGate.pendingPin ?: return@FingerprintStep BraviumGate.lock())
        BraviumGate.unlock()
      }
      GateStage.Bio -> FingerprintStep(title = "", subtitle = "", createKey = false, silent = true) {
        BraviumGate.stage.value = GateStage.Pin
      }
      GateStage.Pin -> PinEntry(title = "Enter PIN", subtitle = "", minLength = BraviumPrefs.MIN_PIN_LENGTH) { pin ->
        if (BraviumPrefs.checkPin(pin)) BraviumGate.unlock() else BraviumGate.fail()
      }
      GateStage.ReauthPin -> PinEntry(title = "Enter PIN", subtitle = "", minLength = BraviumPrefs.MIN_PIN_LENGTH) { pin ->
        if (BraviumPrefs.checkPin(pin)) BraviumGate.stage.value = GateStage.ReauthBio else BraviumGate.fail()
      }
      GateStage.ReauthBio -> FingerprintStep(
        title = "Confirm your fingerprint",
        subtitle = "Fingerprints on this phone changed. Touch the sensor to continue.",
        createKey = true,
      ) { BraviumGate.unlock() }
      else -> {}
    }
  }
}

@Composable
private fun PinEntry(
  title: String,
  subtitle: String,
  subtitleColor: Color = GateMuted,
  minLength: Int,
  maxLength: Int = 12,
  onDone: (String) -> Unit,
) {
  var pin by remember(title) { mutableStateOf("") }
  Column(
    Modifier.fillMaxSize().padding(horizontal = 32.dp, vertical = 24.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Spacer(Modifier.weight(1f))
    Text(title, color = GateFg, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
    if (subtitle.isNotEmpty()) {
      Spacer(Modifier.height(8.dp))
      Text(subtitle, color = subtitleColor, fontSize = 14.sp, textAlign = TextAlign.Center)
    }
    Spacer(Modifier.height(28.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.height(16.dp)) {
      val shown = maxOf(minLength, pin.length)
      repeat(shown) { i ->
        val filled = i < pin.length
        val s by animateFloatAsState(if (filled) 1f else 0.7f, label = "dot")
        Box(
          Modifier.size(14.dp).scale(s).clip(CircleShape)
            .background(if (filled) GateFg else Color(0xFF2E343D))
        )
      }
    }
    Spacer(Modifier.weight(1f))
    val keys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "⌫", "0", "✓")
    keys.chunked(3).forEach { row ->
      Row(horizontalArrangement = Arrangement.spacedBy(24.dp), modifier = Modifier.padding(vertical = 8.dp)) {
        row.forEach { k ->
          val enabled = when (k) {
            "✓" -> pin.length >= minLength
            "⌫" -> pin.isNotEmpty()
            else -> pin.length < maxLength
          }
          Box(
            Modifier.size(76.dp).clip(CircleShape)
              .background(if (k == "✓" && enabled) GateAccent else KeyBg)
              .clickable(enabled = enabled) {
                when (k) {
                  "⌫" -> pin = pin.dropLast(1)
                  "✓" -> { val p = pin; pin = ""; onDone(p) }
                  else -> pin += k
                }
              },
            contentAlignment = Alignment.Center,
          ) {
            when (k) {
              "⌫" -> Icon(Icons.Outlined.Backspace, null, tint = if (enabled) GateFg else GateMuted)
              "✓" -> Icon(Icons.Outlined.Check, null, tint = if (enabled) Color.White else GateMuted)
              else -> Text(k, color = GateFg, fontSize = 28.sp, fontWeight = FontWeight.Medium)
            }
          }
        }
      }
    }
    Spacer(Modifier.height(16.dp))
  }
}

@Composable
private fun FingerprintStep(
  title: String,
  subtitle: String,
  createKey: Boolean,
  silent: Boolean = false,
  onSuccess: () -> Unit,
) {
  val context = LocalContext.current
  val activity = context as? FragmentActivity
  val canAuth = remember { BiometricManager.from(context).canAuthenticate(BIOMETRIC_STRONG) }
  var attempt by remember { mutableStateOf(0) }

  if (canAuth != BiometricManager.BIOMETRIC_SUCCESS) {
    if (silent) {
      LaunchedEffect(Unit) { BraviumGate.fail() }
      return
    }
    NoFingerprint()
    return
  }

  LaunchedEffect(attempt) {
    if (activity == null) return@LaunchedEffect BraviumGate.fail(false)
    val cipher: Cipher = if (createKey) {
      runCatching { BioKey.create() }
      (BioKey.state() as? BioKey.State.Ready)?.cipher
    } else {
      (BioKey.state() as? BioKey.State.Ready)?.cipher
    } ?: return@LaunchedEffect BraviumGate.fail()

    val prompt = BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), object : BiometricPrompt.AuthenticationCallback() {
      override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
        val c = result.cryptoObject?.cipher
        if (c != null && BioKey.verify(c)) onSuccess() else BraviumGate.fail()
      }

      override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
        val userCancelled = errorCode == BiometricPrompt.ERROR_USER_CANCELED ||
            errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON ||
            errorCode == BiometricPrompt.ERROR_CANCELED
        BraviumGate.fail(countAsFailure = !userCancelled)
      }
    })
    val info = BiometricPrompt.PromptInfo.Builder()
      .setTitle("Confirm it's you")
      .setNegativeButtonText("Cancel")
      .setAllowedAuthenticators(BIOMETRIC_STRONG)
      .setConfirmationRequired(false)
      .build()
    prompt.authenticate(info, BiometricPrompt.CryptoObject(cipher))
  }

  Column(
    Modifier.fillMaxSize().padding(32.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center,
  ) {
    if (!silent) {
      Box(
        Modifier.size(96.dp).clip(CircleShape).background(KeyBg).clickable { attempt++ },
        contentAlignment = Alignment.Center,
      ) { Icon(Icons.Outlined.Fingerprint, null, tint = GateAccent, modifier = Modifier.size(52.dp)) }
      Spacer(Modifier.height(24.dp))
      Text(title, color = GateFg, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
      Spacer(Modifier.height(8.dp))
      Text(subtitle, color = GateMuted, fontSize = 14.sp, textAlign = TextAlign.Center)
    }
  }
}

@Composable
private fun NoFingerprint() {
  val context = LocalContext.current
  Column(
    Modifier.fillMaxSize().padding(32.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center,
  ) {
    Icon(Icons.Outlined.Fingerprint, null, tint = GateMuted, modifier = Modifier.size(56.dp))
    Spacer(Modifier.height(20.dp))
    Text("Add a fingerprint first", color = GateFg, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(8.dp))
    Text(
      "This phone has no fingerprint saved. Add one in Settings, then type the phrase again.",
      color = GateMuted, fontSize = 14.sp, textAlign = TextAlign.Center,
    )
    Spacer(Modifier.height(24.dp))
    Button(
      onClick = {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Intent(Settings.ACTION_BIOMETRIC_ENROLL)
        else Intent(Settings.ACTION_SECURITY_SETTINGS)
        BraviumGate.lock()
        runCatching { context.startActivity(intent) }
      },
      shape = RoundedCornerShape(24.dp),
      colors = ButtonDefaults.buttonColors(backgroundColor = GateAccent, contentColor = Color.White),
    ) { Text("Open Settings") }
  }
}
