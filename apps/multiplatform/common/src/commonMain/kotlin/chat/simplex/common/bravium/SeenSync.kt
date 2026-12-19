package chat.simplex.common.bravium

import chat.simplex.common.model.*
import chat.simplex.common.platform.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import java.io.File

/**
 * Bravium: a message disappears from BOTH phones a set time after the receiver reads it (default 30 seconds;
 * the reader chooses it in the hidden timer screen, and the signal carries it to the sender).
 *
 * SimpleX has delivery receipts but no read receipts, so when the receiver reads messages, its app sends one
 * hidden "seen" signal that quotes the newest message read. The sender's app never shows the signal: it deletes it
 * and schedules its own copies up to the quoted message for deletion 30 seconds later.
 * The receiver schedules its copies when they are read. Both apps must be Bravium.
 * SimpleX's own disappearing-message timer stays on (1 day) as a safety net if a phone is off.
 */
object SeenSync {
  const val DEFAULT_DELAY_MS = 30_000L
  const val MIN_DELAY_MS = 10_000L
  const val MAX_DELAY_MS = 12 * 60 * 60_000L // below SimpleX's 1-day safety timer
  private const val MARKER = "⁣⁤⁣"

  @Serializable
  private data class Pending(val rhId: Long? = null, val contactId: Long, val itemId: Long, val deleteAt: Long)

  @Serializable
  private data class State(
    val pending: List<Pending> = emptyList(),
    // "rhId:contactId" -> ids of own messages not yet reported as read
    val sent: Map<String, List<Long>> = emptyMap(),
    // how long after reading a message it is deleted; chosen on this phone, applies to messages read here
    val delayMs: Long = DEFAULT_DELAY_MS,
  )

  private val mutex = Mutex()
  private var state: State? = null
  private var started = false
  private val wake = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
  private val file get() = File(dataDir, "feed_state.json")

  fun isSignal(item: ChatItem): Boolean = (item.content.msgContent as? MsgContent.MCText)?.text?.startsWith(MARKER) == true

  private fun key(rhId: Long?, contactId: Long) = "${rhId ?: 0}:$contactId"

  private fun load(): State = state ?: runCatching { json.decodeFromString<State>(file.readText()) }.getOrDefault(State()).also { state = it }

  private fun save(s: State) {
    state = s
    runCatching { file.writeText(json.encodeToString(State.serializer(), s)) }
  }

  fun start() {
    if (started) return
    started = true
    // Sleeps until the next deletion is due (or new work arrives), so it costs nothing while idle
    CoroutineScope(Dispatchers.Default).launch {
      // Touch nothing (files, chat model) until the app and chat engine are fully started:
      // reading dataDir during Application.onCreate breaks file access for the whole process
      delay(3_000)
      while (ChatModel.chatRunning.value != true) delay(2_000)
      while (true) {
        val next = mutex.withLock { load().pending.minOfOrNull { it.deleteAt } }
        if (next == null) wake.receive()
        else {
          val wait = next - System.currentTimeMillis()
          if (wait > 0) withTimeoutOrNull(wait) { wake.receive() }
        }
        val ran = runCatching { processDue() }.onFailure { Log.e(TAG, "SeenSync: ${it.message}") }.getOrDefault(false)
        if (!ran) delay(10_000) // chat engine not running yet
      }
    }
  }

  suspend fun delayMs(): Long = mutex.withLock { load().delayMs }

  suspend fun setDelayMs(ms: Long) {
    mutex.withLock { val s = load(); save(s.copy(delayMs = ms.coerceIn(MIN_DELAY_MS, MAX_DELAY_MS))) }
  }

  /** Remember own messages sent in direct chats, so a later "seen" signal can find them. */
  suspend fun recordSent(rhId: Long?, items: List<AChatItem>) {
    val own = items.filter { it.chatInfo is ChatInfo.Direct && it.chatItem.chatDir is CIDirection.DirectSnd && !isSignal(it.chatItem) }
    if (own.isEmpty()) return
    mutex.withLock {
      val s = load()
      val sent = s.sent.toMutableMap()
      own.forEach {
        val k = key(rhId, (it.chatInfo as ChatInfo.Direct).contact.contactId)
        sent[k] = (sent[k] ?: emptyList()) + it.chatItem.id
      }
      save(s.copy(sent = sent))
    }
  }

