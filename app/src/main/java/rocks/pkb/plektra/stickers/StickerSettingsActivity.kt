package rocks.pkb.plektra.stickers

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DriveFileMove
import androidx.compose.material.icons.filled.LocalOffer
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import android.widget.Toast
import androidx.compose.ui.zIndex
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rocks.pkb.plektra.LocalizedComponentActivity
import rocks.pkb.plektra.PlektraSettingsHeader
import rocks.pkb.plektra.R
import rocks.pkb.plektra.ui.theme.PlektraTheme

/** Settings → Customization → Stickers: the sticker library. */
class StickerSettingsActivity : LocalizedComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val editId = intent?.getStringExtra(EXTRA_EDIT_STICKER)
        setContent {
            PlektraTheme(settingsWindow = true) {
                StickerSettingsScreen(onClose = { finish() }, editStickerId = editId)
            }
        }
    }

    companion object {
        /** E1: opens the editor of this sticker at once (from the sticker card on the keyboard). */
        const val EXTRA_EDIT_STICKER = "rocks.pkb.plektra.stickers.EDIT_STICKER"
    }
}

@Composable
private fun StickerSettingsScreen(onClose: () -> Unit, editStickerId: String? = null) {
    val context = LocalContext.current
    val store = remember { StickerStore(context) }
    val scope = rememberCoroutineScope()
    var catalog by remember { mutableStateOf(store.load()) }
    var totalBytes by remember { mutableStateOf(store.totalBytes()) }
    var openSetId by remember { mutableStateOf<String?>(null) }
    var selection by remember(openSetId) { mutableStateOf<Set<String>?>(null) }
    // E1: opened from the sticker card to edit one sticker; closing the editor goes back to the app.
    val editOnly = remember { editStickerId?.takeIf { store.load().sticker(it)?.animated == false } }
    var editTarget by remember { mutableStateOf<EditorTarget?>(editOnly?.let { EditorTarget.Existing(listOf(it)) }) }

    fun change(block: (StickerCatalog) -> StickerCatalog) {
        catalog = store.update(block)
        totalBytes = store.totalBytes()
    }

    // Adding: pick pictures, choose the set, then copy them in.
    var pickedUris by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var addTargetSetId by remember { mutableStateOf<String?>(null) }
    var importing by remember { mutableStateOf(false) }
    var importReport by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MAX_PICK)) { uris ->
        val (gifs, stills) = uris.partition { context.contentResolver.getType(it) == "image/gif" }
        val setId = addTargetSetId ?: catalog.defaultSetId()
        when {
            // One still picture: straight to the editor, to choose set, tags and edits before saving.
            uris.size == 1 && stills.size == 1 -> editTarget = EditorTarget.NewPhoto(stills[0], setId, StickerEdits())
            // Several (item 6): the editor too, with shared settings; GIFs only go into the set.
            stills.isNotEmpty() -> editTarget = EditorTarget.NewPhotos(stills, gifs, setId, catalog.batchEdits)
            uris.isNotEmpty() -> pickedUris = uris
        }
    }
    fun startAdding(setId: String?) {
        addTargetSetId = setId
        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }
    val addedText = stringResource(R.string.sticker_import_done)
    val failedText = stringResource(R.string.sticker_import_failed)
    fun import(uris: List<Uri>, setId: String) {
        importing = true
        scope.launch {
            val results = withContext(Dispatchers.IO) { uris.map { store.import(it, setId) } }
            catalog = store.load()
            totalBytes = store.totalBytes()
            importing = false
            val added = results.count { it is StickerStore.ImportResult.Added }
            val failures = results.withIndex().mapNotNull { (i, r) ->
                (r as? StickerStore.ImportResult.Failed)?.let { "• ${uris[i].lastPathSegment ?: "?"}: ${it.reason}" }
            }
            importReport = buildString {
                append(addedText.format(added))
                if (failures.isNotEmpty()) append("\n\n").append(failedText).append('\n').append(failures.joinToString("\n"))
            }
        }
    }

    // The editor: a new sticker from a photo, or stickers already here (batch C2).
    var createTargetSetId by remember { mutableStateOf<String?>(null) }
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) editTarget = EditorTarget.NewPhoto(uri, createTargetSetId ?: catalog.defaultSetId())
    }
    val gifSkippedText = stringResource(R.string.sticker_gif_skipped)
    fun startEditing(ids: List<String>) {
        val stills = ids.filter { catalog.sticker(it)?.animated == false }
        val skipped = ids.size - stills.size
        if (skipped > 0) Toast.makeText(context, gifSkippedText.format(skipped), Toast.LENGTH_LONG).show()
        if (stills.isNotEmpty()) editTarget = EditorTarget.Existing(stills)
    }
    fun reload() {
        catalog = store.load()
        totalBytes = store.totalBytes()
    }
    fun startCreating(setId: String?) {
        createTargetSetId = setId
        photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }
    editTarget?.let { target ->
        StickerEditorScreen(
            target = target,
            store = store,
            catalog = catalog,
            change = ::change,
            onCreateSet = { name -> UUID.randomUUID().toString().also { id -> change { it.createSet(id, name) } } },
            reload = ::reload,
            onClose = {
                editTarget = null
                if (editOnly != null) onClose()
            },
        )
        return
    }

    val openSet = openSetId?.let { catalog.set(it) }
    BackHandler(enabled = openSet != null) { openSetId = null }

    if (openSet == null) {
        LibraryScreen(
            catalog = catalog,
            totalBytes = totalBytes,
            store = store,
            onBack = onClose,
            onAdd = { startAdding(null) },
            onCreate = { startCreating(null) },
            onOpenSet = { openSetId = it },
            change = ::change,
        )
    } else {
        SetScreen(
            catalog = catalog,
            set = openSet,
            store = store,
            onBack = { openSetId = null },
            onAdd = { startAdding(openSet.id) },
            onCreate = { startCreating(openSet.id) },
            onEdit = ::startEditing,
            selection = selection,
            onSelectionChange = { selection = it },
            change = ::change,
            reload = ::reload,
            onDeleted = { openSetId = null },
            deleteFiles = { stickers -> stickers.forEach(store::deleteFiles); totalBytes = store.totalBytes() },
        )
    }

    if (pickedUris.isNotEmpty()) {
        ChooseSetDialog(
            catalog = catalog,
            initialSetId = addTargetSetId ?: catalog.defaultSetId(),
            count = pickedUris.size,
            onCreateSet = { name -> UUID.randomUUID().toString().also { id -> change { it.createSet(id, name) } } },
            onConfirm = { setId -> val uris = pickedUris; pickedUris = emptyList(); import(uris, setId) },
            onDismiss = { pickedUris = emptyList() },
        )
    }
    if (importing) {
        AlertDialog(
            onDismissRequest = {},
            confirmButton = {},
            title = { Text(stringResource(R.string.sticker_importing)) },
            text = { Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator() } },
        )
    }
    importReport?.let { report ->
        AlertDialog(
            onDismissRequest = { importReport = null },
            confirmButton = { TextButton(onClick = { importReport = null }) { Text(stringResource(android.R.string.ok)) } },
            title = { Text(stringResource(R.string.sticker_add)) },
            text = { Text(report) },
        )
    }
}

