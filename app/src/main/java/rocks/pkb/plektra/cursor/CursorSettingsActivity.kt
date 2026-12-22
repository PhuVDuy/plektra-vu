package rocks.pkb.plektra.cursor

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import rocks.pkb.plektra.LocalizedComponentActivity
import rocks.pkb.plektra.PlektraSettingsHeader
import rocks.pkb.plektra.R
import rocks.pkb.plektra.ui.theme.PlektraTheme

/** Plektra VU features → Cursor: working alongside Unihertz's Cursor assistant (F1). */
class CursorSettingsActivity : LocalizedComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            PlektraTheme(settingsWindow = true) {
                CursorSettingsScreen(onClose = { finish() })
            }
        }
    }
}

@Composable
private fun CursorSettingsScreen(onClose: () -> Unit) {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(CursorAssist.enabled(context)) }
    var retone by remember { mutableStateOf(CursorAssist.retoneEnabled(context)) }
    var timeout by remember { mutableIntStateOf(CursorAssist.timeoutSeconds(context)) }
    var haptic by remember { mutableStateOf(CursorAssist.hapticEnabled(context)) }
    Scaffold(topBar = { PlektraSettingsHeader(title = stringResource(R.string.cursor_assist_title), onBack = onClose) }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Card {
                SwitchRow(stringResource(R.string.cursor_assist_enabled), enabled) { on ->
                    enabled = on
                    CursorAssist.setEnabled(context, on)
                }
                Text(stringResource(R.string.cursor_assist_hint), style = MaterialTheme.typography.bodySmall)
            }
            Card {
                SwitchRow(stringResource(R.string.cursor_retone), retone, enabled) { on ->
                    retone = on
                    CursorAssist.setRetoneEnabled(context, on)
                }
                Text(stringResource(R.string.cursor_retone_hint), style = MaterialTheme.typography.bodySmall)
            }
            Card {
                Text(stringResource(R.string.cursor_timeout), style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CursorAssist.TIMEOUTS.forEach { seconds ->
                        FilterChip(
                            selected = timeout == seconds,
                            enabled = enabled,
                            onClick = {
                                timeout = seconds
                                CursorAssist.setTimeoutSeconds(context, seconds)
                            },
                            label = { Text(stringResource(R.string.cursor_timeout_seconds, seconds)) },
                        )
                    }
                }
                Text(stringResource(R.string.cursor_timeout_hint), style = MaterialTheme.typography.bodySmall)
            }
            Card {
                SwitchRow(stringResource(R.string.cursor_assist_haptic), haptic, enabled) { on ->
                    haptic = on
                    CursorAssist.setHapticEnabled(context, on)
                }
            }
            // F0: kept to diagnose the Cursor assistant later.
            Card {
                Text(stringResource(R.string.cursor_probe_title), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.cursor_probe_hint), style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = {
                    context.startActivity(Intent(context, CursorProbeActivity::class.java))
                }) { Text(stringResource(R.string.cursor_probe_open)) }
            }
        }
    }
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Surface(shape = RoundedCornerShape(16.dp), tonalElevation = 2.dp, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { content() }
    }
}

@Composable
private fun SwitchRow(text: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).padding(end = 12.dp))
        Switch(checked = checked, enabled = enabled, onCheckedChange = onChange)
    }
}
