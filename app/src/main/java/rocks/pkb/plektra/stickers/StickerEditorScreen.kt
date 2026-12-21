package rocks.pkb.plektra.stickers

import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rocks.pkb.plektra.PlektraSettingsHeader
import rocks.pkb.plektra.R
import rocks.pkb.plektra.stickers.BackgroundRemoval.Problem
import rocks.pkb.plektra.stickers.StickerEdits.Frame
import rocks.pkb.plektra.stickers.StickerEdits.Shape

/** What the editor works on: a new photo, or stickers already in the library. */
internal sealed class EditorTarget {
    data class NewPhoto(val uri: Uri, val setId: String) : EditorTarget()
    data class Existing(val ids: List<String>) : EditorTarget()
}

private sealed class MaskState {
    object Idle : MaskState()
    data class Working(val downloading: Boolean) : MaskState()
    data class Failed(val failure: BackgroundRemoval.Failed) : MaskState()
}

/**
 * The sticker editor, one screen for a new sticker from a photo, one sticker, or several at once.
 * Nothing is lost: the sticker is computed from its source picture and [StickerEdits] (background
 * removal, colours, frame), which are kept. With several stickers, the first one is previewed and
 * only the settings changed here are applied to all of them.
 */
@Composable
internal fun StickerEditorScreen(
    target: EditorTarget,
    store: StickerStore,
    catalog: StickerCatalog,
    change: ((StickerCatalog) -> StickerCatalog) -> Unit,
    onCreateSet: (String) -> String,
    reload: () -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val newPhoto = target as? EditorTarget.NewPhoto
    val many = (target as? EditorTarget.Existing)?.ids?.let { it.size > 1 } == true

    var editingIds by remember { mutableStateOf((target as? EditorTarget.Existing)?.ids ?: emptyList()) }
    var source by remember { mutableStateOf<Bitmap?>(null) }
    var mask by remember { mutableStateOf<Bitmap?>(null) }
    var maskState by remember { mutableStateOf<MaskState>(MaskState.Idle) }
    var attempt by remember { mutableIntStateOf(0) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var baseEdits by remember { mutableStateOf(if (newPhoto != null) StickerEdits.NEW_FROM_PHOTO else StickerEdits()) }
    var edits by remember { mutableStateOf(baseEdits) }
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    var nothingVisible by remember { mutableStateOf(false) }
    var setId by remember { mutableStateOf(newPhoto?.setId ?: "") }
    var choosingSet by remember { mutableStateOf(false) }
    var tags by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    val stop = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    var pickingColorFor by remember { mutableStateOf<String?>(null) }

    BackHandler(enabled = progress == null, onBack = onClose)

    // Load the picture to work on.
    LaunchedEffect(target) {
        try {
            withContext(Dispatchers.IO) {
                when (target) {
                    is EditorTarget.NewPhoto -> source = store.decodePhoto(target.uri, StickerStore.SOURCE_MAX_SIDE)
                    is EditorTarget.Existing -> {
                        val first = store.load().sticker(target.ids.first()) ?: error("?")
                        val sticker = store.withSource(first)
                        mask = sticker.maskFile?.let { runCatching { store.loadBitmap(it) }.getOrNull() }
                        baseEdits = sticker.edits
                        edits = sticker.edits
                        source = store.loadBitmap(sticker.sourceFile!!)
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(StickerSender.TAG, "Sticker source unreadable", e)
            loadError = e.message ?: e.javaClass.simpleName
        }
    }
    // Background removal, when asked and not yet done for this picture.
    LaunchedEffect(source, edits.removeBackground, attempt) {
        val picture = source ?: return@LaunchedEffect
        if (!edits.removeBackground || mask != null) return@LaunchedEffect
        maskState = MaskState.Working(false)
        val result = withContext(Dispatchers.Default) {
            BackgroundRemover.remove(context, picture) { maskState = MaskState.Working(true) }
        }
        maskState = when (result) {
            is BackgroundRemoval.Done -> {
                mask = withContext(Dispatchers.Default) { StickerRenderer.maskFrom(result.foreground) }
                MaskState.Idle
            }
            is BackgroundRemoval.Failed -> MaskState.Failed(result)
        }
    }
    // The preview, computed again as settings change (the newest settings win).
    LaunchedEffect(source, mask) {
        val picture = source ?: return@LaunchedEffect
        val cutout = mask
        snapshotFlow { edits }.conflate().collect { current ->
            val made = withContext(Dispatchers.Default) { StickerRenderer.render(picture, cutout, current) }
            preview = made
            nothingVisible = made == null
        }
    }

    fun effective(e: StickerEdits) = if (e.removeBackground && mask == null) e.copy(removeBackground = false) else e
    val savedText = stringResource(R.string.sticker_create_saved)
    val duplicatedText = stringResource(R.string.sticker_edit_duplicated)
    val nothingChangedText = stringResource(R.string.sticker_edit_nothing_changed)
    val editedText = stringResource(R.string.sticker_edit_done)
    val bgFailedText = stringResource(R.string.sticker_edit_background_failed)
    fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()

    fun save() {
        val picture = source ?: return
        saving = true
        val chosen = effective(edits)
        scope.launch {
            try {
                when {
                    newPhoto != null -> {
                        val rendered = preview ?: return@launch
                        withContext(Dispatchers.IO) { store.saveNew(picture, mask, rendered, chosen, setId, listOf(tags)) }
                        Toast.makeText(context, savedText, Toast.LENGTH_SHORT).show()
                    }
                    !many -> {
                        withContext(Dispatchers.IO) {
                            val sticker = store.load().sticker(editingIds.first()) ?: return@withContext
                            val maskName = sticker.maskFile ?: mask?.let { store.writeMask(sticker.id, it) }
                            val rendered = StickerRenderer.render(picture, mask, chosen) ?: return@withContext
                            store.saveRendered(sticker, rendered, chosen, maskName)
                        }
                        Toast.makeText(context, savedText, Toast.LENGTH_SHORT).show()
                    }
                    else -> {
                        val fields = baseEdits.differences(edits)
                        if (fields.isEmpty()) {
                            toast(nothingChangedText)
                        } else {
                            stop.set(false)
                            val (done, failed) = editMany(store, context, editingIds, edits, fields, stop::get) { i ->
                                progress = i to editingIds.size
                            }
                            toast(editedText.format(done) + if (failed > 0) "\n" + bgFailedText.format(failed) else "")
                        }
                    }
                }
                reload()
                onClose()
            } catch (e: Exception) {
                Log.w(StickerSender.TAG, "Sticker not saved", e)
                toast(e.message ?: e.javaClass.simpleName)
                saving = false
                progress = null
                reload()
            }
        }
    }

    val title = when {
        newPhoto != null -> stringResource(R.string.sticker_create_title)
        many -> stringResource(R.string.sticker_edit_title_many, editingIds.size)
        else -> stringResource(R.string.sticker_edit_title)
    }
    Scaffold(topBar = { PlektraSettingsHeader(title = title, onBack = { if (progress == null) onClose() }) }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Preview on a checkerboard.
            Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(16.dp)), contentAlignment = Alignment.Center) {
                Checkerboard(Modifier.fillMaxSize())
                val shown = preview
                when {
                    loadError != null -> Message(stringResource(R.string.sticker_create_photo_error, loadError!!))
                    shown != null -> Image(
                        bitmap = shown.asImageBitmap(),
                        contentDescription = stringResource(R.string.sticker_create_preview),
                        modifier = Modifier.fillMaxSize().padding(12.dp),
                    )
                    nothingVisible -> Message(stringResource(R.string.sticker_create_no_subject))
                    else -> CircularProgressIndicator()
                }
                val state = maskState
                if (edits.removeBackground && state is MaskState.Working) {
                    Column(
                        Modifier.clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.85f)).padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        CircularProgressIndicator()
                        Spacer(Modifier.height(8.dp))
                        Text(
                            stringResource(if (state.downloading) R.string.sticker_create_downloading else R.string.sticker_create_working),
                            color = Color.Black,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
            if (many) Text(stringResource(R.string.sticker_edit_many_hint, editingIds.size), style = MaterialTheme.typography.bodySmall)

            // 1. Background removal.
            SwitchRow(stringResource(R.string.sticker_edit_remove_background), edits.removeBackground) {
                edits = edits.copy(removeBackground = it)
            }
            val failed = maskState as? MaskState.Failed
            if (edits.removeBackground && failed != null) {
                Text(problemText(failed.failure), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = { maskState = MaskState.Idle; attempt++ }) { Text(stringResource(R.string.sticker_create_retry)) }
            }
            if (edits.removeBackground) {
                Text(stringResource(R.string.sticker_create_on_device), style = MaterialTheme.typography.bodySmall)
            }
            HorizontalDivider()

            // 2. Colour.
            SwitchRow(stringResource(R.string.sticker_edit_grayscale), edits.grayscale) { edits = edits.copy(grayscale = it) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.sticker_edit_hue), Modifier.weight(1f))
                Text(if (edits.hue > 0) "+${edits.hue}°" else "${edits.hue}°")
                TextButton(onClick = { edits = edits.copy(hue = 0) }, enabled = edits.hue != 0) { Text("0°") }
            }
            Slider(
                value = edits.hue.toFloat(),
                onValueChange = { edits = edits.copy(hue = it.roundToInt()) },
                valueRange = -180f..180f,
                enabled = !edits.grayscale,
            )
            HorizontalDivider()

            // 3. Frame.
            Text(stringResource(R.string.sticker_edit_frame), style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(
                    Frame.NONE to R.string.sticker_edit_frame_none,
                    Frame.OUTLINE to R.string.sticker_edit_frame_outline,
                    Frame.BACKGROUND to R.string.sticker_edit_frame_background,
                    Frame.OUTLINE_AND_BACKGROUND to R.string.sticker_edit_frame_both,
                ).forEach { (frame, label) ->
                    FilterChip(
                        selected = edits.frame == frame,
                        onClick = { edits = edits.copy(frame = frame) },
                        label = { Text(stringResource(label)) },
                    )
                }
            }
            if (edits.frame.outline) {
                ColorRow(stringResource(R.string.sticker_edit_outline_color), edits.outlineColor) { pickingColorFor = OUTLINE }
                LabelledSlider(
                    stringResource(R.string.sticker_edit_outline_width), edits.outlineWidth,
                    StickerEdits.MIN_OUTLINE..StickerEdits.MAX_OUTLINE,
                ) { edits = edits.copy(outlineWidth = it) }
            }
            if (edits.frame.background) {
                ColorRow(stringResource(R.string.sticker_edit_background_color), edits.backgroundColor) { pickingColorFor = BACKGROUND }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = edits.backgroundShape == Shape.ROUNDED,
                        onClick = { edits = edits.copy(backgroundShape = Shape.ROUNDED) },
                        label = { Text(stringResource(R.string.sticker_edit_shape_rounded)) },
                    )
                    FilterChip(
                        selected = edits.backgroundShape == Shape.CIRCLE,
                        onClick = { edits = edits.copy(backgroundShape = Shape.CIRCLE) },
                        label = { Text(stringResource(R.string.sticker_edit_shape_circle)) },
                    )
                }
                LabelledSlider(stringResource(R.string.sticker_edit_padding), edits.backgroundPadding, 0..StickerEdits.MAX_PADDING) {
                    edits = edits.copy(backgroundPadding = it)
                }
            }
            HorizontalDivider()

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { edits = StickerEdits() }, enabled = edits != StickerEdits()) {
                    Text(stringResource(R.string.sticker_edit_reset))
                }
                if (target is EditorTarget.Existing && !many) {
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                val original = store.load().sticker(editingIds.first()) ?: return@launch
                                val copy = withContext(Dispatchers.IO) { store.duplicate(original) }
                                editingIds = listOf(copy.id)
                                reload()
                                toast(duplicatedText)
                            }
                        },
                        enabled = source != null && !saving,
                    ) { Text(stringResource(R.string.sticker_edit_duplicate)) }
                }
            }
            if (newPhoto != null) {
                TextButton(onClick = { choosingSet = true }) {
                    Text(stringResource(R.string.sticker_move_to_set, setLabel(catalog.set(setId))))
                }
                OutlinedTextField(
                    value = tags,
                    onValueChange = { tags = it },
                    label = { Text(stringResource(R.string.sticker_tags)) },
                    placeholder = { Text(stringResource(R.string.sticker_tags_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 24.dp)) {
                OutlinedButton(onClick = onClose, modifier = Modifier.weight(1f), enabled = !saving) {
                    Text(stringResource(android.R.string.cancel))
                }
                Button(
                    onClick = ::save,
                    enabled = preview != null && !saving && maskState !is MaskState.Working,
                    modifier = Modifier.weight(1f),
                ) { Text(stringResource(R.string.sticker_create_save)) }
            }
        }
    }

    progress?.let { (done, total) ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.sticker_edit_progress, done, total)) },
            text = { LinearProgressIndicator(progress = { done.toFloat() / total }, modifier = Modifier.fillMaxWidth()) },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { stop.set(true) }) { Text(stringResource(android.R.string.cancel)) } },
        )
    }
    if (choosingSet) {
        ChooseSetDialog(
            catalog = catalog,
            initialSetId = setId,
            count = 1,
            onCreateSet = onCreateSet,
            onConfirm = { chosen -> setId = chosen; choosingSet = false },
            onDismiss = { choosingSet = false },
        )
    }
    pickingColorFor?.let { which ->
        ColorPickerDialog(
            initial = if (which == OUTLINE) edits.outlineColor else edits.backgroundColor,
            recent = catalog.recentColors,
            onPick = { color ->
                pickingColorFor = null
                change { it.rememberColor(color) }
                edits = if (which == OUTLINE) edits.copy(outlineColor = color) else edits.copy(backgroundColor = color)
            },
            onDismiss = { pickingColorFor = null },
        )
    }
}