// ---- Library: total, favourites, sets ----------------------------------------------------

@Composable
private fun LibraryScreen(
    catalog: StickerCatalog,
    totalBytes: Long,
    store: StickerStore,
    onBack: () -> Unit,
    onAdd: () -> Unit,
    onCreate: () -> Unit,
    onOpenSet: (String) -> Unit,
    change: ((StickerCatalog) -> StickerCatalog) -> Unit,
) {
    var creatingSet by remember { mutableStateOf(false) }
    Scaffold(topBar = { PlektraSettingsHeader(title = stringResource(R.string.sticker_settings_title), onBack = onBack) }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(shape = RoundedCornerShape(16.dp), tonalElevation = 2.dp, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        pluralStringResource(R.plurals.sticker_count, catalog.stickers.size, catalog.stickers.size) +
                            " · " + StickerImages.formatSize(totalBytes) + " " +
                            stringResource(R.string.sticker_storage_sources, StickerImages.formatSize(remember(totalBytes) { store.sourceBytes() })),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(stringResource(R.string.sticker_storage_hint), style = MaterialTheme.typography.bodySmall)
                    Button(onClick = onCreate) {
                        Icon(Icons.Filled.AutoFixHigh, null)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.sticker_create_from_photo))
                    }
                    OutlinedButton(onClick = onAdd) {
                        Icon(Icons.Filled.Add, null)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.sticker_add))
                    }
                }
            }

            SendSizeCard(catalog.sendSize) { size -> change { it.withSendSize(size) } }
            StripCard(catalog.swipeOnlyWhilePicking) { on -> change { it.copy(swipeOnlyWhilePicking = on) } }
            CursorCard()
            MessengerCard(catalog, store) { block -> change(block) }
            ShortcutsCard()

            SectionTitle(stringResource(R.string.sticker_favorites))
            Text(stringResource(R.string.sticker_favorites_hint), style = MaterialTheme.typography.bodySmall)
            val favorites = catalog.favoriteStickers()
            if (favorites.isEmpty()) {
                Text(stringResource(R.string.sticker_favorites_empty), style = MaterialTheme.typography.bodyMedium)
            } else {
                ReorderableColumn(
                    items = favorites,
                    keyOf = { it.id },
                    onMove = { from, to -> change { it.moveFavorite(from, to) } },
                ) { sticker, handle, index ->
                    ListRow(handle = handle) {
                        Text("${index + 1}", style = MaterialTheme.typography.labelLarge, modifier = Modifier.width(24.dp))
                        StickerThumb(store, sticker, Modifier.size(52.dp))
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text(setName(catalog.set(sticker.setId)), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (sticker.tags.isNotEmpty()) {
                                Text(sticker.tags.joinToString(", "), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        IconButton(onClick = { change { it.unpin(sticker.id) } }) {
                            Icon(Icons.Filled.Star, stringResource(R.string.sticker_unpin), tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionTitle(stringResource(R.string.sticker_sets), Modifier.weight(1f))
                TextButton(onClick = { creatingSet = true }) {
                    Icon(Icons.Filled.Add, null)
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.sticker_set_create))
                }
            }
            ReorderableColumn(
                items = catalog.sets,
                keyOf = { it.id },
                onMove = { from, to -> change { it.moveSet(from, to) } },
            ) { set, handle, _ ->
                ListRow(handle = handle, onClick = { onOpenSet(set.id) }) {
                    val stickers = catalog.stickersIn(set.id)
                    Box(Modifier.size(52.dp)) {
                        stickers.firstOrNull()?.let { StickerThumb(store, it, Modifier.fillMaxSize()) }
                    }
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(setName(set), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            pluralStringResource(R.plurals.sticker_count, stickers.size, stickers.size),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null)
                }
            }
            Text(stringResource(R.string.sticker_bar_button_hint), style = MaterialTheme.typography.bodySmall)
            AdvancedSection(catalog) { block -> change(block) }
            Spacer(Modifier.height(24.dp))
        }
    }
    if (creatingSet) {
        NameDialog(
            title = stringResource(R.string.sticker_set_create),
            initial = "",
            onConfirm = { name -> creatingSet = false; change { it.createSet(UUID.randomUUID().toString(), name) } },
            onDismiss = { creatingSet = false },
        )
    }
}

// ---- One set: grid, rename, delete ---------------------------------------------------------

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SetScreen(
    catalog: StickerCatalog,
    set: StickerSet,
    store: StickerStore,
    onBack: () -> Unit,
    onAdd: () -> Unit,
    onCreate: () -> Unit,
    onEdit: (List<String>) -> Unit,
    /** Stickers picked in selection mode, null when not selecting. Kept by the caller, so it survives the editor. */
    selection: Set<String>?,
    onSelectionChange: (Set<String>?) -> Unit,
    change: ((StickerCatalog) -> StickerCatalog) -> Unit,
    reload: () -> Unit,
    onDeleted: () -> Unit,
    deleteFiles: (List<Sticker>) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var selectedId by remember { mutableStateOf<String?>(null) }
    val stickers = catalog.stickersIn(set.id)
    val builtIn = set.id == StickerCatalog.UNSORTED_SET_ID

    // Several stickers at once, like a photo gallery: long press or "Select".
    val selecting = selection != null
    val picked = selection ?: emptySet()
    val pickedIds = stickers.map { it.id }.filter { it in picked }
    fun toggle(id: String) = onSelectionChange(if (id in picked) picked - id else picked + id)
    fun stopSelecting() = onSelectionChange(null)
    BackHandler(enabled = selecting) { stopSelecting() }
    var movingPicked by remember { mutableStateOf(false) }
    var taggingPicked by remember { mutableStateOf(false) }
    var deletingPicked by remember { mutableStateOf(false) }
    val duplicatedText = stringResource(R.string.sticker_selection_duplicated)

    Scaffold(topBar = {
        if (selecting) {
            PlektraSettingsHeader(
                title = stringResource(R.string.sticker_selection_count, pickedIds.size),
                onBack = ::stopSelecting,
                actions = {
                    if (pickedIds.size < stickers.size) {
                        TextButton(onClick = { onSelectionChange(stickers.map { it.id }.toSet()) }) { Text(stringResource(R.string.sticker_select_all)) }
                    } else {
                        TextButton(onClick = { onSelectionChange(emptySet()) }) { Text(stringResource(R.string.sticker_select_none)) }
                    }
                },
            )
        } else {
        PlektraSettingsHeader(
            title = setName(set),
            onBack = onBack,
            subtitle = pluralStringResource(R.plurals.sticker_count, stickers.size, stickers.size),
            actions = {
                if (stickers.isNotEmpty()) TextButton(onClick = { onSelectionChange(emptySet()) }) { Text(stringResource(R.string.sticker_select)) }
                IconButton(onClick = onCreate) { Icon(Icons.Filled.AutoFixHigh, stringResource(R.string.sticker_create_from_photo)) }
                IconButton(onClick = onAdd) { Icon(Icons.Filled.Add, stringResource(R.string.sticker_add)) }
                if (!builtIn) {
                    IconButton(onClick = { renaming = true }) { Icon(Icons.Filled.Edit, stringResource(R.string.sticker_set_rename)) }
                    IconButton(onClick = { deleting = true }) { Icon(Icons.Filled.Delete, stringResource(R.string.sticker_set_delete)) }
                }
            },
        )
        }
    }, bottomBar = {
        if (selecting) {
            val allFavorite = catalog.allFavorite(pickedIds)
            val any = pickedIds.isNotEmpty()
            Surface(tonalElevation = 3.dp) {
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    SelectionAction(
                        if (allFavorite) Icons.Filled.Star else Icons.Filled.StarBorder,
                        stringResource(if (allFavorite) R.string.sticker_selection_unfavorite else R.string.sticker_selection_favorite),
                        any,
                    ) { change { if (allFavorite) it.unpinAll(pickedIds) else it.pinAll(pickedIds) } }
                    SelectionAction(Icons.Filled.DriveFileMove, stringResource(R.string.sticker_selection_move), any) { movingPicked = true }
                    SelectionAction(Icons.Filled.LocalOffer, stringResource(R.string.sticker_selection_tag), any) { taggingPicked = true }
                    SelectionAction(Icons.Filled.Tune, stringResource(R.string.sticker_selection_edit), any) { onEdit(pickedIds) }
                    SelectionAction(Icons.Filled.ContentCopy, stringResource(R.string.sticker_selection_duplicate), any) {
                        val ids = pickedIds
                        scope.launch {
                            withContext(Dispatchers.IO) { ids.forEach { id -> store.load().sticker(id)?.let(store::duplicate) } }
                            reload()
                            Toast.makeText(context, duplicatedText.format(ids.size), Toast.LENGTH_SHORT).show()
                        }
                    }
                    SelectionAction(Icons.Filled.Delete, stringResource(R.string.sticker_delete), any) { deletingPicked = true }
                }
            }
        }
    }) { padding ->
        if (stickers.isEmpty()) {
            Column(Modifier.fillMaxSize().padding(padding).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.sticker_set_empty))
                Button(onClick = onCreate) { Text(stringResource(R.string.sticker_create_from_photo)) }
                OutlinedButton(onClick = onAdd) { Text(stringResource(R.string.sticker_add)) }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(96.dp),
                modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(stickers, key = { it.id }) { sticker ->
                    val isPicked = sticker.id in picked
                    Box(
                        Modifier.aspectRatio(1f).clip(RoundedCornerShape(12.dp))
                            .background(
                                if (isPicked) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
                            )
                            .then(
                                if (isPicked) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(12.dp))
                                else Modifier
                            )
                            .combinedClickable(
                                onClick = { if (selecting) toggle(sticker.id) else selectedId = sticker.id },
                                onLongClick = { if (selecting) toggle(sticker.id) else onSelectionChange(setOf(sticker.id)) },
                            )
                            .padding(6.dp)
                    ) {
                        StickerThumb(store, sticker, Modifier.fillMaxSize().padding(if (isPicked) 6.dp else 0.dp))
                        if (selecting) {
                            Icon(
                                if (isPicked) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
                                null,
                                tint = if (isPicked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(22.dp).align(Alignment.TopStart)
                                    .background(MaterialTheme.colorScheme.surface, androidx.compose.foundation.shape.CircleShape),
                            )
                        }
                        if (catalog.isFavorite(sticker.id)) {
                            Icon(Icons.Filled.Star, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp).align(Alignment.TopEnd))
                        }
                        if (sticker.animated) {
                            Text(
                                "GIF",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.align(Alignment.BottomStart).clip(RoundedCornerShape(4.dp))
                                    .background(MaterialTheme.colorScheme.primary).padding(horizontal = 4.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    if (renaming) {
        NameDialog(
            title = stringResource(R.string.sticker_set_rename),
            initial = set.name,
            onConfirm = { name -> renaming = false; change { it.renameSet(set.id, name) } },
            onDismiss = { renaming = false },
        )
    }
    if (deleting) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text(stringResource(R.string.sticker_set_delete_title, setName(set))) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(pluralStringResource(R.plurals.sticker_set_delete_question, stickers.size, stickers.size))
                    if (stickers.isNotEmpty()) {
                        OutlinedButton(onClick = {
                            deleting = false
                            change { it.deleteSet(set.id, keepStickers = true).first }
                            onDeleted()
                        }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.sticker_set_delete_keep)) }
                    }
                    Button(onClick = {
                        deleting = false
                        var removed = emptyList<Sticker>()
                        change { catalog -> catalog.deleteSet(set.id, keepStickers = false).also { removed = it.second }.first }
                        deleteFiles(removed)
                        onDeleted()
                    }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(if (stickers.isEmpty()) R.string.sticker_set_delete else R.string.sticker_set_delete_all))
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { deleting = false }) { Text(stringResource(android.R.string.cancel)) } },
        )
    }
    if (movingPicked) {
        ChooseSetDialog(
            catalog = catalog,
            initialSetId = set.id,
            count = pickedIds.size,
            onCreateSet = { name -> UUID.randomUUID().toString().also { id -> change { it.createSet(id, name) } } },
            onConfirm = { setId ->
                movingPicked = false
                if (setId != set.id) { change { it.moveStickersToSet(pickedIds, setId) }; stopSelecting() }
            },
            onDismiss = { movingPicked = false },
        )
    }
    if (taggingPicked) {
        var newTags by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { taggingPicked = false },
            title = { Text(stringResource(R.string.sticker_selection_tag_title, pickedIds.size)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.sticker_selection_tag_hint), style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(
                        value = newTags,
                        onValueChange = { newTags = it },
                        label = { Text(stringResource(R.string.sticker_tags)) },
                        placeholder = { Text(stringResource(R.string.sticker_tags_hint)) },
                        singleLine = true,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { taggingPicked = false; change { it.addTags(pickedIds, listOf(newTags)) } }) {
                    Text(stringResource(android.R.string.ok))
                }
            },
            dismissButton = { TextButton(onClick = { taggingPicked = false }) { Text(stringResource(android.R.string.cancel)) } },
        )
    }
    if (deletingPicked) {
        AlertDialog(
            onDismissRequest = { deletingPicked = false },
            title = { Text(stringResource(R.string.sticker_selection_delete_question, pickedIds.size)) },
            text = { Text(stringResource(R.string.sticker_selection_delete_hint)) },
            confirmButton = {
                TextButton(onClick = {
                    deletingPicked = false
                    var removed = emptyList<Sticker>()
                    change { catalog -> catalog.deleteStickers(pickedIds).also { removed = it.second }.first }
                    deleteFiles(removed)
                    stopSelecting()
                }) { Text(stringResource(R.string.sticker_delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deletingPicked = false }) { Text(stringResource(android.R.string.cancel)) } },
        )
    }
    selectedId?.let { id ->
        catalog.sticker(id)?.let { sticker ->
            StickerDialog(
                catalog = catalog,
                sticker = sticker,
                store = store,
                change = change,
                onEdit = { selectedId = null; onEdit(listOf(id)) },
                onDelete = {
                    selectedId = null
                    var removed: Sticker? = null
                    change { catalog -> catalog.deleteSticker(id).also { removed = it.second }.first }
                    removed?.let { deleteFiles(listOf(it)) }
                },
                onDismiss = { selectedId = null },
            )
        } ?: run { selectedId = null }
    }
}

