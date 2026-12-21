package rocks.pkb.plektra.stickers

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import rocks.pkb.plektra.R

/**
 * Plektra VU (items 7e + 7g): how stickers go to apps that flatten transparency (Messenger):
 * the size of transparent ones, the frame around full-colour ones, and which apps.
 */
@Composable
internal fun MessengerCard(
    catalog: StickerCatalog,
    store: StickerStore,
    change: ((StickerCatalog) -> StickerCatalog) -> Unit,
) {
    val context = LocalContext.current
    Surface(shape = RoundedCornerShape(16.dp), tonalElevation = 2.dp, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.sticker_messenger_title), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.sticker_messenger_hint), style = MaterialTheme.typography.bodySmall)

            // Size of transparent stickers: a slider in steps of 5 %, saved when let go.
            var scale by remember(catalog.messengerScale) { mutableFloatStateOf(catalog.messengerScale.toFloat()) }
            Text(
                stringResource(R.string.sticker_messenger_scale, MessengerPrep.scaleOf(scale.toInt())),
                style = MaterialTheme.typography.bodyMedium,
            )
            Slider(
                value = scale,
                onValueChange = { scale = it },
                onValueChangeFinished = { change { it.withMessengerScale(scale.toInt()) } },
                valueRange = MessengerPrep.SCALE_MIN.toFloat()..MessengerPrep.SCALE_MAX.toFloat(),
                steps = (MessengerPrep.SCALE_MAX - MessengerPrep.SCALE_MIN) / MessengerPrep.SCALE_STEP - 1,
            )

            // Frame for stickers with too many colours.
            Text(stringResource(R.string.sticker_messenger_frame), style = MaterialTheme.typography.bodyMedium)
            val spec = catalog.frameSpec
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.horizontalScroll(rememberScrollState()),
            ) {
                StickerFrames.Style.entries.forEach { style ->
                    FilterChip(
                        selected = spec.style == style,
                        onClick = { change { it.withFrameStyle(style) } },
                        label = { Text(stringResource(frameName(style))) },
                    )
                }
            }
            FramePreview(catalog, store, spec)
            FrameColours(catalog, spec, change)

            // Which apps get this treatment.
            Text(stringResource(R.string.sticker_messenger_apps), style = MaterialTheme.typography.bodyMedium)
            val apps = remember(catalog.sentApps, catalog.limitedApps) {
                (listOf(StickerCatalog.MESSENGER_PACKAGE) + catalog.limitedApps + catalog.sentApps).distinct()
            }
            apps.forEach { packageName ->
                val label = remember(packageName) {
                    runCatching {
                        val pm = context.packageManager
                        pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
                    }.getOrDefault(packageName)
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = catalog.isLimited(packageName),
                        onCheckedChange = { on -> change { it.withLimited(packageName, on) } },
                    )
                }
            }
        }
    }
}

internal fun frameName(style: StickerFrames.Style): Int = when (style) {
    StickerFrames.Style.AIRMAIL -> R.string.sticker_frame_airmail
    StickerFrames.Style.LACE -> R.string.sticker_frame_lace
    StickerFrames.Style.DOTS -> R.string.sticker_frame_dots
    StickerFrames.Style.DOUBLE -> R.string.sticker_frame_double
    StickerFrames.Style.POLAROID -> R.string.sticker_frame_polaroid
}

/** The chosen frame around the first still sticker in the library, on Messenger's white. */
@Composable
private fun FramePreview(catalog: StickerCatalog, store: StickerStore, spec: StickerFrames.Spec) {
    val sample = catalog.stickers.firstOrNull { !it.animated } ?: catalog.stickers.firstOrNull()
    val preview by produceState<Bitmap?>(null, spec, sample?.pngFile) {
        value = withContext(Dispatchers.Default) {
            val subject = sample?.let { BitmapFactory.decodeFile(store.file(it.pngFile).path) }
                ?: Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
            StickerFrames.render(subject, spec, 256).also { subject.recycle() }
        }
    }
    Box(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.clip(RoundedCornerShape(12.dp)).background(Color.White).padding(12.dp)) {
            preview?.let { Image(it.asImageBitmap(), null, Modifier.size(140.dp)) }
                ?: Box(Modifier.size(140.dp))
        }
    }
}

/** Background, line and (for the airmail frame) second line colours, with a reset. */
@Composable
private fun FrameColours(catalog: StickerCatalog, spec: StickerFrames.Spec, change: ((StickerCatalog) -> StickerCatalog) -> Unit) {
    var picking by remember { mutableStateOf<String?>(null) }
    val slots = buildList {
        add(Triple("background", R.string.sticker_frame_background, spec.backgroundColor))
        add(Triple("line", R.string.sticker_frame_line, spec.lineColor))
        if (spec.style.line2 != null) add(Triple("line2", R.string.sticker_frame_line2, spec.line2Color))
    }
    Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.horizontalScroll(rememberScrollState()),
    ) {
        slots.forEach { (slot, label, colour) ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { picking = slot }.padding(4.dp),
            ) {
                Box(
                    Modifier.size(24.dp).clip(CircleShape).background(Color(colour))
                        .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
                )
                Text(stringResource(label), style = MaterialTheme.typography.bodySmall)
            }
        }
        TextButton(onClick = {
            change { it.copy(frameBackground = null, frameLine = null, frameLine2 = null) }
        }) { Text(stringResource(R.string.sticker_frame_reset)) }
    }
    picking?.let { slot ->
        val initial = slots.first { it.first == slot }.third
        ColorPickerDialog(
            initial = initial,
            recent = catalog.recentColors,
            onPick = { colour ->
                change {
                    when (slot) {
                        "background" -> it.copy(frameBackground = colour)
                        "line" -> it.copy(frameLine = colour)
                        else -> it.copy(frameLine2 = colour)
                    }.rememberColor(colour)
                }
                picking = null
            },
            onDismiss = { picking = null },
        )
    }
}

/** What a sticker becomes in Messenger, in one line; null while it is being worked out. */
internal data class MessengerOutcome(val kind: MessengerPrep.Kind, val colours: Int, val bytes: Long)

@Composable
internal fun messengerOutcomeText(outcome: MessengerOutcome?, spec: StickerFrames.Spec): String = when {
    outcome == null -> stringResource(R.string.sticker_messenger_result_working)
    outcome.kind == MessengerPrep.Kind.TRANSPARENT -> stringResource(
        R.string.sticker_messenger_result_transparent, outcome.colours, MessengerPrep.kb(outcome.bytes.toInt()),
    )
    else -> stringResource(R.string.sticker_messenger_result_framed, stringResource(frameName(spec.style)))
}

/** Automatic · Always transparent · Always framed, for one sticker. */
@Composable
internal fun MessengerModeChooser(current: MessengerPrep.Mode, onChange: (MessengerPrep.Mode) -> Unit) {
    Text(stringResource(R.string.sticker_messenger_mode), style = MaterialTheme.typography.bodyMedium)
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.horizontalScroll(rememberScrollState()),
    ) {
        listOf(
            MessengerPrep.Mode.AUTO to R.string.sticker_messenger_mode_auto,
            MessengerPrep.Mode.TRANSPARENT to R.string.sticker_messenger_mode_transparent,
            MessengerPrep.Mode.FRAME to R.string.sticker_messenger_mode_frame,
        ).forEach { (mode, label) ->
            FilterChip(selected = current == mode, onClick = { onChange(mode) }, label = { Text(stringResource(label)) })
        }
    }
}

