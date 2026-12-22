package rocks.pkb.plektra.stickers

import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.stringResource
import rocks.pkb.plektra.R
import rocks.pkb.plektra.backup.RestoreManager

/** A restore whose backup and phone both have stickers waits for the user's choice. */
internal data class StickerRestoreChoice(
    val uri: Uri,
    val deviceChange: RestoreManager.DeviceChange?,
    val backupCount: Int,
    val localCount: Int,
)

/** Plektra VU, batch D: merge the backup's stickers into the phone's, or replace them. */
@Composable
internal fun StickerRestoreChoiceDialog(
    choice: StickerRestoreChoice,
    onChoose: (StickerBackup.Mode) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.sticker_restore_title)) },
        text = { Text(stringResource(R.string.sticker_restore_message, choice.backupCount, choice.localCount)) },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End) {
                TextButton(onClick = { onChoose(StickerBackup.Mode.MERGE) }) {
                    Text(stringResource(R.string.sticker_restore_merge))
                }
                TextButton(onClick = { onChoose(StickerBackup.Mode.REPLACE) }) {
                    Text(stringResource(R.string.sticker_restore_replace))
                }
                TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) }
            }
        },
    )
}