@Composable
private fun StickerDialog(
    catalog: StickerCatalog,
    sticker: Sticker,
    store: StickerStore,
    change: ((StickerCatalog) -> StickerCatalog) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    var tags by remember(sticker.id) { mutableStateOf(sticker.tags.joinToString(", ")) }
    var confirmDelete by remember { mutableStateOf(false) }
    var choosingSet by remember { mutableStateOf(false) }
    val favorite = catalog.isFavorite(sticker.id)
    fun saveTags() = change { it.setTags(sticker.id, listOf(tags)) }

    AlertDialog(
        onDismissRequest = { saveTags(); onDismiss() },
        confirmButton = { TextButton(onClick = { saveTags(); onDismiss() }) { Text(stringResource(R.string.sticker_done)) } },
        dismissButton = {
            TextButton(onClick = { confirmDelete = true }) {
                Text(stringResource(R.string.sticker_delete), color = MaterialTheme.colorScheme.error)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(
                    Modifier.fillMaxWidth().height(200.dp).clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant).padding(8.dp),
                    contentAlignment = Alignment.Center,
                ) { StickerThumb(store, sticker, Modifier.fillMaxSize(), maxSide = 512) }
                Text(
                    "${sticker.width} × ${sticker.height} px · " +
                        StickerImages.formatSize(store.file(sticker.file).length()) +
                        if (sticker.animated) " · GIF" else " · PNG",
                    style = MaterialTheme.typography.bodySmall,
                )
                // Plektra VU: whether the file itself is transparent (white backgrounds in apps).
                val check by produceState<StickerStore.PictureCheck?>(null, sticker.pngFile, sticker.width) {
                    value = withContext(Dispatchers.IO) { store.checkPicture(sticker.pngFile) }
                }
                check?.let {
                    Text(
                        if (it.hasAlpha && it.transparentShare > 0f) {
                            stringResource(R.string.sticker_info_transparent, (it.transparentShare * 100).toInt())
                        } else stringResource(R.string.sticker_info_opaque),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                // Plektra VU (7g): how this sticker goes to Messenger.
                if (!sticker.animated) {
                    val current = catalog.sticker(sticker.id) ?: sticker
                    MessengerModeChooser(MessengerPrep.Mode.fromId(current.messengerMode)) { mode ->
                        change { it.setMessengerMode(sticker.id, mode) }
                    }
                    val outcome by produceState<MessengerOutcome?>(
                        null, current.messengerMode, current.pngFile, catalog.messengerScale, catalog.frameSpec,
                    ) {
                        value = null
                        value = withContext(Dispatchers.Default) {
                            runCatching { store.messengerFile(current, catalog) }.getOrNull()
                                ?.let { MessengerOutcome(it.kind, it.colours, it.bytes) }
                        }
                    }
                    Text(messengerOutcomeText(outcome, catalog.frameSpec), style = MaterialTheme.typography.bodySmall)
                }
                OutlinedButton(onClick = { saveTags(); onEdit() }, enabled = !sticker.animated) {
                    Icon(Icons.Filled.Tune, null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.sticker_selection_edit))
                }
                if (sticker.animated) Text(stringResource(R.string.sticker_gif_not_editable), style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = { change { if (favorite) it.unpin(sticker.id) else it.pin(sticker.id) } }) {
                    Icon(if (favorite) Icons.Filled.Star else Icons.Filled.StarBorder, null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(if (favorite) R.string.sticker_unpin else R.string.sticker_pin))
                }
                OutlinedTextField(
                    value = tags,
                    onValueChange = { tags = it },
                    label = { Text(stringResource(R.string.sticker_tags)) },
                    placeholder = { Text(stringResource(R.string.sticker_tags_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                TextButton(onClick = { choosingSet = true }) {
                    Text(stringResource(R.string.sticker_move_to_set, setName(catalog.set(sticker.setId))))
                }
            }
        },
    )
    if (choosingSet) {
        ChooseSetDialog(
            catalog = catalog,
            initialSetId = sticker.setId,
            count = null,
            onCreateSet = { name -> UUID.randomUUID().toString().also { id -> change { it.createSet(id, name) } } },
            onConfirm = { setId -> choosingSet = false; change { it.moveStickerToSet(sticker.id, setId) } },
            onDismiss = { choosingSet = false },
        )
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.sticker_delete_question)) },
            confirmButton = {
                TextButton(onClick = { confirmDelete = false; onDelete() }) {
                    Text(stringResource(R.string.sticker_delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(android.R.string.cancel)) } },
        )
    }
}

// ---- Dialogs and pieces --------------------------------------------------------------------

/** Picks a set: for new stickers ([count] of them) or for moving one. Can make a new set. */
@Composable
internal fun ChooseSetDialog(
    catalog: StickerCatalog,
    initialSetId: String,
    count: Int?,
    onCreateSet: (String) -> String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var selected by remember { mutableStateOf(initialSetId) }
    var creating by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (count != null) pluralStringResource(R.plurals.sticker_add_to_set_title, count, count)
                else stringResource(R.string.sticker_move_title)
            )
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                catalog.sets.forEach { set ->
                    Row(
                        Modifier.fillMaxWidth().selectable(selected = selected == set.id, onClick = { selected = set.id })
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = selected == set.id, onClick = { selected = set.id })
                        Text(setName(set))
                    }
                }
                TextButton(onClick = { creating = true }) {
                    Icon(Icons.Filled.Add, null)
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.sticker_set_create))
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(selected) }) { Text(stringResource(android.R.string.ok)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
    if (creating) {
        NameDialog(
            title = stringResource(R.string.sticker_set_create),
            initial = "",
            onConfirm = { name -> creating = false; selected = onCreateSet(name) },
            onDismiss = { creating = false },
        )
    }
}

@Composable
private fun NameDialog(title: String, initial: String, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(stringResource(R.string.sticker_set_name)) },
                singleLine = true,
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(name) }, enabled = name.isNotBlank()) { Text(stringResource(android.R.string.ok)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
}

@Composable
private fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary, modifier = modifier.padding(top = 8.dp))
}

