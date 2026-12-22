package rocks.pkb.plektra.stickers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import rocks.pkb.plektra.stickers.StickerCatalog.Companion.UNSORTED_SET_ID

class StickerCatalogTest {

    private fun sticker(id: String, setId: String = UNSORTED_SET_ID, gif: Boolean = false) = Sticker(
        id = id,
        setId = setId,
        file = if (gif) "$id.gif" else "$id.png",
        stillFile = if (gif) "$id.png" else null,
        width = 512,
        height = 512,
    )

    private val withSets = StickerCatalog()
        .createSet("cats", "Mèo")
        .createSet("work", "  Công   việc ")

    @Test
    fun `a new catalog has only the unsorted set`() {
        val catalog = StickerCatalog()
        assertEquals(listOf(UNSORTED_SET_ID), catalog.sets.map { it.id })
        assertEquals(UNSORTED_SET_ID, catalog.defaultSetId())
    }

    @Test
    fun `sets are created, renamed and reordered`() {
        assertEquals(listOf(UNSORTED_SET_ID, "cats", "work"), withSets.sets.map { it.id })
        assertEquals("Công việc", withSets.set("work")!!.name)
        assertEquals("Mèo con", withSets.renameSet("cats", "Mèo con").set("cats")!!.name)
        assertEquals(listOf("work", UNSORTED_SET_ID, "cats"), withSets.moveSet(2, 0).sets.map { it.id })
    }

    @Test
    fun `blank names, duplicate ids and renaming unsorted change nothing`() {
        assertSame(withSets, withSets.createSet("x", "   "))
        assertSame(withSets, withSets.createSet("cats", "Khác"))
        assertSame(withSets, withSets.renameSet("cats", ""))
        assertSame(withSets, withSets.renameSet(UNSORTED_SET_ID, "Khác"))
        assertSame(withSets, withSets.moveSet(0, 9))
    }

    @Test
    fun `adding a sticker remembers its set as the default for the next one`() {
        val catalog = withSets.addSticker(sticker("a", "cats"))
        assertEquals("cats", catalog.defaultSetId())
        assertEquals(listOf("a"), catalog.stickersIn("cats").map { it.id })
        // A sticker for a set that is gone lands in unsorted.
        val orphan = catalog.addSticker(sticker("b", "gone"))
        assertEquals(UNSORTED_SET_ID, orphan.sticker("b")!!.setId)
    }

    @Test
    fun `deleting a set can keep its stickers in unsorted`() {
        // "cats" was used last, so the default falls back to unsorted once it is gone.
        val catalog = withSets.addSticker(sticker("b", "work")).addSticker(sticker("a", "cats")).pin("a")
        val (kept, removed) = catalog.deleteSet("cats", keepStickers = true)
        assertTrue(removed.isEmpty())
        assertNull(kept.set("cats"))
        assertEquals(UNSORTED_SET_ID, kept.sticker("a")!!.setId)
        assertEquals(listOf("a"), kept.favorites)
        assertEquals(UNSORTED_SET_ID, kept.defaultSetId())
    }

    @Test
    fun `deleting a set can delete its stickers too`() {
        val catalog = withSets.addSticker(sticker("a", "cats")).addSticker(sticker("b", "work"))
            .pin("a").pin("b").markSent("a")
        val (left, removed) = catalog.deleteSet("cats", keepStickers = false)
        assertEquals(listOf("a"), removed.map { it.id })
        assertEquals(listOf("b"), left.stickers.map { it.id })
        assertEquals(listOf("b"), left.favorites)
        assertNull(left.lastSentId)
    }

    @Test
    fun `unsorted cannot be deleted`() {
        val (catalog, removed) = withSets.deleteSet(UNSORTED_SET_ID, keepStickers = false)
        assertSame(withSets, catalog)
        assertTrue(removed.isEmpty())
    }

    @Test
    fun `tags are trimmed, lowercased, split on commas and kept once`() {
        val catalog = withSets.addSticker(sticker("a")).setTags("a", listOf(" Mèo, cười ", "OK", "mèo", "  "))
        assertEquals(listOf("mèo", "cười", "ok"), catalog.sticker("a")!!.tags)
    }

