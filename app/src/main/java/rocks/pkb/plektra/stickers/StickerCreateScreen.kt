package rocks.pkb.plektra.stickers

import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rocks.pkb.plektra.PlektraSettingsHeader
import rocks.pkb.plektra.R
import rocks.pkb.plektra.stickers.BackgroundRemoval.Problem

/**
 * Makes a sticker from a photo: removes the background on the device, then shows the result on
 * a checkerboard. Save, Try again (remove the background again), Keep the photo whole, and a
 * white border (on by default). The sticker is cropped close to the subject, at most 512 px,
 * saved as PNG in the chosen set with its tags.
 */
@Composable
internal fun StickerCreateScreen(
    photoUri: Uri,
    store: StickerStore,
    catalog: StickerCatalog,
    initialSetId: String,
    onCreateSet: (String) -> String,
    onSaved: () -> Unit,
    onCancel: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    BackHandler(onBack = onCancel)

    var photo by remember { mutableStateOf<Bitmap?>(null) }
    var photoError by remember { mutableStateOf<String?>(null) }
    var keepWhole by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    var removal by remember { mutableStateOf<BackgroundRemoval?>(null) }
    var downloading by remember { mutableStateOf(false) }
    var outline by remember { mutableStateOf(true) }
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    var noSubject by remember { mutableStateOf(false) }
    var setId by remember { mutableStateOf(initialSetId) }
    var choosingSet by remember { mutableStateOf(false) }
    var tags by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }

    LaunchedEffect(photoUri) {
        try {
            photo = withContext(Dispatchers.IO) { store.decodePhoto(photoUri) }
        } catch (e: Exception) {
            Log.w(StickerSender.TAG, "Photo unreadable", e)
            photoError = e.message ?: e.javaClass.simpleName
        }
    }
    // Remove the background, again on "Try again".
    LaunchedEffect(photo, attempt) {
        val source = photo ?: return@LaunchedEffect
        removal = null
        downloading = false
        removal = withContext(Dispatchers.Default) {
            BackgroundRemover.remove(context, source) { downloading = true }
        }
        downloading = false
    }
    // The sticker shown and saved: cut out or whole, with or without border.
    val source: Bitmap? = if (keepWhole) photo else (removal as? BackgroundRemoval.Done)?.foreground
    LaunchedEffect(source, outline) {
        preview = null
        noSubject = false
        val input = source ?: return@LaunchedEffect
        val made = withContext(Dispatchers.Default) { StickerMaker.make(input, outline) }
        preview = made
        noSubject = made == null
    }

    val working = photo != null && !keepWhole && removal == null
    val failure = (removal as? BackgroundRemoval.Failed)?.takeIf { !keepWhole }
    val savedText = stringResource(R.string.sticker_create_saved)

    Scaffold(topBar = { PlektraSettingsHeader(title = stringResource(R.string.sticker_create_title), onBack = onCancel) }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(16.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Checkerboard(Modifier.fillMaxSize())
                val shown = preview
                when {
                    photoError != null -> Message(stringResource(R.string.sticker_create_photo_error, photoError!!))
                    shown != null -> Image(
                        bitmap = shown.asImageBitmap(),
                        contentDescription = stringResource(R.string.sticker_create_preview),
                        modifier = Modifier.fillMaxSize().padding(12.dp),
                    )
                    failure != null -> Message(problemText(failure))
                    noSubject -> Message(stringResource(R.string.sticker_create_no_subject))
                    else -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        Spacer(Modifier.height(8.dp))
                        Text(
                            stringResource(
                                if (downloading) R.string.sticker_create_downloading else R.string.sticker_create_working
                            ),
                            color = Color.Black,
                        )
                    }
                }
            }
            Text(stringResource(R.string.sticker_create_on_device), style = MaterialTheme.typography.bodySmall)

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { keepWhole = false; attempt++ },
                    enabled = photo != null && !working,
                    modifier = Modifier.weight(1f),
                ) { Text(stringResource(R.string.sticker_create_retry)) }
                OutlinedButton(
                    onClick = { keepWhole = true },
                    enabled = photo != null && !keepWhole,
                    modifier = Modifier.weight(1f),
                ) { Text(stringResource(R.string.sticker_create_keep_whole)) }
            }
            Row(
                Modifier.fillMaxWidth().clickable { outline = !outline }.padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.sticker_create_outline), Modifier.weight(1f))
                Switch(checked = outline, onCheckedChange = { outline = it })
            }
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
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 24.dp)) {
                OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f)) {
                    Text(stringResource(android.R.string.cancel))
                }
                Button(
                    onClick = {
                        val sticker = preview ?: return@Button
                        saving = true
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) { store.saveMade(sticker, setId, listOf(tags)) }
                                Toast.makeText(context, savedText, Toast.LENGTH_SHORT).show()
                                onSaved()
                            } catch (e: Exception) {
                                Log.w(StickerSender.TAG, "Sticker not saved", e)
                                Toast.makeText(context, e.message ?: e.javaClass.simpleName, Toast.LENGTH_LONG).show()
                                saving = false
                            }
                        }
                    },
                    enabled = preview != null && !saving,
                    modifier = Modifier.weight(1f),
                ) { Text(stringResource(R.string.sticker_create_save)) }
            }
        }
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
    Text(
        text,
        color = Color.Black,
        textAlign = TextAlign.Center,
        modifier = Modifier.padding(24.dp),
    )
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
                if ((row + column) % 2 == 0) {
                    drawRect(Color(0xFFDDDDDD), Offset(column * cell, row * cell), Size(cell, cell))
                }
            }
        }
    }
}