/** A row with a drag handle at its end. */
@Composable
private fun ListRow(handle: Modifier, onClick: (() -> Unit)? = null, content: @Composable () -> Unit) {
    Surface(shape = RoundedCornerShape(12.dp), tonalElevation = 1.dp, modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(start = 8.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) { content() }
            Box(handle.size(48.dp), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.DragHandle, stringResource(R.string.sticker_drag_hint))
            }
        }
    }
}

@Composable
private fun setName(set: StickerSet?): String = when {
    set == null -> ""
    set.id == StickerCatalog.UNSORTED_SET_ID -> stringResource(R.string.sticker_set_unsorted)
    else -> set.name
}

/** The sticker's PNG (first frame for a GIF), read off the main thread. */
@Composable
private fun StickerThumb(store: StickerStore, sticker: Sticker, modifier: Modifier, maxSide: Int = 160) {
    val bitmap by produceState<Bitmap?>(null, sticker.id, maxSide) {
        value = withContext(Dispatchers.IO) { decodeSampled(store.file(sticker.pngFile).path, maxSide) }
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        bitmap?.let { Image(it.asImageBitmap(), contentDescription = sticker.tags.joinToString(", ").ifEmpty { null }, modifier = Modifier.fillMaxSize()) }
    }
}

private fun decodeSampled(path: String, maxSide: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    if (bounds.outWidth <= 0) return null
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
    return BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
}

