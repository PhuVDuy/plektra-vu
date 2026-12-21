package rocks.pkb.plektra.stickers

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.Log
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

/**
 * The sticker library on disk: files/stickers/ holds the pictures (PNG, or GIF plus a PNG of
 * its first frame) and catalog.json. Private to the app; pictures leave it only as content URIs
 * granted to the app a sticker is sent to.
 */
internal class StickerStore(context: Context) {
    private val appContext = context.applicationContext
    val directory: File = File(appContext.filesDir, DIRECTORY)
    private val catalogFile = File(directory, CATALOG)

    fun load(): StickerCatalog = synchronized(LOCK) {
        if (!catalogFile.exists()) return StickerCatalog()
        return try {
            StickerCatalog.fromJson(catalogFile.readText())
        } catch (e: Exception) {
            Log.e(StickerSender.TAG, "Sticker catalog unreadable", e)
            StickerCatalog()
        }
    }

    /** Applies [change] to the stored catalog and saves the result. */
    fun update(change: (StickerCatalog) -> StickerCatalog): StickerCatalog = synchronized(LOCK) {
        val updated = change(load())
        save(updated)
        updated
    }

    fun file(name: String): File = File(directory, name)

    /** A content URI another app may read once it is granted. */
    fun uriFor(name: String): Uri =
        FileProvider.getUriForFile(appContext, "${appContext.packageName}.fileprovider", file(name))

    /** Bytes used by every sticker file and the catalog. */
    fun totalBytes(): Long = directory.listFiles()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L

    /** Bytes used by source pictures and background masks (part of [totalBytes]). */
    fun sourceBytes(): Long =
        directory.listFiles()?.filter { isSourceName(it.name) }?.sumOf { it.length() } ?: 0L

    fun deleteFiles(sticker: Sticker) {
        file(sticker.file).delete()
        sticker.stillFile?.let { file(it).delete() }
        sticker.sourceFile?.let { file(it).delete() }
        sticker.maskFile?.let { file(it).delete() }
        File(directory, SEND_DIRECTORY).listFiles()?.filter { it.name.startsWith(sticker.id) }?.forEach { it.delete() }
        File(directory, "$SEND_DIRECTORY/$MESSENGER_DIRECTORY").listFiles()
            ?.filter { it.name.startsWith(sticker.id) }?.forEach { it.delete() }
    }

