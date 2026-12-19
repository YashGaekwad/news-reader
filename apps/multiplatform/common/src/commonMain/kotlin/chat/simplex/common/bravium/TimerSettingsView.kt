package chat.simplex.common.bravium

import SectionItemView
import SectionTextFooter
import SectionView
import androidx.compose.foundation.layout.*
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import chat.simplex.common.platform.ColumnWithScrollBar
import chat.simplex.common.ui.theme.DEFAULT_PADDING
import chat.simplex.common.views.helpers.AppBarTitle
import kotlinx.coroutines.launch

private val presets: List<Pair<String, Long>> = listOf(
  "30 seconds" to 30_000L,
  "1 minute" to 60_000L,
  "2 minutes" to 2 * 60_000L,
  "5 minutes" to 5 * 60_000L,
  "10 minutes" to 10 * 60_000L,
  "30 minutes" to 30 * 60_000L,
  "1 hour" to 60 * 60_000L,
  "3 hours" to 3 * 60 * 60_000L,
  "6 hours" to 6 * 60 * 60_000L,
  "12 hours" to 12 * 60 * 60_000L,
)

private enum class TimeUnitChoice(val label: String, val ms: Long) { Seconds("sec", 1_000L), Minutes("min", 60_000L), Hours("hours", 3_600_000L) }

fun formatDelay(ms: Long): String {
  presets.firstOrNull { it.second == ms }?.let { return it.first }
  return when {
    ms % 3_600_000L == 0L -> "${ms / 3_600_000L} hours"
    ms % 60_000L == 0L -> "${ms / 60_000L} minutes"
    else -> "${ms / 1000} seconds"
  }
}

/** Hidden screen (3 taps on App version): how long after reading a message it disappears from both phones. */
@Composable
fun TimerSettingsView(close: () -> Unit) {
  val scope = rememberCoroutineScope()
  var current by remember { mutableStateOf<Long?>(null) }
  LaunchedEffect(Unit) { current = SeenSync.delayMs() }
  var amount by remember { mutableStateOf("") }
  var unit by remember { mutableStateOf(TimeUnitChoice.Minutes) }

  fun choose(ms: Long) {
    scope.launch {
      SeenSync.setDelayMs(ms)
      current = SeenSync.delayMs()
    }
  }

  ColumnWithScrollBar {
    AppBarTitle("Message timer")
    SectionView("DELETE AFTER READING") {
      presets.forEach { (label, ms) ->
        SectionItemView({ choose(ms) }) {
          Text(label, Modifier.weight(1f))
          if (current == ms) Text("✓", color = MaterialTheme.colors.primary)
        }
      }
    }
    SectionTextFooter(
      "Current: ${current?.let { formatDelay(it) } ?: "…"}. Messages you read are deleted from both phones this long after you open them. " +
          "The other person's choice applies to the messages they read."
    )
    SectionView("CUSTOM") {
      Row(Modifier.padding(horizontal = DEFAULT_PADDING, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
          amount, { v -> amount = v.filter { it.isDigit() }.take(4) },
          label = { Text("Amount") }, singleLine = true,
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
          modifier = Modifier.width(120.dp),
        )
        Spacer(Modifier.width(12.dp))
        TimeUnitChoice.values().forEach { u ->
          val sel = u == unit
          TextButton(onClick = { unit = u }) {
            Text(u.label, color = if (sel) MaterialTheme.colors.primary else MaterialTheme.colors.secondary)
          }
        }
      }
      val customMs = amount.toLongOrNull()?.let { it * unit.ms }
      val valid = customMs != null && customMs in SeenSync.MIN_DELAY_MS..SeenSync.MAX_DELAY_MS
      SectionItemView({ if (valid) choose(customMs!!) }, disabled = !valid) {
        Text(if (valid) "Use ${formatDelay(customMs!!)}" else "Use custom time", color = if (valid) MaterialTheme.colors.primary else MaterialTheme.colors.secondary)
      }
    }
    SectionTextFooter("From 10 seconds to 12 hours.")
  }
}
