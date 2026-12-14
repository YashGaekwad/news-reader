package chat.simplex.app.bravium

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * A Keystore key that can only be used after a strong biometric check, and that Android destroys
 * when a fingerprint is added or removed. A successful BiometricPrompt with this key's cipher proves
 * that a fingerprint enrolled at setup time was used.
 */
object BioKey {
  private const val ALIAS = "feed_cache_key"
  private const val TRANSFORMATION = "AES/GCM/NoPadding"

  sealed class State {
    class Ready(val cipher: Cipher) : State()
    object Invalidated : State()  // fingerprints changed since setup
    object Missing : State()
  }

  private fun keyStore() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

  fun create() {
    keyStore().deleteEntry(ALIAS)
    val builder = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
      .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
      .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
      .setUserAuthenticationRequired(true)
      .setInvalidatedByBiometricEnrollment(true)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      builder.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
    }
    KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
      init(builder.build())
      generateKey()
    }
  }

  fun state(): State {
    val key = try {
      keyStore().getKey(ALIAS, null) as? SecretKey
    } catch (e: Exception) {
      null
    } ?: return State.Missing
    return try {
      State.Ready(Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key) })
    } catch (e: KeyPermanentlyInvalidatedException) {
      State.Invalidated
    }
  }

  /** Confirms the authenticated cipher is usable: it throws if the biometric check did not unlock it. */
  fun verify(cipher: Cipher): Boolean = try {
    cipher.doFinal(ByteArray(16))
    true
  } catch (e: Exception) {
    false
  }
}