private const val OUTLINE = "outline"
private const val BACKGROUND = "background"

/**
 * Applies the changed [fields] of [panel] to each sticker in [ids], one after the other; GIFs
 * are skipped. Stops between stickers once [stopped]: those done keep their result. Returns how
 * many were edited and how many could not have their background removed.
 */
private suspend fun editMany(
    store: StickerStore,
    context: android.content.Context,
    ids: List<String>,
    panel: StickerEdits,
    fields: Set<StickerEdits.Field>,
    stopped: () -> Boolean,
    onProgress: (Int) -> Unit,
): Pair<Int, Int> = withContext(Dispatchers.Default) {
    var done = 0
    var backgroundFailed = 0
    withContext(Dispatchers.Main) { onProgress(0) }
    for ((index, id) in ids.withIndex()) {
        if (stopped()) break
        val stored = store.load().sticker(id)
        if (stored != null && !stored.animated) {
            val sticker = store.withSource(stored)
            var wanted = sticker.edits.withFields(panel, fields)
            val picture = store.loadBitmap(sticker.sourceFile!!)
            var maskName = sticker.maskFile
            var cutout = maskName?.let { runCatching { store.loadBitmap(it) }.getOrNull() }
            if (wanted.removeBackground && cutout == null) {
                when (val result = BackgroundRemover.remove(context, picture) {}) {
                    is BackgroundRemoval.Done -> {
                        maskName = store.writeMask(sticker.id, result.foreground)
                        cutout = StickerRenderer.maskFrom(result.foreground)
                    }
                    is BackgroundRemoval.Failed -> {
                        wanted = wanted.copy(removeBackground = false)
                        backgroundFailed++
                    }
                }
            }
            if (stopped()) break
            StickerRenderer.render(picture, cutout, wanted)?.let { rendered ->
                store.saveRendered(sticker, rendered, wanted, maskName)
                done++
            }
        }
        withContext(Dispatchers.Main) { onProgress(index + 1) }
    }
    done to backgroundFailed
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun LabelledSlider(label: String, value: Int, range: IntRange, onChange: (Int) -> Unit) {
    Column {
        Row {
            Text(label, Modifier.weight(1f))
            Text("$value px")
        }
        Slider(
            value = value.toFloat(),
            onValueChange = { onChange(it.roundToInt()) },
            valueRange = range.first.toFloat()..range.last.toFloat(),
        )
    }
}

@Composable
private fun ColorRow(label: String, color: Int, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f))
        Swatch(color, selected = false, size = 32)
    }
}

