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
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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

/** What the editor works on: a new picture, or stickers already in the library. */
internal sealed class EditorTarget {
    /** A new sticker from a photo ("Make a sticker": background removed, border) or a picture ("Add"). */
    data class NewPhoto(val uri: Uri, val setId: String, val initialEdits: StickerEdits = StickerEdits.NEW_FROM_PHOTO) : EditorTarget()
    data class Existing(val ids: List<String>) : EditorTarget()
    /**
     * Several new pictures (item 6): the same settings, set and tags for all; previewed one by
     * one. [gifs] only go into the set with the tags, without effects.
     */
    data class NewPhotos(
        val uris: List<Uri>,
        val gifs: List<Uri>,
        val setId: String,
        val initialEdits: StickerEdits = StickerEdits.NEW_FROM_PHOTO,
    ) : EditorTarget()
}

private sealed class MaskState {
    object Idle : MaskState()
    data class Working(val downloading: Boolean) : MaskState()
    data class Failed(val failure: BackgroundRemoval.Failed) : MaskState()
}

private enum class EditorTab(val label: Int) {
    BACKGROUND(R.string.sticker_edit_tab_background),
    COLOR(R.string.sticker_edit_tab_color),
    FRAME(R.string.sticker_edit_tab_frame),
}

/**
 * The sticker editor, one screen for a new sticker, one sticker, or several at once. Nothing is
 * lost: the sticker is computed from its source picture, its background mask (automatic, then
 * painted by hand if wanted) and [StickerEdits], which are all kept. With several stickers, the
 * first one is previewed and only the settings changed here are applied to all of them.
 *
 * Laid out to fit one screen without scrolling to Save, also on the square Titan 2: preview and
 * tabbed settings side by side (or stacked on tall screens), with Save in a fixed bottom bar.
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
    val newPhotos = target as? EditorTarget.NewPhotos
    val creating = newPhoto != null || newPhotos != null
    val many = (target as? EditorTarget.Existing)?.ids?.let { it.size > 1 } == true
    // Item 6: the picture previewed among several new ones, and the masks made for them so far.
    var photoIndex by remember { mutableIntStateOf(0) }
    val photoMasks = remember { HashMap<Int, Bitmap>() }

    var editingIds by remember { mutableStateOf((target as? EditorTarget.Existing)?.ids ?: emptyList()) }
    var source by remember { mutableStateOf<Bitmap?>(null) }
    var mask by remember { mutableStateOf<Bitmap?>(null) }
    var maskChanged by remember { mutableStateOf(false) }
    var maskState by remember { mutableStateOf<MaskState>(MaskState.Idle) }
    var attempt by remember { mutableIntStateOf(0) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var baseEdits by remember { mutableStateOf(newPhoto?.initialEdits ?: newPhotos?.initialEdits ?: StickerEdits()) }
    var edits by remember { mutableStateOf(baseEdits) }
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    var nothingVisible by remember { mutableStateOf(false) }
    var setId by remember { mutableStateOf(newPhoto?.setId ?: newPhotos?.setId ?: "") }
    var choosingSet by remember { mutableStateOf(false) }
    var tags by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    val stop = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    var pickingColorFor by remember { mutableStateOf<String?>(null) }
    var tab by remember { mutableStateOf(EditorTab.BACKGROUND) }
    var painting by remember { mutableStateOf(false) }

    // Load the picture to work on.
    LaunchedEffect(target, photoIndex) {
        try {
            withContext(Dispatchers.IO) {
                when (target) {
                    is EditorTarget.NewPhoto -> source = store.decodePhoto(target.uri, StickerStore.SOURCE_MAX_SIDE)
                    is EditorTarget.NewPhotos -> {
                        val index = photoIndex
                        val picture = store.decodePhoto(target.uris[index], StickerStore.SOURCE_MAX_SIDE)
                        withContext(Dispatchers.Main) {
                            if (index != photoIndex) return@withContext
                            mask = photoMasks[index]
                            maskState = MaskState.Idle
                            loadError = null
                            source = picture
                        }
                    }
                    is EditorTarget.Existing -> {
                        val first = store.load().sticker(target.ids.first()) ?: error("?")
                        val sticker = store.withSource(first)
                        mask = sticker.maskFile?.let { runCatching { store.loadBitmap(it) }.getOrNull() }
                        baseEdits = sticker.edits.normalized()
                        edits = baseEdits
                        source = store.loadBitmap(sticker.sourceFile!!)
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(StickerSender.TAG, "Sticker source unreadable", e)
            loadError = e.message ?: e.javaClass.simpleName
        }
    }
    // Automatic background removal, when asked and there is no mask yet.
    LaunchedEffect(source, edits.removeBackground, attempt, mask == null) {
        val picture = source ?: return@LaunchedEffect
        if (!edits.removeBackground || mask != null) return@LaunchedEffect
        val index = photoIndex
        maskState = MaskState.Working(false)
        val result = withContext(Dispatchers.Default) {
            BackgroundRemover.remove(context, picture) { maskState = MaskState.Working(true) }
        }
        maskState = when (result) {
            is BackgroundRemoval.Done -> {
                val made = withContext(Dispatchers.Default) { StickerRenderer.maskFrom(result.foreground) }
                if (newPhotos != null) photoMasks[index] = made
                mask = made
                maskChanged = true
                MaskState.Idle
            }
            is BackgroundRemoval.Failed -> MaskState.Failed(result)
        }
    }
    // Plektra VU (7g): what the preview would become in Messenger, worked out after a pause.
    var messengerOutcome by remember { mutableStateOf<MessengerOutcome?>(null) }
    val messengerMode = (target as? EditorTarget.Existing)?.ids?.singleOrNull()
        ?.let { MessengerPrep.Mode.fromId(catalog.sticker(it)?.messengerMode) } ?: MessengerPrep.Mode.AUTO
    LaunchedEffect(preview, messengerMode, catalog.messengerScale, catalog.frameSpec) {
        val shown = preview ?: return@LaunchedEffect
        messengerOutcome = null
        kotlinx.coroutines.delay(500)
        messengerOutcome = withContext(Dispatchers.Default) {
            runCatching {
                val result = MessengerPrep.prepare(shown, messengerMode, catalog.messengerScale, catalog.frameSpec)
                MessengerOutcome(result.kind, result.colours, result.bytes.size.toLong())
            }.getOrNull()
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
    val addedManyText = stringResource(R.string.sticker_import_done)

    /** "Nhập nhanh": every picture as it is, into the set with the tags. */
    fun quickImport(photos: EditorTarget.NewPhotos) {
        saving = true
        stop.set(false)
        scope.launch {
            val (added, _) = createMany(
                store, context, photos, chosenAll = StickerEdits(), setId = setId, tags = tags,
                masks = photoMasks, quick = true, stopped = stop::get,
            ) { i -> progress = i to photos.uris.size + photos.gifs.size }
            toast(addedManyText.format(added))
            reload()
            onClose()
        }
    }

    fun save() {
        val picture = source ?: return
        saving = true
        val chosen = effective(edits)
        scope.launch {
            try {
                when {
                    newPhotos != null -> {
                        stop.set(false)
                        change { it.copy(lastBatchEdits = edits.normalized()) } // V2: remembered for next time
                        val (added, failed) = createMany(
                            store, context, newPhotos, chosenAll = edits, setId = setId, tags = tags,
                            masks = photoMasks, quick = false, stopped = stop::get,
                        ) { i -> progress = i to newPhotos.uris.size + newPhotos.gifs.size }
                        toast(addedManyText.format(added) + if (failed > 0) "\n" + bgFailedText.format(failed) else "")
                    }
                    newPhoto != null -> {
                        val rendered = withContext(Dispatchers.Default) { StickerRenderer.render(picture, mask, chosen) }
                            ?: error(context.getString(R.string.sticker_create_no_subject))
                        withContext(Dispatchers.IO) {
                            store.saveNew(picture, mask.takeIf { chosen.removeBackground }, rendered, chosen, setId, listOf(tags))
                        }
                        Toast.makeText(context, savedText, Toast.LENGTH_SHORT).show()
                    }
                    !many -> {
                        withContext(Dispatchers.IO) {
                            val sticker = store.load().sticker(editingIds.first()) ?: return@withContext
                            val cutout = mask
                            val maskName = when {
                                maskChanged && cutout == null -> { sticker.maskFile?.let { store.file(it).delete() }; null }
                                maskChanged || sticker.maskFile == null -> cutout?.let { store.writeMask(sticker.id, it) }
                                else -> sticker.maskFile
                            }
                            val rendered = StickerRenderer.render(picture, cutout, chosen)
                                ?: error(context.getString(R.string.sticker_create_no_subject))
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
    fun reset() {
        edits = StickerEdits()
        if (!many) {
            // Back to the original picture: the hand-painted mask goes too.
            if (mask != null) { mask = null; maskChanged = true }
            if (newPhotos != null) photoMasks.remove(photoIndex)
            maskState = MaskState.Idle
        }
    }

    // Painting the mask by hand: a screen of its own, back here when done.
    val picture = source
    if (painting && picture != null) {
        StickerMaskPainter(
            source = picture,
            initialMask = StickerRenderer.maskBytes(mask.takeIf { edits.removeBackground }, picture.width, picture.height),
            onDone = { bytes ->
                mask = StickerRenderer.maskFromBytes(bytes, picture.width, picture.height)
                if (newPhotos != null) mask?.let { photoMasks[photoIndex] = it }
                maskChanged = true
                maskState = MaskState.Idle
                edits = edits.copy(removeBackground = true)
                painting = false
            },
            onCancel = { painting = false },
        )
        return
    }
    BackHandler(enabled = progress == null, onBack = onClose)

    val canPaint = !many && picture != null && maskState !is MaskState.Working
    val title = when {
        newPhotos != null -> stringResource(R.string.sticker_create_title_many, newPhotos.uris.size + newPhotos.gifs.size)
        newPhoto != null -> stringResource(R.string.sticker_create_title)
        many -> stringResource(R.string.sticker_edit_title_many, editingIds.size)
        else -> stringResource(R.string.sticker_edit_title)
    }
    Scaffold(
        topBar = {
            PlektraSettingsHeader(
                title = title,
                onBack = { if (progress == null) onClose() },
                actions = {
                    IconButton(onClick = ::reset, enabled = edits != StickerEdits() || (!many && mask != null)) {
                        Icon(Icons.Filled.RestartAlt, stringResource(R.string.sticker_edit_reset))
                    }
                    if (newPhotos != null) {
                        TextButton(onClick = { quickImport(newPhotos) }, enabled = !saving) {
                            Text(stringResource(R.string.sticker_quick_import))
                        }
                    }
                    if (target is EditorTarget.Existing && !many) {
                        IconButton(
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
                        ) { Icon(Icons.Filled.ContentCopy, stringResource(R.string.sticker_edit_duplicate)) }
                    }
                },
            )
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (creating) {
                        OutlinedButton(
                            onClick = { choosingSet = true },
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 8.dp),
                        ) {
                            Text(
                                stringResource(R.string.sticker_edit_set, setLabel(catalog.set(setId))),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        OutlinedTextField(
                            value = tags,
                            onValueChange = { tags = it },
                            placeholder = { Text(stringResource(R.string.sticker_edit_tags_short), maxLines = 1) },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1.2f),
                        )
                    } else {
                        Spacer(Modifier.weight(1f))
                    }
                    Button(
                        onClick = ::save,
                        enabled = preview != null && !saving && maskState !is MaskState.Working,
                    ) { Text(stringResource(R.string.sticker_create_save)) }
                }
            }
        },
    ) { padding ->
        BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
            val wide = maxWidth >= maxHeight * 0.85f
            val previewSide = if (wide) minOf(maxHeight, maxWidth * 0.47f) else minOf(maxWidth, maxHeight * 0.42f)
            val previewPane: @Composable () -> Unit = {
                // Item 6: swipe (or ‹ ›) through several new pictures.
                val photoCount = newPhotos?.uris?.size ?: 0
                fun showPhoto(step: Int) {
                    val next = (photoIndex + step).coerceIn(0, photoCount - 1)
                    if (next == photoIndex || saving) return
                    preview = null
                    photoIndex = next
                }
                val swipe = if (photoCount > 1) {
                    Modifier.pointerInput(photoCount) {
                        var dragged = 0f
                        detectHorizontalDragGestures(
                            onDragStart = { dragged = 0f },
                            onDragEnd = {
                                if (dragged < -size.width / 6f) showPhoto(+1)
                                else if (dragged > size.width / 6f) showPhoto(-1)
                            },
                        ) { _, amount -> dragged += amount }
                    }
                } else Modifier
                Box(
                    Modifier.size(previewSide).padding(8.dp).clip(RoundedCornerShape(12.dp)).then(swipe),
                    contentAlignment = Alignment.Center,
                ) {
                    Checkerboard(Modifier.fillMaxSize())
                    val shown = preview
                    when {
                        loadError != null -> Message(stringResource(R.string.sticker_create_photo_error, loadError!!))
                        shown != null -> Image(
                            bitmap = shown.asImageBitmap(),
                            contentDescription = stringResource(R.string.sticker_create_preview),
                            modifier = Modifier.fillMaxSize().padding(8.dp),
                        )
                        nothingVisible -> Message(stringResource(R.string.sticker_create_no_subject))
                        else -> CircularProgressIndicator()
                    }
                    if (!many && shown != null) {
                        Text(
                            messengerOutcomeText(messengerOutcome, catalog.frameSpec),
                            color = Color.Black,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.align(Alignment.BottomCenter).padding(4.dp)
                                .clip(RoundedCornerShape(6.dp)).background(Color.White.copy(alpha = 0.85f))
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                    if (photoCount > 1) {
                        Row(
                            Modifier.align(Alignment.TopCenter).padding(4.dp).clip(RoundedCornerShape(16.dp))
                                .background(Color.White.copy(alpha = 0.85f)),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TextButton(onClick = { showPhoto(-1) }, enabled = photoIndex > 0) { Text("‹") }
                            Text("${photoIndex + 1}/$photoCount", color = Color.Black, style = MaterialTheme.typography.labelMedium)
                            TextButton(onClick = { showPhoto(+1) }, enabled = photoIndex < photoCount - 1) { Text("›") }
                        }
                    }
                    val state = maskState
                    if (edits.removeBackground && state is MaskState.Working) {
                        Column(
                            Modifier.clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.85f)).padding(12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            CircularProgressIndicator()
                            Spacer(Modifier.height(6.dp))
                            Text(
                                stringResource(if (state.downloading) R.string.sticker_create_downloading else R.string.sticker_create_working),
                                color = Color.Black,
                                textAlign = TextAlign.Center,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                    if (!many) {
                        FilledTonalIconButton(
                            onClick = { painting = true },
                            enabled = canPaint,
                            modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp),
                        ) { Icon(Icons.Filled.Brush, stringResource(R.string.sticker_paint_open)) }
                    }
                }
            }
            val settingsPane: @Composable (Modifier) -> Unit = { modifier ->
                Column(modifier) {
                    TabRow(selectedTabIndex = tab.ordinal) {
                        EditorTab.entries.forEach { entry ->
                            Tab(selected = tab == entry, onClick = { tab = entry }, text = { Text(stringResource(entry.label), maxLines = 1) })
                        }
                    }
                    Column(
                        Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (many) Text(stringResource(R.string.sticker_edit_many_hint, editingIds.size), style = MaterialTheme.typography.bodySmall)
                        newPhotos?.let { photos ->
                            Text(stringResource(R.string.sticker_create_many_hint, photos.uris.size), style = MaterialTheme.typography.bodySmall)
                            if (photos.gifs.isNotEmpty()) {
                                Text(stringResource(R.string.sticker_create_many_gifs, photos.gifs.size), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        when (tab) {
                            EditorTab.BACKGROUND -> BackgroundTab(
                                edits = edits,
                                onEdits = { edits = it },
                                failure = (maskState as? MaskState.Failed)?.failure?.takeIf { mask == null },
                                onRetry = { maskState = MaskState.Idle; attempt++ },
                                canPaint = canPaint,
                                showPaint = !many,
                                onPaint = { painting = true },
                            )
                            EditorTab.COLOR -> ColorTab(edits) { edits = it }
                            EditorTab.FRAME -> FrameTab(edits, onEdits = { edits = it }, onPickColor = { pickingColorFor = it })
                        }
                    }
                }
            }
            if (wide) {
                Row(Modifier.fillMaxSize()) {
                    previewPane()
                    settingsPane(Modifier.weight(1f).fillMaxHeight())
                }
            } else {
                Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                    previewPane()
                    settingsPane(Modifier.fillMaxWidth().weight(1f))
                }
            }
        }
    }

    progress?.let { (done, total) ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(if (creating) R.string.sticker_create_progress else R.string.sticker_edit_progress, done, total)) },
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

@Composable
private fun BackgroundTab(
    edits: StickerEdits,
    onEdits: (StickerEdits) -> Unit,
    failure: BackgroundRemoval.Failed?,
    onRetry: () -> Unit,
    canPaint: Boolean,
    showPaint: Boolean,
    onPaint: () -> Unit,
) {
    SwitchRow(stringResource(R.string.sticker_edit_remove_background), edits.removeBackground) { onEdits(edits.copy(removeBackground = it)) }
    if (edits.removeBackground && failure != null) {
        Text(problemText(failure), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        OutlinedButton(onClick = onRetry) { Text(stringResource(R.string.sticker_create_retry)) }
    }
    if (showPaint) {
        OutlinedButton(onClick = onPaint, enabled = canPaint) {
            Icon(Icons.Filled.Brush, null)
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.sticker_paint_open))
        }
        Text(stringResource(R.string.sticker_paint_explain), style = MaterialTheme.typography.bodySmall)
    }
    Text(stringResource(R.string.sticker_create_on_device), style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun ColorTab(edits: StickerEdits, onEdits: (StickerEdits) -> Unit) {
    // Item 6: saturation replaces the black and white switch (0 % is black and white).
    val saturation = edits.colorSaturation
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.sticker_edit_saturation), Modifier.weight(1f))
        Text("$saturation%")
        TextButton(
            onClick = { onEdits(edits.copy(grayscale = false, saturation = 100)) },
            enabled = saturation != 100,
        ) { Text("100%") }
    }
    GradientSlider(
        value = saturation.toFloat(),
        range = 0f..StickerEdits.MAX_SATURATION.toFloat(),
        colors = listOf(Color(0xFF8A8A8A), Color(0xFFC0504D), Color(0xFFFF1A1A)),
        onChange = { onEdits(edits.copy(grayscale = false, saturation = it.roundToInt())) },
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.sticker_edit_hue), Modifier.weight(1f))
        Text(if (edits.hue > 0) "+${edits.hue}°" else "${edits.hue}°")
        TextButton(onClick = { onEdits(edits.copy(hue = 0)) }, enabled = edits.hue != 0) { Text("0°") }
    }
    // The colour wheel turned by each position: red (0°) in the middle.
    GradientSlider(
        value = edits.hue.toFloat(),
        range = -180f..180f,
        colors = (-180..180 step 30).map { Color.hsv(((it % 360) + 360f) % 360f, 1f, 1f) },
        onChange = { onEdits(edits.copy(hue = it.roundToInt())) },
    )
}

/** A slider drawn over a band of [colors], so the track shows what each position gives. */
@Composable
private fun GradientSlider(value: Float, range: ClosedFloatingPointRange<Float>, colors: List<Color>, onChange: (Float) -> Unit) {
    Box(contentAlignment = Alignment.Center) {
        Box(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp).height(10.dp).clip(RoundedCornerShape(5.dp))
                .background(androidx.compose.ui.graphics.Brush.horizontalGradient(colors)),
        )
        Slider(
            value = value,
            onValueChange = onChange,
            valueRange = range,
            colors = androidx.compose.material3.SliderDefaults.colors(
                activeTrackColor = Color.Transparent,
                inactiveTrackColor = Color.Transparent,
                activeTickColor = Color.Transparent,
                inactiveTickColor = Color.Transparent,
            ),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FrameTab(edits: StickerEdits, onEdits: (StickerEdits) -> Unit, onPickColor: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(
            Frame.NONE to R.string.sticker_edit_frame_none,
            Frame.OUTLINE to R.string.sticker_edit_frame_outline,
            Frame.BACKGROUND to R.string.sticker_edit_frame_background,
            Frame.OUTLINE_AND_BACKGROUND to R.string.sticker_edit_frame_both,
        ).forEach { (frame, label) ->
            FilterChip(selected = edits.frame == frame, onClick = { onEdits(edits.copy(frame = frame)) }, label = { Text(stringResource(label)) })
        }
    }
    if (edits.frame.outline) {
        ColorRow(stringResource(R.string.sticker_edit_outline_color), edits.outlineColor) { onPickColor(OUTLINE) }
        LabelledSlider(stringResource(R.string.sticker_edit_outline_width), edits.outlineWidth, StickerEdits.MIN_OUTLINE..StickerEdits.MAX_OUTLINE) {
            onEdits(edits.copy(outlineWidth = it))
        }
    }
    if (edits.frame.background) {
        ColorRow(stringResource(R.string.sticker_edit_background_color), edits.backgroundColor) { onPickColor(BACKGROUND) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(
                selected = edits.backgroundShape == Shape.ROUNDED,
                onClick = { onEdits(edits.copy(backgroundShape = Shape.ROUNDED)) },
                label = { Text(stringResource(R.string.sticker_edit_shape_rounded)) },
            )
            FilterChip(
                selected = edits.backgroundShape == Shape.CIRCLE,
                onClick = { onEdits(edits.copy(backgroundShape = Shape.CIRCLE)) },
                label = { Text(stringResource(R.string.sticker_edit_shape_circle)) },
            )
        }
        LabelledSlider(stringResource(R.string.sticker_edit_padding), edits.backgroundPadding, 0..StickerEdits.MAX_PADDING) {
            onEdits(edits.copy(backgroundPadding = it))
        }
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

/**
 * Item 6: saves several new pictures with the same [chosenAll] settings, set and tags; GIFs are
 * only added. [masks] are the masks already made in the editor, by picture. [quick] adds every
 * picture as it is ("Nhập nhanh"). Returns how many were added and how many lost the background
 * removal because it failed.
 */
private suspend fun createMany(
    store: StickerStore,
    context: android.content.Context,
    photos: EditorTarget.NewPhotos,
    chosenAll: StickerEdits,
    setId: String,
    tags: String,
    masks: Map<Int, Bitmap>,
    quick: Boolean,
    stopped: () -> Boolean,
    onProgress: (Int) -> Unit,
): Pair<Int, Int> = withContext(Dispatchers.Default) {
    var added = 0
    var backgroundFailed = 0
    var step = 0
    fun tagged(result: StickerStore.ImportResult) {
        val sticker = (result as? StickerStore.ImportResult.Added)?.sticker ?: return
        if (tags.isNotBlank()) store.update { it.setTags(sticker.id, listOf(tags)) }
        added++
    }
    withContext(Dispatchers.Main) { onProgress(0) }
    for ((index, uri) in photos.uris.withIndex()) {
        if (stopped()) break
        runCatching {
            if (quick) {
                tagged(store.import(uri, setId))
            } else {
                val picture = store.decodePhoto(uri, StickerStore.SOURCE_MAX_SIDE)
                var wanted = chosenAll
                var cutout = masks[index]
                if (wanted.removeBackground && cutout == null) {
                    when (val result = BackgroundRemover.remove(context, picture) {}) {
                        is BackgroundRemoval.Done -> cutout = StickerRenderer.maskFrom(result.foreground)
                        is BackgroundRemoval.Failed -> {
                            wanted = wanted.copy(removeBackground = false)
                            backgroundFailed++
                        }
                    }
                }
                if (!wanted.removeBackground) cutout = null
                StickerRenderer.render(picture, cutout, wanted)?.let { rendered ->
                    store.saveNew(picture, cutout, rendered, wanted, setId, listOf(tags))
                    added++
                }
            }
        }.onFailure { Log.w(StickerSender.TAG, "Sticker not created from $uri", it) }
        withContext(Dispatchers.Main) { onProgress(++step) }
    }
    for (uri in photos.gifs) {
        if (stopped()) break
        runCatching { tagged(store.import(uri, setId)) }
            .onFailure { Log.w(StickerSender.TAG, "GIF not added from $uri", it) }
        withContext(Dispatchers.Main) { onProgress(++step) }
    }
    added to backgroundFailed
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
