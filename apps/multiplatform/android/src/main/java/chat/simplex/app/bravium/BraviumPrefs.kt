package chat.simplex.app.bravium

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Bravium gate storage. Only salted hashes are stored: never the phrase or the PIN.
 * The preference file name is deliberately generic.
 */
object BraviumPrefs {
  const val DEFAULT_PHRASE = "weather 2487"
  const val MIN_PIN_LENGTH = 6
  private const val MAX_FAILURES = 3
  private const val LOCKOUT_MS = 60 * 60 * 1000L
  private const val PBKDF2_ITERATIONS = 120_000

  private const val K_SETUP_DONE = "feed_ready"
  private const val K_PHRASE_SALT = "feed_s1"
  private const val K_PHRASE_HASH = "feed_h1"
  private const val K_PIN_SALT = "feed_s2"
  private const val K_PIN_HASH = "feed_h2"
  private const val K_FAILURES = "feed_f"
  private const val K_LOCKOUT_UNTIL = "feed_l"

  private lateinit var sp: SharedPreferences
  private val random = SecureRandom()

  fun init(context: Context) {
    if (!::sp.isInitialized) sp = context.getSharedPreferences("feed_settings", Context.MODE_PRIVATE)
  }

  val isSetupDone: Boolean get() = sp.getBoolean(K_SETUP_DONE, false)

  fun normalize(input: String): String = input.trim().lowercase().replace(Regex("\\s+"), " ")

  /** True when [input] is the secret phrase (the default one until the user sets their own). */
  fun matchesPhrase(input: String): Boolean {
    val norm = normalize(input)
    if (norm.isEmpty()) return false
    val salt = sp.getString(K_PHRASE_SALT, null)
    val hash = sp.getString(K_PHRASE_HASH, null)
    return if (salt == null || hash == null) {
      MessageDigest.isEqual(norm.toByteArray(), DEFAULT_PHRASE.toByteArray())
    } else {
      MessageDigest.isEqual(sha256(b64d(salt), norm), b64d(hash))
    }
  }

  fun setPhrase(phrase: String) {
    val salt = ByteArray(16).also(random::nextBytes)
    sp.edit()
      .putString(K_PHRASE_SALT, b64e(salt))
      .putString(K_PHRASE_HASH, b64e(sha256(salt, normalize(phrase))))
      .apply()
  }

  fun setPinAndFinishSetup(pin: String) {
    val salt = ByteArray(16).also(random::nextBytes)
    sp.edit()
      .putString(K_PIN_SALT, b64e(salt))
      .putString(K_PIN_HASH, b64e(pbkdf2(pin, salt)))
      .putBoolean(K_SETUP_DONE, true)
      .apply()
    resetFailures()
  }

  fun checkPin(pin: String): Boolean {
    val salt = sp.getString(K_PIN_SALT, null) ?: return false
    val hash = sp.getString(K_PIN_HASH, null) ?: return false
    return MessageDigest.isEqual(pbkdf2(pin, b64d(salt)), b64d(hash))
  }

  val isLockedOut: Boolean get() = System.currentTimeMillis() < sp.getLong(K_LOCKOUT_UNTIL, 0)

  fun registerFailure() {
    val f = sp.getInt(K_FAILURES, 0) + 1
    if (f >= MAX_FAILURES) {
      sp.edit().putInt(K_FAILURES, 0).putLong(K_LOCKOUT_UNTIL, System.currentTimeMillis() + LOCKOUT_MS).apply()
    } else {
      sp.edit().putInt(K_FAILURES, f).apply()
    }
  }

  fun resetFailures() {
    sp.edit().putInt(K_FAILURES, 0).putLong(K_LOCKOUT_UNTIL, 0).apply()
  }

  private fun sha256(salt: ByteArray, s: String): ByteArray =
    MessageDigest.getInstance("SHA-256").run { update(salt); digest(s.toByteArray()) }

  private fun pbkdf2(pin: String, salt: ByteArray): ByteArray {
    val spec = PBEKeySpec(pin.toCharArray(), salt, PBKDF2_ITERATIONS, 256)
    return try {
      SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    } finally {
      spec.clearPassword()
    }
  }

  private fun b64e(b: ByteArray) = Base64.encodeToString(b, Base64.NO_WRAP)
  private fun b64d(s: String) = Base64.decode(s, Base64.NO_WRAP)
}
