package rocks.pkb.plektra.stickers

import android.net.Uri
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import rocks.pkb.plektra.backup.BackupManager
import rocks.pkb.plektra.backup.BackupResult
import rocks.pkb.plektra.backup.RestoreInspectionResult
import rocks.pkb.plektra.backup.RestoreManager
import rocks.pkb.plektra.backup.RestoreResult

/** Batch D: stickers go through Plektra's backup and come back whole. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class StickerBackupTest {

    private val context get() = RuntimeEnvironment.getApplication()
    private val store get() = StickerStore(context)

    @Before
    fun setUp() {
        store.directory.deleteRecursively()
        rocks.pkb.plektra.SettingsManager.getPreferences(context).edit().clear().commit()
    }

    private fun bytes(name: String) = "picture of $name".toByteArray() + ByteArray(name.length * 7) { it.toByte() }

    /** A sticker with all its files: picture, first frame, source picture and painted mask. */
    private fun addSticker(id: String, setId: String = StickerCatalog.UNSORTED_SET_ID, animated: Boolean = false): Sticker {
        val sticker = Sticker(
            id = id, setId = setId,
            file = if (animated) "$id.gif" else "$id.png",
            stillFile = if (animated) "$id-still.png" else null,
            width = 300, height = 200, tags = listOf("mèo", "vui"), addedAt = 42,
            sourceFile = "$id-src.jpg", maskFile = "$id-mask.png",
            edits = StickerEdits(removeBackground = true, frame = StickerEdits.Frame.OUTLINE, saturation = 140),
            messengerMode = MessengerPrep.Mode.FRAME.id,
        )
        listOfNotNull(sticker.file, sticker.stillFile, sticker.sourceFile, sticker.maskFile).forEach {
            store.directory.mkdirs()
            store.file(it).writeBytes(bytes(it))
        }
        store.update { it.copy(stickers = it.stickers + sticker) }
        return sticker
    }

    private fun backup(): File {
        val archive = File(context.cacheDir, "stickers-backup-${System.nanoTime()}.zip")
        assertTrue(runBlocking { BackupManager.createBackup(context, Uri.fromFile(archive)) } is BackupResult.Success)
        return archive
    }

    private fun restore(archive: File, mode: StickerBackup.Mode? = null) =
        assertTrue(runBlocking { RestoreManager.restore(context, Uri.fromFile(archive), stickerMode = mode) } is RestoreResult.Success)

    @Test
    fun `backup then delete everything then restore loses nothing`() {
        val a = addSticker("a1")
        val b = addSticker("b2", setId = "set-cats", animated = true)
        store.update {
            it.copy(
                sets = it.sets + StickerSet("set-cats", "Mèo"),
                favorites = listOf("b2", "a1"),
                lastSentId = "a1",
                recent = listOf("a1", "b2"),
                sendSize = 512,
                sendFormats = mapOf("com.zing.zalo" to "jpeg"),
                limitedApps = listOf(StickerCatalog.MESSENGER_PACKAGE, "org.telegram.messenger"),
                messengerScale = 70,
                frameStyle = StickerFrames.Style.LACE.id,
                frameLine = 0xFF112233.toInt(),
                lastBatchEdits = StickerEdits(removeBackground = true, outlineWidth = 9),
            )
        }
        val before = store.load()
        val archive = backup()

        store.directory.deleteRecursively()
        assertTrue(store.load().stickers.isEmpty())

        restore(archive)
        assertEquals(before, store.load())
        listOf(a, b).flatMap { listOfNotNull(it.file, it.stillFile, it.sourceFile, it.maskFile) }.forEach {
            assertArrayEquals(it, bytes(it), store.file(it).readBytes())
        }
    }

    @Test
    fun `the restore screen learns how many stickers the backup has`() {
        addSticker("a1"); addSticker("b2")
        val archive = backup()
        val inspection = runBlocking { RestoreManager.inspect(context, Uri.fromFile(archive)) }
        assertEquals(2, (inspection as RestoreInspectionResult.Success).stickerCount)
    }

    @Test
    fun `merge adds the missing stickers and keeps this phone's settings`() {
        addSticker("a1")
        store.update { it.copy(favorites = listOf("a1"), messengerScale = 80) }
        val archive = backup()

        store.directory.deleteRecursively()
        addSticker("local")
        store.update { it.copy(favorites = listOf("local"), messengerScale = 45) }

        restore(archive, StickerBackup.Mode.MERGE)
        val catalog = store.load()
        assertEquals(listOf("local", "a1"), catalog.stickers.map { it.id })
        assertEquals(listOf("local", "a1"), catalog.favorites)
        assertEquals(45, catalog.messengerScale)
        assertTrue(store.file("a1-src.jpg").isFile)
        assertTrue(store.file("local.png").isFile)
    }

    @Test
    fun `replace makes the stickers exactly the backup's`() {
        addSticker("a1")
        store.update { it.copy(messengerScale = 80) }
        val archive = backup()

        store.directory.deleteRecursively()
        addSticker("local")

        restore(archive, StickerBackup.Mode.REPLACE)
        val catalog = store.load()
        assertEquals(listOf("a1"), catalog.stickers.map { it.id })
        assertEquals(80, catalog.messengerScale)
        assertFalse(store.file("local.png").exists())
    }

    @Test
    fun `a backup without stickers leaves the phone's stickers alone`() {
        rocks.pkb.plektra.SettingsManager.setVietnameseTelexSpellCheckEnabled(context, false)
        val archive = backup() // settings only, no sticker folder yet
        addSticker("local")
        restore(archive)
        assertEquals(listOf("local"), store.load().stickers.map { it.id })
        assertTrue(store.file("local.png").isFile)
    }

    @Test
    fun `hundreds of stickers stay within the backup's file limit`() {
        repeat(400) { addSticker("s$it") }
        val archive = backup()
        store.directory.deleteRecursively()
        restore(archive)
        assertEquals(400, store.load().stickers.size)
        assertTrue(store.file("s399-mask.png").isFile)
    }

    @Test
    fun `merging by id never doubles a sticker`() {
        val one = Sticker(id = "x", setId = "s", file = "x.png", width = 1, height = 1)
        val two = Sticker(id = "y", setId = "t", file = "y.png", width = 1, height = 1)
        val local = StickerCatalog(stickers = listOf(one), favorites = listOf("x"))
        val backup = StickerCatalog(
            sets = StickerCatalog().sets + StickerSet("s", "S") + StickerSet("t", "T") + StickerSet("unused", "U"),
            stickers = listOf(one, two),
            favorites = listOf("y", "x"),
        )
        val merged = StickerBackup.merge(local, backup)
        assertEquals(listOf("x", "y"), merged.stickers.map { it.id })
        assertEquals(listOf("x", "y"), merged.favorites)
        assertEquals(listOf(StickerCatalog.UNSORTED_SET_ID, "t"), merged.sets.map { it.id })
    }
}