/**
 * A column whose rows are reordered by dragging their handle. [onMove] gets the start and end
 * position when the finger lifts; rows shift live while dragging.
 */
@Composable
private fun <T> ReorderableColumn(
    items: List<T>,
    keyOf: (T) -> String,
    onMove: (from: Int, to: Int) -> Unit,
    row: @Composable (item: T, handle: Modifier, index: Int) -> Unit,
) {
    val currentItems by rememberUpdatedState(items)
    val currentOnMove by rememberUpdatedState(onMove)
    var order by remember(items) { mutableStateOf(items) }
    var draggingKey by remember { mutableStateOf<String?>(null) }
    var startIndex by remember { mutableIntStateOf(-1) }
    var offset by remember { mutableFloatStateOf(0f) }
    val heights = remember { mutableStateMapOf<String, Int>() }
    val spacing = with(androidx.compose.ui.platform.LocalDensity.current) { 8.dp.toPx() }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        order.forEachIndexed { index, item ->
            val itemKey = keyOf(item)
            key(itemKey) {
                val dragging = itemKey == draggingKey
                val handle = Modifier.pointerInput(itemKey) {
                    detectDragGestures(
                        onDragStart = {
                            draggingKey = itemKey
                            startIndex = order.indexOfFirst { keyOf(it) == itemKey }
                            offset = 0f
                        },
                        onDrag = { change, amount ->
                            change.consume()
                            offset += amount.y
                            var i = order.indexOfFirst { keyOf(it) == itemKey }
                            while (i < order.lastIndex) {
                                val step = (heights[keyOf(order[i + 1])] ?: break) + spacing
                                if (offset <= step / 2) break
                                order = order.toMutableList().apply { add(i + 1, removeAt(i)) }
                                offset -= step
                                i++
                            }
                            while (i > 0) {
                                val step = (heights[keyOf(order[i - 1])] ?: break) + spacing
                                if (offset >= -step / 2) break
                                order = order.toMutableList().apply { add(i - 1, removeAt(i)) }
                                offset += step
                                i--
                            }
                        },
                        onDragEnd = {
                            val end = order.indexOfFirst { keyOf(it) == itemKey }
                            draggingKey = null
                            offset = 0f
                            if (startIndex >= 0 && end >= 0 && end != startIndex) currentOnMove(startIndex, end)
                        },
                        onDragCancel = {
                            draggingKey = null
                            offset = 0f
                            order = currentItems
                        },
                    )
                }
                Box(
                    Modifier.onSizeChanged { heights[itemKey] = it.height }
                        .zIndex(if (dragging) 1f else 0f)
                        .graphicsLayer {
                            translationY = if (dragging) offset else 0f
                            shadowElevation = if (dragging) 8f else 0f
                        }
                ) { row(item, handle, index) }
            }
        }
    }
}

