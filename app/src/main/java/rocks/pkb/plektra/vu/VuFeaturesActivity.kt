package rocks.pkb.plektra.vu

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import rocks.pkb.plektra.LocalizedComponentActivity
import rocks.pkb.plektra.PlektraSettingsHeader
import rocks.pkb.plektra.R
import rocks.pkb.plektra.SettingsNavigationRow
import rocks.pkb.plektra.cursor.CursorSettingsActivity
import rocks.pkb.plektra.stickers.StickerSettingsActivity
import rocks.pkb.plektra.ui.theme.PlektraTheme

/** Settings → Customization → Plektra VU features: the two features of this fork, Stickers and Cursor. */
class VuFeaturesActivity : LocalizedComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            PlektraTheme(settingsWindow = true) {
                VuFeaturesScreen(onClose = { finish() })
            }
        }
    }
}

@Composable
private fun VuFeaturesScreen(onClose: () -> Unit) {
    val context = LocalContext.current
    Scaffold(topBar = { PlektraSettingsHeader(title = stringResource(R.string.vu_features_title), onBack = onClose) }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SettingsNavigationRow(
                title = stringResource(R.string.sticker_settings_title),
                description = stringResource(R.string.sticker_settings_description),
                iconPainter = painterResource(R.drawable.ic_sticker_24),
                onClick = { context.startActivity(Intent(context, StickerSettingsActivity::class.java)) },
            )
            SettingsNavigationRow(
                title = stringResource(R.string.cursor_assist_title),
                description = stringResource(R.string.cursor_settings_description),
                icon = Icons.Filled.TextFields,
                onClick = { context.startActivity(Intent(context, CursorSettingsActivity::class.java)) },
            )
        }
    }
}