  /** The user read messages in a chat: delete them here after the chosen delay and tell the sender. */
  suspend fun onItemsRead(rhId: Long?, cInfo: ChatInfo, itemIds: List<Long>?) {
    if (cInfo !is ChatInfo.Direct) return
    val contactId = cInfo.contact.contactId
    val loaded = ChatModel.chatsContext.chatItems.value
    val received = loaded.filter { it.chatDir is CIDirection.DirectRcv && !isSignal(it) && (itemIds == null || it.id in itemIds) }.map { it.id }
    val ids = if (itemIds != null) (received + itemIds).distinct() else received
    if (ids.isEmpty()) return
    val delay = mutex.withLock {
      val s = load()
      val at = System.currentTimeMillis() + s.delayMs
      save(s.copy(pending = s.pending + ids.map { Pending(rhId, contactId, it, at) }))
      s.delayMs
    }
    wake.trySend(Unit)
    val sent = ChatModel.controller.apiSendMessages(
      rhId, ChatType.Direct, contactId, scope = null,
      composedMessages = listOf(ComposedMessage(null, ids.max(), MsgContent.MCText("${MARKER}d=$delay"), emptyMap()))
    )
    // The signal itself is never kept
    sent?.map { it.chatItem.id }?.takeIf { it.isNotEmpty() }?.let { deleteNow(rhId, contactId, it) }
  }

  /** A "seen" signal arrived: hide it, and delete our copies up to the quoted message after the reader's delay. */
  suspend fun onSignal(rhId: Long?, cInfo: ChatInfo, item: ChatItem) {
    if (cInfo !is ChatInfo.Direct) return
    val contactId = cInfo.contact.contactId
    deleteNow(rhId, contactId, listOf(item.id))
    val upTo = item.quotedItem?.itemId ?: return
    // The reader's chosen delay; signals from older versions carry none and mean 30 seconds
    val delay = (item.content.msgContent as? MsgContent.MCText)?.text?.removePrefix(MARKER)?.removePrefix("d=")?.toLongOrNull()
      ?.coerceIn(MIN_DELAY_MS, MAX_DELAY_MS) ?: DEFAULT_DELAY_MS
    val at = System.currentTimeMillis() + delay
    mutex.withLock {
      val s = load()
      val k = key(rhId, contactId)
      val mine = s.sent[k] ?: emptyList()
      val (read, unread) = mine.partition { it <= upTo }
      if (read.isEmpty()) return
      save(s.copy(
        pending = s.pending + read.map { Pending(rhId, contactId, it, at) },
        sent = s.sent + (k to unread),
      ))
    }
    wake.trySend(Unit)
  }

  private suspend fun processDue(): Boolean {
    if (ChatModel.chatRunning.value != true) return false
    val now = System.currentTimeMillis()
    val due = mutex.withLock {
      val s = load()
      val (due, later) = s.pending.partition { it.deleteAt <= now }
      if (due.isNotEmpty()) save(s.copy(pending = later))
      due
    }
    due.groupBy { it.rhId to it.contactId }.forEach { (k, items) ->
      deleteNow(k.first, k.second, items.map { it.itemId })
    }
    return true
  }

  private suspend fun deleteNow(rhId: Long?, contactId: Long, itemIds: List<Long>) {
    val r = ChatModel.controller.sendCmd(rhId, CC.ApiDeleteChatItem(ChatType.Direct, contactId, null, itemIds, CIDeleteMode.cidmInternal), log = false)
    if (r is API.Result && r.res is CR.ChatItemsDeleted) {
      withContext(Dispatchers.Main) {
        r.res.chatItemDeletions.forEach { (deleted, to) ->
          if (to == null) ChatModel.chatsContext.removeChatItem(rhId, deleted.chatInfo, deleted.chatItem)
          else ChatModel.chatsContext.upsertChatItem(rhId, to.chatInfo, to.chatItem)
        }
      }
    }
  }
}
