package rocks.pkb.plektra.stickers

import android.graphics.Color as AndroidColor
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import rocks.pkb.plektra.R

/** Colours offered first in the picker. */
private val PRESETS = listOf(
    0xFFFFFFFF, 0xFF000000, 0xFF9E9E9E, 0xFFE53935, 0xFFFB8C00, 0xFFFDD835,
    0xFF43A047, 0xFF00ACC1, 0xFF1E88E5, 0xFF5E35B1, 0xFFD81B60, 0xFF6D4C41,
).map { it.toInt() }

/**
 * Picks a colour: the preset palette, the colours used lately, or any colour with hue,
 * saturation and brightness sliders or a hex code.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ColorPickerDialog(initial: Int, recent: List<Int>, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    var color by remember { mutableStateOf(initial or 0xFF000000.toInt()) }
    val hsv = remember(color) { FloatArray(3).also { AndroidColor.colorToHSV(color, it) } }
    var hue by remember { mutableStateOf(hsv[0]) }
    var saturation by remember { mutableStateOf(hsv[1]) }
    var value by remember { mutableStateOf(hsv[2]) }
    var hex by remember { mutableStateOf(hexOf(color)) }

    fun choose(picked: Int) {
        color = picked or 0xFF000000.toInt()
        val parts = FloatArray(3).also { AndroidColor.colorToHSV(color, it) }
        hue = parts[0]; saturation = parts[1]; value = parts[2]
        hex = hexOf(color)
    }
    fun fromSliders() {
        color = AndroidColor.HSVToColor(floatArrayOf(hue, saturation, value))
        hex = hexOf(color)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.sticker_color_title)) },
        confirmButton = { TextButton(onClick = { onPick(color) }) { Text(stringResource(android.R.string.ok)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Swatch(color, selected = false, size = 44)
                    Spacer(Modifier.width(12.dp))
                    Text(hexOf(color), style = MaterialTheme.typography.titleMedium)
                }
                Text(stringResource(R.string.sticker_color_presets), style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PRESETS.forEach { preset -> Swatch(preset, selected = preset == color) { choose(preset) } }
                }
                if (recent.isNotEmpty()) {
                    Text(stringResource(R.string.sticker_color_recent), style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        recent.forEach { used -> Swatch(used, selected = used == color) { choose(used) } }
                    }
                }
                Text(stringResource(R.string.sticker_color_custom), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.sticker_color_hue), style = MaterialTheme.typography.bodySmall)
                Slider(value = hue, onValueChange = { hue = it; fromSliders() }, valueRange = 0f..360f)
                Text(stringResource(R.string.sticker_color_saturation), style = MaterialTheme.typography.bodySmall)
                Slider(value = saturation, onValueChange = { saturation = it; fromSliders() })
                Text(stringResource(R.string.sticker_color_value), style = MaterialTheme.typography.bodySmall)
                Slider(value = value, onValueChange = { value = it; fromSliders() })
                OutlinedTextField(
                    value = hex,
                    onValueChange = { typed ->
                        hex = typed
                        parseHex(typed)?.let { parsed ->
                            color = parsed
                            val parts = FloatArray(3).also { AndroidColor.colorToHSV(parsed, it) }
                            hue = parts[0]; saturation = parts[1]; value = parts[2]
                        }
                    },
                    label = { Text(stringResource(R.string.sticker_color_hex)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
    )
}

private fun hexOf(color: Int): String = "#%06X".format(color and 0xFFFFFF)

/** "#RRGGBB" or "RRGGBB" as an opaque colour, or null. */
internal fun parseHex(text: String): Int? {
    val digits = text.trim().removePrefix("#")
    if (digits.length != 6) return null
    return digits.toIntOrNull(16)?.let { it or 0xFF000000.toInt() }
}
