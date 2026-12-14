package chat.simplex.common.views.usersettings

import SectionView
import SectionTextFooter
import chat.simplex.common.platform.ColumnWithScrollBar
import chat.simplex.common.ui.theme.DEFAULT_PADDING
import android.view.WindowManager
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.unit.dp
import chat.simplex.common.views.helpers.*
import androidx.compose.ui.platform.LocalContext
import androidx.fragment.app.FragmentActivity
import chat.simplex.common.model.ChatModel
import chat.simplex.res.*
import dev.icerock.moko.resources.compose.painterResource
import dev.icerock.moko.resources.compose.stringResource

@Composable
actual fun PrivacyDeviceSection(
  showSettingsModal: (@Composable (ChatModel) -> Unit) -> (() -> Unit),
  setPerformLA: (Boolean) -> Unit,
) {
  SectionView(stringResource(MR.strings.settings_section_title_device)) {
    ChatLockItem(showSettingsModal, setPerformLA)
    // Bravium: screen protection is always on and cannot be turned off
    if (chat.simplex.common.bravium.BraviumHooks.setSecretPhrase != null) {
      SettingsActionItem(painterResource(MR.images.ic_search), "Change secret phrase", click = {
        ModalManager.start.showModalCloseable(true) { close -> SecretPhraseView(close) }
      })
    }
  }
}

@Composable
private fun SecretPhraseView(close: () -> Unit) {
  var phrase by remember { mutableStateOf("") }
  var repeat by remember { mutableStateOf("") }
  val clean = phrase.trim().lowercase().replace(Regex("\\s+"), " ")
  val valid = clean.length >= 6 && phrase == repeat
  ColumnWithScrollBar {
    AppBarTitle("Secret phrase")
    SectionView {
      androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.padding(horizontal = DEFAULT_PADDING)) {
        androidx.compose.material.OutlinedTextField(phrase, { phrase = it }, label = { androidx.compose.material.Text("New phrase") }, singleLine = true, modifier = androidx.compose.ui.Modifier.fillMaxWidth())
        androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.height(8.dp))
        androidx.compose.material.OutlinedTextField(repeat, { repeat = it }, label = { androidx.compose.material.Text("Repeat phrase") }, singleLine = true, modifier = androidx.compose.ui.Modifier.fillMaxWidth())
      }
    }
    SectionTextFooter("Type it in the news search box to open the private side. At least 6 characters; upper/lower case and extra spaces are ignored. Pick something that looks like a normal search.")
    SectionView {
      SettingsActionItem(painterResource(MR.images.ic_check), "Save phrase", disabled = !valid, click = {
        chat.simplex.common.bravium.BraviumHooks.setSecretPhrase?.invoke(phrase)
        close()
      })
    }
  }
}