private const val MAX_PICK = 30

/** One button of the selection bar: icon above a short label. */
@Composable
private fun androidx.compose.foundation.layout.RowScope.SelectionAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Column(
        Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).clickable(enabled = enabled, onClick = onClick).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val tint = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
        Icon(icon, null, tint = tint)
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}

/** Plektra VU: the size stickers are sent at. */
@Composable
private fun SendSizeCard(current: Int, onChange: (Int) -> Unit) {
    Surface(shape = RoundedCornerShape(16.dp), tonalElevation = 2.dp, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.sticker_send_size), style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(
                    256 to R.string.sticker_send_size_small,
                    384 to R.string.sticker_send_size_medium,
                    512 to R.string.sticker_send_size_large,
                ).forEach { (size, label) ->
                    androidx.compose.material3.FilterChip(
                        selected = current == size,
                        onClick = { onChange(size) },
                        label = { Text(stringResource(label, size)) },
                    )
                }
            }
            Text(stringResource(R.string.sticker_send_size_hint), style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** Plektra VU (E4d): how the strip on the keyboard reacts to swipes on the touch keyboard. */
@Composable
private fun StripCard(swipeOnlyWhilePicking: Boolean, onChange: (Boolean) -> Unit) {
    Surface(shape = RoundedCornerShape(16.dp), tonalElevation = 2.dp, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.sticker_strip_settings), style = MaterialTheme.typography.titleSmall)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.sticker_swipe_only_picking),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f).padding(end = 12.dp),
                )
                androidx.compose.material3.Switch(checked = swipeOnlyWhilePicking, onCheckedChange = onChange)
            }
            Text(stringResource(R.string.sticker_swipe_only_picking_hint), style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** Plektra VU (F1): working alongside Unihertz's Cursor assistant. Kept with the keyboard's own settings. */
@Composable
private fun CursorCard() {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(rocks.pkb.plektra.cursor.CursorAssist.enabled(context)) }
    var haptic by remember { mutableStateOf(rocks.pkb.plektra.cursor.CursorAssist.hapticEnabled(context)) }
    Surface(shape = RoundedCornerShape(16.dp), tonalElevation = 2.dp, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.cursor_assist_title), style = MaterialTheme.typography.titleSmall)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.cursor_assist_enabled),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f).padding(end = 12.dp),
                )
                androidx.compose.material3.Switch(checked = enabled, onCheckedChange = { on ->
                    enabled = on
                    rocks.pkb.plektra.cursor.CursorAssist.setEnabled(context, on)
                })
            }
            Text(stringResource(R.string.cursor_assist_hint), style = MaterialTheme.typography.bodySmall)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.cursor_assist_haptic),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f).padding(end = 12.dp),
                )
                androidx.compose.material3.Switch(checked = haptic, enabled = enabled, onCheckedChange = { on ->
                    haptic = on
                    rocks.pkb.plektra.cursor.CursorAssist.setHapticEnabled(context, on)
                })
            }
        }
    }
}