    @Test
    fun `favourites are pinned once, reordered and unpinned`() {
        val catalog = withSets.addSticker(sticker("a")).addSticker(sticker("b")).addSticker(sticker("c"))
            .pin("a").pin("b").pin("c").pin("a").pin("missing")
        assertEquals(listOf("a", "b", "c"), catalog.favorites)
        assertEquals(listOf("c", "a", "b"), catalog.moveFavorite(2, 0).favorites)
        assertEquals(listOf("a", "c"), catalog.unpin("b").favorites)
        assertEquals("a", catalog.favoriteStickers().first().id)
        assertTrue(catalog.isFavorite("b"))
    }

    @Test
    fun `deleting a sticker removes it from favourites and last sent`() {
        val catalog = withSets.addSticker(sticker("a")).addSticker(sticker("b")).pin("a").markSent("a")
        val (left, removed) = catalog.deleteSticker("a")
        assertEquals("a", removed!!.id)
        assertEquals(listOf("b"), left.stickers.map { it.id })
        assertTrue(left.favorites.isEmpty())
        assertNull(left.lastSentId)
        assertNull(left.deleteSticker("zzz").second)
    }

    @Test
    fun `stickers move between sets`() {
        val catalog = withSets.addSticker(sticker("a", "cats"))
        assertEquals("work", catalog.moveStickerToSet("a", "work").sticker("a")!!.setId)
        assertSame(catalog, catalog.moveStickerToSet("a", "gone"))
    }

    @Test
    fun `animated stickers send their first frame as png`() {
        val gif = sticker("g", gif = true)
        assertTrue(gif.animated)
        assertEquals("g.png", gif.pngFile)
        val png = sticker("p")
        assertFalse(png.animated)
        assertEquals("p.png", png.pngFile)
    }

    @Test
    fun `the catalog survives a round trip through json`() {
        val catalog = withSets.addSticker(sticker("a", "cats", gif = true)).setTags("a", listOf("mèo"))
            .pin("a").markSent("a")
        assertEquals(catalog, StickerCatalog.fromJson(catalog.toJson()))
    }

    @Test
    fun `a catalog without unsorted gets it back`() {
        val json = """{"sets":[{"id":"cats","name":"Mèo"}],"stickers":[],"favorites":[]}"""
        assertEquals(listOf(UNSORTED_SET_ID, "cats"), StickerCatalog.fromJson(json).sets.map { it.id })
    }

    @Test
    fun `sending keeps a recent list, newest first, without duplicates`() {
        var catalog = withSets.addSticker(sticker("a")).addSticker(sticker("b")).addSticker(sticker("c"))
        catalog = catalog.markSent("a").markSent("b").markSent("a").markSent("c")
        assertEquals(listOf("c", "a", "b"), catalog.recent)
        assertEquals(listOf("c", "a", "b"), catalog.recentStickers().map { it.id })
        assertEquals("c", catalog.lastSentId)
    }

    @Test
    fun `the recent list is capped`() {
        var catalog = StickerCatalog()
        repeat(StickerCatalog.RECENT_LIMIT + 5) { catalog = catalog.addSticker(sticker("s$it")).markSent("s$it") }
        assertEquals(StickerCatalog.RECENT_LIMIT, catalog.recent.size)
        assertEquals("s${StickerCatalog.RECENT_LIMIT + 4}", catalog.recent.first())
    }

    @Test
    fun `deleted stickers leave the recent list`() {
        val catalog = withSets.addSticker(sticker("a", "cats")).addSticker(sticker("b"))
            .markSent("a").markSent("b")
        assertEquals(listOf("a"), catalog.deleteSticker("b").first.recent)
        assertEquals(listOf("b"), catalog.deleteSet("cats", keepStickers = false).first.recent)
        assertEquals(listOf("b", "a"), catalog.deleteSet("cats", keepStickers = true).first.recent)
    }

    @Test
    fun `old catalogs without a recent list still load`() {
        val old = """{"sets":[{"id":"unsorted","name":""}],"stickers":[],"favorites":[],"lastSentId":null}"""
        assertEquals(emptyList<String>(), StickerCatalog.fromJson(old).recent)
    }

    // ---- C2: several stickers at once, edits, colours ----

