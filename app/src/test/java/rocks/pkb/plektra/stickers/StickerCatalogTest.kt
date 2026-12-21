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
}