/** Plektra VU: where the sticker commands are on the keyboard, and keys that clash. */
@Composable
private fun ShortcutsCard() {
    val context = LocalContext.current
    val assignments = remember { StickerShortcuts.find(context) }
    Surface(shape = RoundedCornerShape(16.dp), tonalElevation = 2.dp, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.sticker_shortcuts), style = MaterialTheme.typography.titleSmall)
            if (assignments.isEmpty()) {
                Text(stringResource(R.string.sticker_shortcuts_none), style = MaterialTheme.typography.bodySmall)
            }
            assignments.forEach { assignment ->
                val where = stringResource(
                    if (assignment.table == StickerShortcuts.Table.LAUNCHER) R.string.sticker_shortcuts_launcher
                    else R.string.sticker_shortcuts_ctrl,
                    assignment.keyLabel,
                )
                Text("${stringResource(assignment.definition.labelRes)}: $where", style = MaterialTheme.typography.bodyMedium)
                assignment.otherUse?.let { other ->
                    Text(
                        stringResource(
                            if (assignment.table == StickerShortcuts.Table.LAUNCHER) R.string.sticker_shortcuts_clash_ctrl
                            else R.string.sticker_shortcuts_clash_launcher,
                            assignment.keyLabel, other,
                        ),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }
}

/** Plektra VU: the still-picture format per app, and the one-off test of every format. */
@Composable
private fun SendFormatCard(catalog: StickerCatalog, change: ((StickerCatalog) -> StickerCatalog) -> Unit) {
    val context = LocalContext.current
    // Apps in the Messenger list get their own picture (MessengerCard), not a format.
    val apps = remember(catalog.sentApps, catalog.limitedApps) {
        catalog.sentApps.filterNot { catalog.isLimited(it) }
    }
    Surface(shape = RoundedCornerShape(16.dp), tonalElevation = 2.dp, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.sticker_format_title), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.sticker_format_hint), style = MaterialTheme.typography.bodySmall)
            apps.forEach { packageName ->
                val label = remember(packageName) {
                    runCatching {
                        val pm = context.packageManager
                        pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
                    }.getOrDefault(packageName)
                }
                val current = catalog.formatFor(packageName)
                Text(label, style = MaterialTheme.typography.bodyMedium)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.horizontalScroll(androidx.compose.foundation.rememberScrollState()),
                ) {
                    SendFormat.entries.forEach { format ->
                        androidx.compose.material3.FilterChip(
                            selected = current == format,
                            onClick = { change { it.withSendFormat(packageName, format) } },
                            label = { Text(format.label) },
                        )
                    }
                }
            }
        }
    }
}

