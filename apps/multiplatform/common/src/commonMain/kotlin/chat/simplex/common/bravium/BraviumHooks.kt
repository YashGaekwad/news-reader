package chat.simplex.common.bravium

/** Set by the Android app module: actions of the Bravium gate that the shared UI can call. */
object BraviumHooks {
  var setSecretPhrase: ((String) -> Unit)? = null
}
