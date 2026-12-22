package rocks.pkb.plektra.stickers

import android.content.Context
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import rocks.pkb.plektra.backup.ZipHelper

/**
 * Plektra VU, batch D: stickers in Plektra's own backup and restore.
 *
 * In the backup archive the folder `stickers/` holds `catalog.json` (sets, tags, favourites, edit
 * settings, Messenger settings and the per-sticker mode) and the sticker folder's pictures packed in
 * `part-N.zip` files (the pictures, GIF first frames, source pictures and painted masks). The parts
 * keep the archive under Plektra's 1 024-entry limit whatever the number of stickers. The `send/`
 * folder is a cache and is not saved: it is made again when a sticker is sent.
 *
 * Restoring onto a phone without stickers puts the backup in place. Onto a phone with stickers the
 * user chooses: [Mode.MERGE] adds the stickers the phone lacks and keeps this phone's settings;
 * [Mode.REPLACE] makes the sticker folder exactly the backup's.
 */
object StickerBackup {
    /** The folder in the backup archive, and the sticker folder in the app's files. */
    const val DIRECTORY = StickerStore.DIRECTORY
    private const val TAG = "StickerBackup"
    private const val CATALOG = "catalog.json"
    private const val PART_BYTES = 40L * 1024 * 1024
    private val PART_NAME = Regex("part-\\d{1,4}\\.zip")
    /** A file of the sticker folder: a flat, plain name, never a path. */
    private val FILE_NAME = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,127}")
    private val PART_LIMITS = ZipHelper.ArchiveLimits(
        maxEntries = 20_000,
        maxEntryBytes = 64L * 1024 * 1024,
        maxTotalBytes = 2L * 1024 * 1024 * 1024,
    )

    enum class Mode { MERGE, REPLACE }

    /** Stickers on this phone. */
    fun localCount(context: Context): Int = StickerStore(context).load().stickers.size

    /** Writes the stickers to [destination]; the archive paths written, for the backup's list. */
    fun snapshot(context: Context, destination: File): List<String> {
        val store = StickerStore(context)
        val catalogFile = store.file(CATALOG)
        if (!catalogFile.exists()) return emptyList()
        val catalog = store.load()
        destination.mkdirs()
        File(destination, CATALOG).writeText(catalog.toJson())
        val components = mutableListOf("$DIRECTORY/$CATALOG")

        val files = catalog.stickers.flatMap(::filesOf).distinct().map(store::file).filter { it.isFile }
        var part: ZipOutputStream? = null
        var partBytes = 0L
        var partNumber = 0
        try {
            files.forEach { file ->
                if (part == null || partBytes + file.length() > PART_BYTES) {
                    part?.close()
                    partNumber++
                    val name = "part-$partNumber.zip"
                    part = ZipOutputStream(FileOutputStream(File(destination, name)))
                    components += "$DIRECTORY/$name"
                    partBytes = 0
                }
                part!!.putNextEntry(ZipEntry(file.name))
                file.inputStream().use { it.copyTo(part!!) }
                part!!.closeEntry()
                partBytes += file.length()
            }
        } finally {
            part?.close()
        }
        return components
    }

    /** Stickers in a backup's sticker folder, 0 for a backup without stickers. */
    fun count(backupDir: File): Int = readCatalog(backupDir)?.stickers?.size ?: 0

    /** Checks a backup's sticker folder before anything is restored; the number of stickers. */
    fun validate(backupDir: File): Int {
        if (!backupDir.exists()) return 0
        backupDir.listFiles().orEmpty().forEach {
            require(it.isFile && (it.name == CATALOG || PART_NAME.matches(it.name))) {
                "Unexpected file in the sticker backup: ${it.name}"
            }
        }
        val catalog = requireNotNull(readCatalog(backupDir)) { "The sticker backup has no readable catalog" }
        catalog.stickers.flatMap(::filesOf).forEach {
            require(FILE_NAME.matches(it)) { "Invalid sticker file name in backup: $it" }
        }
        return catalog.stickers.size
    }

    /**
     * Restores the stickers of [backupDir]. [mode] null: replace when this phone has no stickers,
     * merge otherwise (nothing on the phone is ever removed unasked). Returns the files written.
     */
    fun restore(context: Context, backupDir: File, mode: Mode?): List<String> {
        val backup = readCatalog(backupDir) ?: return emptyList()
        val store = StickerStore(context)
        val local = store.load()
        val chosen = mode ?: if (local.stickers.isEmpty()) Mode.REPLACE else Mode.MERGE

        val staging = File(backupDir, "unpacked").apply { deleteRecursively(); mkdirs() }
        backupDir.listFiles().orEmpty().filter { PART_NAME.matches(it.name) }.sortedBy { it.name }.forEach { part ->
            part.inputStream().use { ZipHelper.unzipWithLimits(it, staging, PART_LIMITS) }
        }
        staging.walkTopDown().filter { it.isFile }.forEach {
            require(it.parentFile == staging && FILE_NAME.matches(it.name)) { "Invalid file in the sticker backup" }
        }
        // A sticker whose picture is missing from the backup cannot be shown: it is left out.
        val usable = backup.copy(stickers = backup.stickers.filter { File(staging, it.file).isFile }).withoutDangling()
        val dropped = backup.stickers.size - usable.stickers.size
        if (dropped > 0) Log.w(TAG, "$dropped sticker(s) without their picture left out of the restore")

        val restored = mutableListOf<String>()
        val result = when (chosen) {
            Mode.REPLACE -> {
                val folder = store.directory
                check(!folder.exists() || folder.deleteRecursively()) { "Unable to clear the sticker folder" }
                folder.mkdirs()
                usable
            }
            Mode.MERGE -> merge(local, usable)
        }
        val localIds = if (chosen == Mode.MERGE) local.stickers.map { it.id }.toSet() else emptySet()
        usable.stickers.filter { it.id !in localIds }.flatMap(::filesOf).distinct().forEach { name ->
            val source = File(staging, name)
            if (!source.isFile) return@forEach // an optional file (source, mask) the backup lacks
            source.copyTo(store.file(name), overwrite = true)
            restored += "$DIRECTORY/$name"
        }
        store.update { result }
        restored += "$DIRECTORY/$CATALOG"
        staging.deleteRecursively()
        return restored
    }

    /**
     * Adds what [backup] has and [local] lacks: stickers and sets by id, favourites after the
     * phone's own. Everything else (send size, formats, Messenger frame and size, recent lists)
     * stays as set on this phone.
     */
    internal fun merge(local: StickerCatalog, backup: StickerCatalog): StickerCatalog {
        val localIds = local.stickers.map { it.id }.toSet()
        val added = backup.stickers.filter { it.id !in localIds }
        val localSets = local.sets.map { it.id }.toSet()
        val usedSets = added.map { it.setId }.toSet()
        val sets = local.sets + backup.sets.filter { it.id !in localSets && it.id in usedSets }
        val stickers = local.stickers + added
        val ids = stickers.map { it.id }.toSet()
        return local.copy(
            sets = sets,
            stickers = stickers,
            favorites = (local.favorites + backup.favorites).distinct().filter { it in ids },
        )
    }

    /** Favourites, recent and "send again" only name stickers that exist. */
    private fun StickerCatalog.withoutDangling(): StickerCatalog {
        val ids = stickers.map { it.id }.toSet()
        val setIds = sets.map { it.id }.toSet()
        return copy(
            stickers = stickers.map { if (it.setId in setIds) it else it.copy(setId = StickerCatalog.UNSORTED_SET_ID) },
            favorites = favorites.filter { it in ids },
            recent = recent.filter { it in ids },
            lastSentId = lastSentId?.takeIf { it in ids },
        )
    }

    private fun filesOf(sticker: Sticker): List<String> =
        listOfNotNull(sticker.file, sticker.stillFile, sticker.sourceFile, sticker.maskFile)

    private fun readCatalog(backupDir: File): StickerCatalog? {
        val file = File(backupDir, CATALOG)
        if (!file.isFile) return null
        return try {
            StickerCatalog.fromJson(file.readText())
        } catch (e: Exception) {
            throw IOException("The sticker backup catalog is unreadable", e)
        }
    }
}
