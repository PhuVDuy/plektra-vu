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
    fun totalBytes(): Long = directory.listFiles()?.sumOf { it.length() } ?: 0L

    fun deleteFiles(sticker: Sticker) {
        file(sticker.file).delete()
        sticker.stillFile?.let { file(it).delete() }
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
        val bitmap = decodeFitted(bytes)
        val name = "$id.png"
        writePng(bitmap, file(name))
        return added(Sticker(id, setId, name, null, bitmap.width, bitmap.height, addedAt = System.currentTimeMillis()))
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

    /** Saves a sticker made in the app (already cropped and at most 512 px) as PNG in [setId]. */
    fun saveMade(bitmap: Bitmap, setId: String, tags: List<String>): Sticker {
        directory.mkdirs()
        val id = UUID.randomUUID().toString()
        val name = "$id.png"
        writePng(bitmap, file(name))
        val sticker = Sticker(id, setId, name, null, bitmap.width, bitmap.height, addedAt = System.currentTimeMillis())
        update { it.addSticker(sticker).setTags(id, tags) }
        return sticker
    }

    private fun added(sticker: Sticker): ImportResult {
        update { it.addSticker(sticker) }
        return ImportResult.Added(sticker)
    }

    private fun decodeFitted(bytes: ByteArray): Bitmap {
        val source = ImageDecoder.createSource(java.nio.ByteBuffer.wrap(bytes))
        return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            val (width, height) = StickerImages.fitWithin(info.size.width, info.size.height)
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
        private const val CATALOG = "catalog.json"
        private val LOCK = Any()
    }
}
