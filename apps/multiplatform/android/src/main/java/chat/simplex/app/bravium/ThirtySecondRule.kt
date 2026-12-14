package chat.simplex.app.bravium

import chat.simplex.common.model.*
import chat.simplex.common.platform.Log
import chat.simplex.common.platform.TAG
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * SimpleX's own disappearing-message timer, kept at 1 day on the profile and on every direct chat as a safety net.
 * The 30-seconds-after-read deletion on both phones is done by [chat.simplex.common.bravium.SeenSync].
 * Re-applied while the app is unlocked, so changing it in a chat's settings does not stick.
 */
object ThirtySecondRule {
  const val TTL_SECONDS = 86_400
  private val wanted = TimedMessagesPreference(allow = FeatureAllowed.YES, ttl = TTL_SECONDS)

  suspend fun enforceLoop() {
    while (true) {
      runCatching { enforceOnce() }.onFailure { Log.e(TAG, "ThirtySecondRule: ${it.message}") }
      delay(5_000)
    }
  }

  private suspend fun enforceOnce() {
    val m = ChatModel
    val c = m.controller
    val user = m.currentUser.value ?: return
    if (!m.chatRunning.value.let { it == true }) return

    if (user.fullPreferences.timedMessages != wanted) {
      val prefs = user.fullPreferences.copy(timedMessages = wanted)
      val updated = c.apiUpdateProfile(user.remoteHostId, user.profile.toProfile().copy(preferences = prefs.toPreferences()))
      if (updated != null) {
        val (profile, contacts) = updated
        m.updateCurrentUser(user.remoteHostId, profile, prefs)
        withContext(Dispatchers.Main) { contacts.forEach { m.chatsContext.updateContact(user.remoteHostId, it) } }
      }
    }

    val contacts = m.chats.value.mapNotNull { (it.chatInfo as? ChatInfo.Direct)?.contact }
    for (ct in contacts) {
      if (ct.contactStatus != ContactStatus.Active || ct.userPreferences.timedMessages == wanted) continue
      val toContact = c.apiSetContactPrefs(user.remoteHostId, ct.contactId, ct.userPreferences.copy(timedMessages = wanted))
      if (toContact != null) withContext(Dispatchers.Main) { m.chatsContext.updateContact(user.remoteHostId, toContact) }
    }
  }
}