/** Plektra VU: experiments, folded away: send format per app and the sticker receiving lab. */
@Composable
private fun AdvancedSection(catalog: StickerCatalog, change: ((StickerCatalog) -> StickerCatalog) -> Unit) {
    val context = LocalContext.current
    var open by rememberSaveable { mutableStateOf(false) }
    TextButton(onClick = { open = !open }) {
        Text(stringResource(R.string.sticker_advanced) + if (open) "  ▲" else "  ▼")
    }
    if (!open) return
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Surface(shape = RoundedCornerShape(16.dp), tonalElevation = 2.dp, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.sticker_lab_title), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.sticker_lab_hint), style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = {
                    context.startActivity(android.content.Intent(context, StickerLabActivity::class.java))
                }) { Text(stringResource(R.string.sticker_lab_open)) }
            }
        }
        // Plektra VU (F0): đo Cursor assistant của Unihertz; giữ lại để chẩn đoán.
        Surface(shape = RoundedCornerShape(16.dp), tonalElevation = 2.dp, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Khảo sát Cursor assistant (F0)", style = MaterialTheme.typography.titleSmall)
                Text("Ghi phím, con trỏ dời và chạm trên bàn phím cảm ứng, để chẩn đoán.", style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = {
                    context.startActivity(android.content.Intent(context, rocks.pkb.plektra.cursor.CursorProbeActivity::class.java))
                }) { Text("Mở màn hình đo") }
            }
        }
        SendFormatCard(catalog, change)
    }
}