    /**
     * The file to send for picture [name] at [maxSide]: the picture itself when it is no
     * larger, else a smaller copy in send/, made once and again when the picture changes.
     */
    fun sendCopy(name: String, maxSide: Int): String {
        val source = file(name)
        val gif = name.endsWith(".gif")
        val (width, height) = if (gif) GifScaler.size(source.readBytes()) ?: return name else pngSize(source) ?: return name
        if (maxOf(width, height) <= maxSide) return name
        val copyName = "$SEND_DIRECTORY/${name.substringBeforeLast('.')}-$maxSide.${if (gif) "gif" else "png"}"
        val copy = file(copyName)
        if (copy.exists() && copy.lastModified() >= source.lastModified()) return copyName
        copy.parentFile?.mkdirs()
        if (gif) {
            copy.writeBytes(GifScaler.fitWithin(source.readBytes(), maxSide))
        } else {
            val small = ImageDecoder.decodeBitmap(ImageDecoder.createSource(source)) { decoder, info, _ ->
                val (w, h) = StickerImages.fitWithin(info.size.width, info.size.height, maxSide)
                decoder.setTargetSize(w, h)
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
            writePng(small, copy)
            small.recycle()
        }
        return copyName
    }

    /**
     * The still picture of [pngName] at [maxSide] in [format]: the PNG send copy itself, or a
     * copy encoded from it, made once and again when the sticker changes.
     */
    fun sendFile(pngName: String, maxSide: Int, format: SendFormat): String {
        if (format.square) return squareFile(pngName, format)
        val pngCopy = sendCopy(pngName, maxSide)
        if (format == SendFormat.PNG) return pngCopy
        val source = file(pngName)
        val name = "$SEND_DIRECTORY/${pngName.substringBeforeLast('.')}-$maxSide.${format.extension}"
        val target = file(name)
        if (target.exists() && target.lastModified() >= source.lastModified()) return name
        target.parentFile?.mkdirs()
        val bitmap = android.graphics.BitmapFactory.decodeFile(file(pngCopy).path)
            ?: error("không đọc được ${pngCopy}")
        target.writeBytes(StickerFormats.encode(bitmap, format))
        bitmap.recycle()
        return name
    }

    /** Writes picture [index] of a Messenger trial set, replacing the last set's; returns its name. */
    /** The picture for an app in [StickerCatalog.limitedApps], and how it was made. */
    class MessengerFile(
        val name: String,
        val kind: MessengerPrep.Kind,
        val width: Int,
        val height: Int,
        val colours: Int,
        val bytes: Long,
        val reason: String,
        /** The same padded picture as a JPEG on white, to compare; 0 for a framed one. */
        val jpegBytes: Int,
    )

    /**
     * Made from the sticker's still picture with the catalog's Messenger settings and the
     * sticker's own choice; kept in send/messenger/ and made again when any of them changes.
     * Slow the first time: call it off the main thread.
     */
    fun messengerFile(sticker: Sticker, catalog: StickerCatalog): MessengerFile {
        val source = file(sticker.pngFile)
        val mode = MessengerPrep.Mode.fromId(sticker.messengerMode)
        val spec = catalog.frameSpec
        val key = listOf(
            mode.id, catalog.messengerScale, spec.style.id, spec.backgroundColor, spec.lineColor, spec.line2Color,
            source.lastModified(), source.length(), CACHE_VERSION,
        ).joinToString("|").hashCode().toUInt().toString(16)
        val base = "$SEND_DIRECTORY/$MESSENGER_DIRECTORY/${sticker.id}-$key"
        val picture = file("$base.png")
        val info = file("$base.txt")
        if (picture.exists() && info.exists()) {
            runCatching { return readMessengerFile("$base.png", info.readLines()) }
        }
        val bitmap = android.graphics.BitmapFactory.decodeFile(source.path) ?: error("không đọc được ${sticker.pngFile}")
        val result = MessengerPrep.prepare(bitmap, mode, catalog.messengerScale, spec)
        val jpeg = if (result.kind == MessengerPrep.Kind.TRANSPARENT) MessengerPrep.jpegSizeOnWhite(bitmap, catalog.messengerScale) else 0
        bitmap.recycle()
        File(directory, "$SEND_DIRECTORY/$MESSENGER_DIRECTORY").apply { mkdirs() }
            .listFiles()?.filter { it.name.startsWith("${sticker.id}-") }?.forEach { it.delete() }
        picture.writeBytes(result.bytes)
        info.writeText(listOf(result.kind.name, result.width, result.height, result.colours, jpeg, result.reason).joinToString("\n"))
        return MessengerFile("$base.png", result.kind, result.width, result.height, result.colours,
            result.bytes.size.toLong(), result.reason, jpeg)
    }

    private fun readMessengerFile(name: String, lines: List<String>) = MessengerFile(
        name, MessengerPrep.Kind.valueOf(lines[0]), lines[1].toInt(), lines[2].toInt(), lines[3].toInt(),
        file(name).length(), lines.drop(5).joinToString(" "), lines[4].toInt(),
    )

    /** The still picture of [pngName] fitted into a transparent 512 square, as [format]. */
    private fun squareFile(pngName: String, format: SendFormat): String {
        val source = file(pngName)
        val name = "$SEND_DIRECTORY/${pngName.substringBeforeLast('.')}-${StickerFormats.SQUARE_SIDE}.${format.extension}"
        val target = file(name)
        if (target.exists() && target.lastModified() >= source.lastModified()) return name
        target.parentFile?.mkdirs()
        val bitmap = android.graphics.BitmapFactory.decodeFile(source.path) ?: error("không đọc được $pngName")
        val square = StickerFormats.squared(bitmap)
        target.writeBytes(StickerFormats.encode(square, format))
        square.recycle()
        bitmap.recycle()
        return name
    }

    private fun pngSize(source: File): Pair<Int, Int>? {
        val options = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(source.path, options)
        return if (options.outWidth > 0) options.outWidth to options.outHeight else null
    }

    /**
     * What the picture file [name] holds, to tell whether an app or the file shows a white
     * background: its size, whether it is stored with transparency, and the share of
     * pixels that are (partly) transparent.
     */
    data class PictureCheck(val width: Int, val height: Int, val hasAlpha: Boolean, val transparentShare: Float)

    fun checkPicture(name: String): PictureCheck? = runCatching {
        val bitmap = android.graphics.BitmapFactory.decodeFile(file(name).path) ?: return null
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        val transparent = pixels.count { (it ushr 24) < 255 }
        PictureCheck(bitmap.width, bitmap.height, bitmap.hasAlpha(), transparent.toFloat() / pixels.size.coerceAtLeast(1))
            .also { bitmap.recycle() }
    }.getOrNull()

    // ---- Non-destructive editing (batch C2) ----

    /**
     * The sticker with a source picture: stickers from before batch C2 get a copy of their PNG
     * as source, with no edits. GIFs are not editable and are returned as they are.
     */
    fun withSource(sticker: Sticker): Sticker {
        if (sticker.animated || sticker.sourceFile?.let { file(it).exists() } == true) return sticker
        val name = "${sticker.id}$SOURCE_SUFFIX.png"
        file(sticker.file).copyTo(file(name), overwrite = true)
        val updated = sticker.copy(sourceFile = name, maskFile = null, edits = StickerEdits())
        update { catalog -> catalog.updateSticker(sticker.id) { updated } }
        return updated
    }

    fun loadBitmap(name: String): Bitmap {
        val decoded = ImageDecoder.decodeBitmap(ImageDecoder.createSource(file(name))) { decoder, _, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        return if (decoded.config == Bitmap.Config.ARGB_8888) decoded
        else decoded.copy(Bitmap.Config.ARGB_8888, false).also { decoded.recycle() }
    }

    /** Writes a source picture of at most 1024 px: PNG if it has transparency, else JPEG. */
    fun writeSource(id: String, picture: Bitmap, forcePng: Boolean = false): String {
        directory.mkdirs()
        val (width, height) = StickerImages.fitWithin(picture.width, picture.height, SOURCE_MAX_SIDE)
        val sized = if (width == picture.width && height == picture.height) picture
            else Bitmap.createScaledBitmap(picture, width, height, true)
        val png = forcePng || hasTransparency(sized)
        val name = "$id$SOURCE_SUFFIX.${if (png) "png" else "jpg"}"
        val out = ByteArrayOutputStream()
        val format = if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
        if (!sized.compress(format, if (png) 100 else JPEG_QUALITY, out)) error("không lưu được ảnh gốc")
        file(name).writeBytes(out.toByteArray())
        if (sized !== picture) sized.recycle()
        return name
    }

    /** Saves the background mask (ML Kit's foreground, opacity only) of a sticker's source. */
    fun writeMask(id: String, foreground: Bitmap): String {
        val name = "$id$MASK_SUFFIX.png"
        val mask = StickerRenderer.maskFrom(foreground)
        writePng(mask, file(name))
        mask.recycle()
        return name
    }

    /** Writes the sticker computed from its source, and stores its edits. */
    fun saveRendered(sticker: Sticker, rendered: Bitmap, edits: StickerEdits, maskFile: String?): Sticker {
        writePng(rendered, file(sticker.file))
        val updated = sticker.copy(edits = edits, maskFile = maskFile, width = rendered.width, height = rendered.height)
        update { catalog -> catalog.updateSticker(sticker.id) { updated } }
        return updated
    }

    /** A new sticker made in the editor from [photo], with its source, mask and edits kept. */
    fun saveNew(
        photo: Bitmap,
        foreground: Bitmap?,
        rendered: Bitmap,
        edits: StickerEdits,
        setId: String,
        tags: List<String>,
    ): Sticker {
        directory.mkdirs()
        val id = UUID.randomUUID().toString()
        val name = "$id.png"
        val source = writeSource(id, photo)
        val mask = foreground?.let { writeMask(id, it) }
        writePng(rendered, file(name))
        val sticker = Sticker(
            id, setId, name, null, rendered.width, rendered.height,
            addedAt = System.currentTimeMillis(), sourceFile = source, maskFile = mask, edits = edits,
        )
        update { it.addSticker(sticker).setTags(id, tags) }
        return sticker
    }

    /** Copies a sticker (picture, source, mask, edits, tags) right after the original. */
    fun duplicate(sticker: Sticker): Sticker {
        val id = UUID.randomUUID().toString()
        fun copied(name: String?): String? = name?.let {
            val target = id + it.removePrefix(sticker.id)
            file(it).takeIf { f -> f.exists() }?.copyTo(file(target), overwrite = true)?.let { target }
        }
        val copy = sticker.copy(
            id = id,
            file = copied(sticker.file)!!,
            stillFile = copied(sticker.stillFile),
            sourceFile = copied(sticker.sourceFile),
            maskFile = copied(sticker.maskFile),
            addedAt = System.currentTimeMillis(),
        )
        update { it.insertAfter(sticker.id, copy) }
        return copy
    }

    private fun hasTransparency(bitmap: Bitmap): Boolean {
        if (!bitmap.hasAlpha()) return false
        val row = IntArray(bitmap.width)
        for (y in 0 until bitmap.height) {
            bitmap.getPixels(row, 0, bitmap.width, 0, y, bitmap.width, 1)
            if (row.any { (it ushr 24) < 255 }) return true
        }
        return false
    }

    sealed class ImportResult {
        data class Added(val sticker: Sticker) : ImportResult()
        data class Failed(val reason: String) : ImportResult()
    }

    /**
     * Copies the picture at [source] into the library, in [setId]. PNG, WebP and JPEG become a
     * PNG of at most 512 px; a GIF stays a GIF of at most 512 px, refused if still over ~2 MB.
     */
    fun import(source: Uri, setId: String): ImportResult {
        val bytes = try {
            readLimited(source)
        } catch (e: Exception) {
            return ImportResult.Failed(e.message ?: "không đọc được ảnh")
        } ?: return ImportResult.Failed("ảnh lớn hơn ${StickerImages.MAX_INPUT_BYTES / (1024 * 1024)} MB")

        val id = UUID.randomUUID().toString()
        directory.mkdirs()
        return try {
            when (StickerImages.sniff(bytes.copyOf(minOf(bytes.size, 16)))) {
                StickerImages.Format.GIF -> importGif(id, bytes, setId)
                StickerImages.Format.OTHER -> ImportResult.Failed("không phải ảnh PNG, WebP, JPG hay GIF")
                else -> importStill(id, bytes, setId)
            }
        } catch (e: Exception) {
            Log.w(StickerSender.TAG, "Sticker import failed", e)
            file("$id.png").delete()
            file("$id.gif").delete()
            ImportResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    private fun importStill(id: String, bytes: ByteArray, setId: String): ImportResult {
        val format = StickerImages.sniff(bytes.copyOf(minOf(bytes.size, 16)))
        val original = decodeFitted(bytes, SOURCE_MAX_SIDE)
        // The source picture: a PNG small enough is kept as it is, byte for byte.
        val source = if (format == StickerImages.Format.PNG && original.width * original.height == decodedArea(bytes)) {
            "$id$SOURCE_SUFFIX.png".also { file(it).writeBytes(bytes) }
        } else {
            writeSource(id, original, forcePng = format == StickerImages.Format.PNG)
        }
        val (width, height) = StickerImages.fitWithin(original.width, original.height)
        val bitmap = if (width == original.width && height == original.height) original
            else Bitmap.createScaledBitmap(original, width, height, true)
        val name = "$id.png"
        writePng(bitmap, file(name))
        return added(
            Sticker(id, setId, name, null, bitmap.width, bitmap.height, addedAt = System.currentTimeMillis(), sourceFile = source)
        )
    }

    /** Width × height of the picture in [bytes] at full size. */
    private fun decodedArea(bytes: ByteArray): Int {
        var area = -1
        runCatching {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(java.nio.ByteBuffer.wrap(bytes))) { decoder, info, _ ->
                area = info.size.width * info.size.height
                decoder.setTargetSize(1, 1)
            }
        }
        return area
    }

    private fun importGif(id: String, bytes: ByteArray, setId: String): ImportResult {
        val gif = GifScaler.fitWithin(bytes, StickerImages.MAX_SIDE)
        if (gif.size > StickerImages.MAX_GIF_BYTES) {
            return ImportResult.Failed(
                "GIF vẫn nặng ${StickerImages.formatSize(gif.size.toLong())} sau khi thu về 512 px " +
                    "(giới hạn ${StickerImages.formatSize(StickerImages.MAX_GIF_BYTES.toLong())}), không lưu"
            )
        }
        val (width, height) = GifScaler.size(gif)!!
        val still = decodeFitted(gif) // first frame
        val gifName = "$id.gif"
        val stillName = "$id.png"
        file(gifName).writeBytes(gif)
        writePng(still, file(stillName))
        return added(Sticker(id, setId, gifName, stillName, width, height, addedAt = System.currentTimeMillis()))
    }

    /**
     * Reads a photo to make a sticker from: at most [maxSide] px, turned upright, as a
     * software ARGB_8888 bitmap (what ML Kit and Bitmap.getPixels need).
     */
    fun decodePhoto(source: Uri, maxSide: Int = PHOTO_MAX_SIDE): Bitmap {
        val decoded = ImageDecoder.decodeBitmap(ImageDecoder.createSource(appContext.contentResolver, source)) { decoder, info, _ ->
            val (width, height) = StickerImages.fitWithin(info.size.width, info.size.height, maxSide)
            decoder.setTargetSize(width, height)
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        return if (decoded.config == Bitmap.Config.ARGB_8888) decoded
        else decoded.copy(Bitmap.Config.ARGB_8888, false).also { decoded.recycle() }
    }

    private fun added(sticker: Sticker): ImportResult {
        update { it.addSticker(sticker) }
        return ImportResult.Added(sticker)
    }

    private fun decodeFitted(bytes: ByteArray, maxSide: Int = StickerImages.MAX_SIDE): Bitmap {
        val source = ImageDecoder.createSource(java.nio.ByteBuffer.wrap(bytes))
        return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            val (width, height) = StickerImages.fitWithin(info.size.width, info.size.height, maxSide)
            decoder.setTargetSize(width, height)
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
    }

    private fun writePng(bitmap: Bitmap, target: File) {
        val out = ByteArrayOutputStream()
        if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) error("không lưu được PNG")
        target.writeBytes(out.toByteArray())
    }

    private fun readLimited(source: Uri): ByteArray? {
        val input = appContext.contentResolver.openInputStream(source) ?: error("không mở được ảnh")
        input.use {
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = it.read(buffer)
                if (read < 0) break
                out.write(buffer, 0, read)
                if (out.size() > StickerImages.MAX_INPUT_BYTES) return null
            }
            return out.toByteArray()
        }
    }

    private fun save(catalog: StickerCatalog) {
        directory.mkdirs()
        val temp = File(directory, "$CATALOG.tmp")
        temp.writeText(catalog.toJson())
        if (!temp.renameTo(catalogFile)) {
            catalogFile.delete()
            temp.renameTo(catalogFile)
        }
    }

    companion object {
        const val DIRECTORY = "stickers"
        /** Photos for background removal are read at this size, then cropped to the subject. */
        const val PHOTO_MAX_SIDE = 1280
        /** Source pictures kept for editing are at most this size. */
        const val SOURCE_MAX_SIDE = 1024
        private const val JPEG_QUALITY = 90
        private const val SOURCE_SUFFIX = "-src"
        private const val MASK_SUFFIX = "-mask"
        /** Smaller copies made for sending, at the size chosen in settings. */
        private const val SEND_DIRECTORY = "send"
        private const val MESSENGER_DIRECTORY = "messenger"
        /** Raise when [MessengerPrep] makes different pictures, so cached ones are made again. */
        private const val CACHE_VERSION = 1

        fun isSourceName(name: String): Boolean = SOURCE_SUFFIX + "." in name || MASK_SUFFIX + "." in name
        private const val CATALOG = "catalog.json"
        private val LOCK = Any()
    }
}