    private val five = withSets.addSticker(sticker("a")).addSticker(sticker("b")).addSticker(sticker("c"))
        .addSticker(sticker("d", "cats")).addSticker(sticker("e", "cats"))

    @Test
    fun `tags are added to every selected sticker without losing their own`() {
        val catalog = five.setTags("a", listOf("mèo")).addTags(listOf("a", "b"), listOf("Vui, mèo"))
        assertEquals(listOf("mèo", "vui"), catalog.sticker("a")!!.tags)
        assertEquals(listOf("vui", "mèo"), catalog.sticker("b")!!.tags)
        assertEquals(emptyList<String>(), catalog.sticker("c")!!.tags)
    }

    @Test
    fun `several stickers move to another set together`() {
        val catalog = five.moveStickersToSet(listOf("a", "c"), "work")
        assertEquals(listOf("a", "c"), catalog.stickersIn("work").map { it.id })
        assertEquals(listOf("b"), catalog.stickersIn(UNSORTED_SET_ID).map { it.id })
        assertSame(five, five.moveStickersToSet(listOf("a"), "gone"))
    }

    @Test
    fun `favourites for a selection pin the missing ones or unpin all`() {
        val some = five.pin("b")
        assertFalse(some.allFavorite(listOf("a", "b")))
        val pinned = some.pinAll(listOf("a", "b", "c"))
        assertEquals(listOf("b", "a", "c"), pinned.favorites)
        assertTrue(pinned.allFavorite(listOf("a", "b")))
        assertEquals(listOf("c"), pinned.unpinAll(listOf("a", "b")).favorites)
    }

    @Test
    fun `deleting a selection returns the stickers whose files must go`() {
        val (catalog, removed) = five.pin("a").markSent("b").deleteStickers(listOf("a", "b", "zz"))
        assertEquals(listOf("a", "b"), removed.map { it.id })
        assertEquals(listOf("c", "d", "e"), catalog.stickers.map { it.id })
        assertEquals(emptyList<String>(), catalog.favorites)
        assertNull(catalog.lastSentId)
        assertEquals(emptyList<String>(), catalog.recent)
    }

    @Test
    fun `a copy is placed right after its original`() {
        val copy = sticker("a2")
        val catalog = five.insertAfter("a", copy)
        assertEquals(listOf("a", "a2", "b", "c"), catalog.stickersIn(UNSORTED_SET_ID).map { it.id })
        assertSame(five, five.insertAfter("zz", copy))
    }

    @Test
    fun `saving edits updates the picture's size, source and settings`() {
        val edits = StickerEdits(saturation = 0)
        val catalog = five.updateSticker("a") { it.copy(edits = edits, sourceFile = "a-src.png", width = 300, height = 200) }
        val a = catalog.sticker("a")!!
        assertEquals(edits, a.edits)
        assertEquals("a-src.png", a.sourceFile)
        assertEquals(300, a.width)
        assertSame(five, five.updateSticker("zz") { it })
    }

    @Test
    fun `recently used colours are remembered, newest first, at most eight`() {
        var catalog = StickerCatalog()
        (1..10).forEach { catalog = catalog.rememberColor(it) }
        catalog = catalog.rememberColor(5)
        assertEquals(listOf(5, 10, 9, 8, 7, 6, 4, 3), catalog.recentColors)
    }

    @Test
    fun `catalogs from before C2 load with unedited stickers`() {
        val old = """{"sets":[{"id":"unsorted","name":""}],"stickers":[{"id":"a","setId":"unsorted","file":"a.png","width":5,"height":5}]}"""
        val a = StickerCatalog.fromJson(old).sticker("a")!!
        assertEquals(StickerEdits(), a.edits)
        assertNull(a.sourceFile)
        assertNull(a.maskFile)
        assertEquals(emptyList<Int>(), StickerCatalog.fromJson(old).recentColors)
    }

