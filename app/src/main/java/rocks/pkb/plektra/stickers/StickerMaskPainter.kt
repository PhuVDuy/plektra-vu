package rocks.pkb.plektra.stickers

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import rocks.pkb.plektra.PlektraSettingsHeader
import rocks.pkb.plektra.R

/** Red, shown faintly over what the brush has removed. */
private const val REMOVED_RGB = 0xE53935
private const val REMOVED_MAX_ALPHA = 150
private const val MAX_ZOOM = 8f

/**
 * Paints the background mask by hand over the [source] picture: one finger paints with the
 * Erase or Restore brush, two fingers zoom and move. What will be removed is tinted red; "Show
 * result" shows the cut-out on a checkerboard. Only the mask changes, never the picture.
 */
@Composable
internal fun StickerMaskPainter(
    source: Bitmap,
    initialMask: ByteArray,
    onDone: (ByteArray) -> Unit,
    onCancel: () -> Unit,
) {
    val width = source.width
    val height = source.height
    val mask = remember { initialMask.copyOf() }
    val history = remember { MaskHistory() }
    val sourceImage = remember(source) { source.asImageBitmap() }
    val overlay = remember { Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888) }
    val overlayImage = remember { overlay.asImageBitmap() }
    var version by remember { mutableIntStateOf(0) }
    var erase by remember { mutableStateOf(true) }
    var brushDp by remember { mutableFloatStateOf(24f) }
    var showResult by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<ImageBitmap?>(null) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var touch by remember { mutableStateOf<Offset?>(null) }
    val brushPx = with(LocalDensity.current) { brushDp.dp.toPx() }

    fun refreshOverlay(dirty: MaskBrush.Dirty?) {
        val area = dirty ?: MaskBrush.Dirty(0, 0, width, height)
        val w = area.right - area.left
        val h = area.bottom - area.top
        if (w <= 0 || h <= 0) return
        val pixels = IntArray(w * h)
        for (y in 0 until h) {
            val row = (area.top + y) * width + area.left
            for (x in 0 until w) {
                val kept = mask[row + x].toInt() and 0xFF
                pixels[y * w + x] = (((255 - kept) * REMOVED_MAX_ALPHA / 255) shl 24) or REMOVED_RGB
            }
        }
        overlay.setPixels(pixels, 0, w, area.left, area.top, w, h)
        version++
    }
    fun replaceMask(bytes: ByteArray) {
        System.arraycopy(bytes, 0, mask, 0, mask.size)
        refreshOverlay(null)
    }
    LaunchedEffect(Unit) { refreshOverlay(null) }
    LaunchedEffect(showResult, version) {
        if (!showResult) return@LaunchedEffect
        val snapshot = mask.copyOf()
        result = withContext(Dispatchers.Default) {
            val pixels = IntArray(width * height)
            source.getPixels(pixels, 0, width, 0, 0, width, height)
            val cut = StickerEffects.applyMask(pixels, IntArray(snapshot.size) { snapshot[it].toInt() and 0xFF })
            Bitmap.createBitmap(cut, width, height, Bitmap.Config.ARGB_8888).asImageBitmap()
        }
    }

    // Picture ↔ screen: the picture is fitted in the canvas, then zoomed by [zoom] and moved by [offset].
    fun fit(): Float = if (canvasSize.width == 0) 1f else min(canvasSize.width.toFloat() / width, canvasSize.height.toFloat() / height)
    fun center() = Offset(canvasSize.width / 2f, canvasSize.height / 2f)
    fun toPicture(screen: Offset): Offset {
        val scale = fit() * zoom
        val local = (screen - center() - offset) / scale
        return Offset(local.x + width / 2f, local.y + height / 2f)
    }
    fun pictureRadius() = brushPx / (fit() * zoom)

    BackHandler(onBack = onCancel)
    Scaffold(
        topBar = {
            PlektraSettingsHeader(
                title = stringResource(R.string.sticker_paint_title),
                onBack = onCancel,
                actions = {
                    version.let { } // undo/redo availability follows each stroke
                    IconButton(onClick = { history.undo(mask)?.let(::replaceMask) }, enabled = history.canUndo) {
                        Icon(Icons.AutoMirrored.Filled.Undo, stringResource(R.string.sticker_paint_undo))
                    }
                    IconButton(onClick = { history.redo(mask)?.let(::replaceMask) }, enabled = history.canRedo) {
                        Icon(Icons.AutoMirrored.Filled.Redo, stringResource(R.string.sticker_paint_redo))
                    }
                    TextButton(onClick = { onDone(mask.copyOf()) }) { Text(stringResource(R.string.sticker_paint_done)) }
                },
            )
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FilterChip(selected = erase, onClick = { erase = true }, label = { Text(stringResource(R.string.sticker_paint_erase)) })
                    FilterChip(selected = !erase, onClick = { erase = false }, label = { Text(stringResource(R.string.sticker_paint_restore)) })
                    Slider(
                        value = brushDp,
                        onValueChange = { brushDp = it },
                        valueRange = 4f..60f,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = { showResult = !showResult }) {
                        Icon(
                            if (showResult) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                            stringResource(R.string.sticker_paint_show_result),
                        )
                    }
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            Canvas(
                Modifier.fillMaxSize()
                    .onSizeChanged { canvasSize = it }
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            var twoFingers = false
                            var last = toPicture(down.position)
                            history.record(mask)
                            touch = down.position
                            refreshOverlay(MaskBrush.dab(mask, width, height, last.x, last.y, pictureRadius(), erase))
                            while (true) {
                                val event = awaitPointerEvent()
                                val pressed = event.changes.filter { it.pressed }
                                if (pressed.isEmpty()) break
                                if (pressed.size >= 2) {
                                    if (!twoFingers) {
                                        // A second finger: this was a zoom, not a stroke.
                                        twoFingers = true
                                        touch = null
                                        history.dropLast()?.let(::replaceMask)
                                    }
                                    val factor = event.calculateZoom()
                                    val centroid = event.calculateCentroid(useCurrent = true)
                                    val newZoom = (zoom * factor).coerceIn(1f, MAX_ZOOM)
                                    val applied = newZoom / zoom
                                    offset = centroid + (center() + offset - centroid) * applied - center() + event.calculatePan()
                                    zoom = newZoom
                                    event.changes.forEach { it.consume() }
                                } else if (!twoFingers) {
                                    val position = pressed.first().position
                                    val point = toPicture(position)
                                    touch = position
                                    refreshOverlay(MaskBrush.line(mask, width, height, last.x, last.y, point.x, point.y, pictureRadius(), erase))
                                    last = point
                                    pressed.first().consume()
                                }
                            }
                            touch = null
                            version++
                        }
                    }
            ) {
                version.let { } // redraw after each brush step
                val scale = fit() * zoom
                val topLeft = center() + offset - Offset(width * scale / 2f, height * scale / 2f)
                if (showResult) drawCheckerboard(12.dp.toPx()) else drawRect(Color(0xFF303030))
                withTransform({
                    translate(topLeft.x, topLeft.y)
                    scale(scale, scale, pivot = Offset.Zero)
                }) {
                    val shown = result
                    if (showResult && shown != null) {
                        drawImage(shown)
                    } else {
                        drawImage(sourceImage)
                        drawImage(overlayImage)
                    }
                }
                touch?.let { point ->
                    drawCircle(Color.Black, brushPx, point, style = Stroke(3.dp.toPx()))
                    drawCircle(Color.White, brushPx, point, style = Stroke(1.5.dp.toPx()))
                }
            }
            Text(
                stringResource(R.string.sticker_paint_hint),
                style = MaterialTheme.typography.labelSmall,
                color = Color.White,
                modifier = Modifier.align(Alignment.TopCenter).padding(6.dp),
            )
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawCheckerboard(cell: Float) {
    drawRect(Color.White)
    val columns = (size.width / cell).toInt() + 1
    val rows = (size.height / cell).toInt() + 1
    for (row in 0 until rows) {
        for (column in 0 until columns) {
            if ((row + column) % 2 == 0) drawRect(Color(0xFFDDDDDD), Offset(column * cell, row * cell), Size(cell, cell))
        }
    }
}