@Composable
internal fun Swatch(color: Int, selected: Boolean, size: Int = 36, onClick: (() -> Unit)? = null) {
    val outline = MaterialTheme.colorScheme.outline
    Box(
        Modifier.size(size.dp).clip(CircleShape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .background(Color(color))
            .border(if (selected) 3.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else outline, CircleShape)
    )
}

@Composable
private fun problemText(failure: BackgroundRemoval.Failed): String = when (failure.problem) {
    Problem.NOT_IN_THIS_BUILD -> stringResource(R.string.sticker_create_problem_build)
    Problem.NO_PLAY_SERVICES -> stringResource(R.string.sticker_create_problem_play_services)
    Problem.MODEL_NOT_DOWNLOADED -> stringResource(R.string.sticker_create_problem_model)
    Problem.NO_SUBJECT -> stringResource(R.string.sticker_create_no_subject)
    Problem.ERROR -> stringResource(R.string.sticker_create_problem_error, failure.detail ?: "?")
}

@Composable
private fun Message(text: String) {
    Text(text, color = Color.Black, textAlign = TextAlign.Center, modifier = Modifier.padding(24.dp))
}

@Composable
private fun setLabel(set: StickerSet?): String = when {
    set == null -> ""
    set.id == StickerCatalog.UNSORTED_SET_ID -> stringResource(R.string.sticker_set_unsorted)
    else -> set.name
}

/** Light grey and white squares, the usual way to show transparency. */
@Composable
private fun Checkerboard(modifier: Modifier) {
    Canvas(modifier) {
        val cell = 12.dp.toPx()
        drawRect(Color.White)
        val columns = (size.width / cell).toInt() + 1
        val rows = (size.height / cell).toInt() + 1
        for (row in 0 until rows) {
            for (column in 0 until columns) {
                if ((row + column) % 2 == 0) drawRect(Color(0xFFDDDDDD), Offset(column * cell, row * cell), Size(cell, cell))
            }
        }
    }
}