    @Test
    fun `edits survive saving and loading`() {
        val edits = StickerEdits(true, true, -40, StickerEdits.Frame.OUTLINE_AND_BACKGROUND, 0xFF112233.toInt(), 5,
            0xFFFFCC00.toInt(), StickerEdits.Shape.CIRCLE, 20)
        val catalog = five.updateSticker("a") { it.copy(edits = edits, maskFile = "a-mask.png") }.rememberColor(0xFF112233.toInt())
        val loaded = StickerCatalog.fromJson(catalog.toJson())
        assertEquals(edits, loaded.sticker("a")!!.edits)
        assertEquals("a-mask.png", loaded.sticker("a")!!.maskFile)
        assertEquals(listOf(0xFF112233.toInt()), loaded.recentColors)
    }

    @Test
    fun `the send size is one of the offered sizes and old catalogs get the default`() {
        assertEquals(384, StickerCatalog().sendSize)
        assertEquals(256, StickerCatalog().withSendSize(256).sendSize)
        assertEquals(384, StickerCatalog().withSendSize(300).sendSize)
        val old = """{"sets":[{"id":"unsorted","name":""}],"stickers":[]}"""
        assertEquals(384, StickerCatalog.fromJson(old).sendSize)
        assertEquals(512, StickerCatalog.fromJson(StickerCatalog().withSendSize(512).toJson()).sendSize)
    }

    @Test
    fun `each app keeps its own send format and the list of apps sent to`() {
        val messenger = StickerCatalog.MESSENGER_PACKAGE
        var catalog = StickerCatalog()
        assertEquals(SendFormat.PNG, catalog.formatFor(messenger))
        catalog = catalog.withSendFormat(messenger, SendFormat.WEBP_LOSSLESS)
        assertEquals(SendFormat.WEBP_LOSSLESS, catalog.formatFor(messenger))
        assertEquals(SendFormat.PNG, catalog.formatFor("com.zing.zalo"))
        assertEquals(SendFormat.PNG, catalog.formatFor(null))
        assertEquals(SendFormat.WEBP_LOSSLESS, StickerCatalog.fromJson(catalog.toJson()).formatFor(messenger))
        assertEquals(emptyMap<String, String>(), catalog.withSendFormat(messenger, SendFormat.PNG).sendFormats)

        catalog = catalog.markSentTo("a").markSentTo("b").markSentTo("a").markSentTo(null)
        assertEquals(listOf("a", "b"), catalog.sentApps)
        assertEquals(StickerCatalog.SENT_APPS_LIMIT, (1..20).fold(catalog) { c, i -> c.markSentTo("p$i") }.sentApps.size)
    }

    @Test
    fun `creating several stickers starts with background removal and a border, then the last settings`() {
        assertEquals(StickerEdits.NEW_FROM_PHOTO, StickerCatalog().batchEdits)
        assertEquals(true, StickerCatalog().batchEdits.removeBackground)
        val used = StickerEdits(removeBackground = true, frame = StickerEdits.Frame.OUTLINE, outlineWidth = 14, saturation = 130)
        val remembered = StickerCatalog.fromJson(StickerCatalog().copy(lastBatchEdits = used).toJson())
        assertEquals(used, remembered.batchEdits)
    }

    @Test
    fun `the sticker card toggles favourites and adds or removes tags`() {
        val one = Sticker(id = "x", setId = StickerCatalog.UNSORTED_SET_ID, file = "x.png", width = 1, height = 1, tags = listOf("vui"))
        var catalog = StickerCatalog(stickers = listOf(one))
        catalog = catalog.toggleFavorite("x")
        assertEquals(listOf("x"), catalog.favorites)
        catalog = catalog.toggleFavorite("x")
        assertEquals(emptyList<String>(), catalog.favorites)
        catalog = catalog.addTag("x", "  Mèo   Con ")
        assertEquals(listOf("vui", "mèo con"), catalog.sticker("x")!!.tags)
        assertEquals(listOf("mèo con"), catalog.recentTags)
        catalog = catalog.addTag("x", "vui").addTag("x", "   ")
        assertEquals(listOf("vui", "mèo con"), catalog.sticker("x")!!.tags)
        assertEquals(listOf("vui", "mèo con"), catalog.recentTags)
        catalog = catalog.removeTag("x", "vui")
        assertEquals(listOf("mèo con"), catalog.sticker("x")!!.tags)
        assertEquals(catalog, StickerCatalog.fromJson(catalog.toJson()))
    }
}

