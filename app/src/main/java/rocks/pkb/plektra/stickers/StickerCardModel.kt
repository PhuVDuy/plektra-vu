package rocks.pkb.plektra.stickers

import android.view.KeyEvent
import java.text.Normalizer

/**
 * Plektra VU, batch E: what the sticker card (item 1) and the strip's search (item 2) do, apart
 * from any view.
 */
internal object StickerCardModel {

    /** The card's panes under its buttons. */
    enum class Pane { NONE, TAGS, SETS }

    /** Tags to offer on the card: the ones added lately, then the most used; not those on the sticker. */
    fun suggestedTags(catalog: StickerCatalog, sticker: Sticker, limit: Int = 12): List<String> {
        val counts = catalog.stickers.flatMap { it.tags }.groupingBy { it }.eachCount()
        val byUse = counts.entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .map { it.key }
        return (catalog.recentTags + byUse).distinct().filter { it !in sticker.tags }.take(limit)
    }

    /**
     * Moving between the card's items with the arrow keys. The items are in rows (the buttons,
     * then the rows of the open pane); [rows] gives how many each row has. Left and right stay in
     * the row, up and down change row and keep the column as far as it goes.
     */
    data class Focus(val row: Int, val column: Int)

    fun move(focus: Focus, keyCode: Int, rows: List<Int>): Focus {
        val sizes = rows.filter { it > 0 }
        if (sizes.isEmpty()) return focus
        val row = focus.row.coerceIn(0, sizes.lastIndex)
        val column = focus.column.coerceIn(0, sizes[row] - 1)
        return when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> Focus(row, (column - 1).coerceAtLeast(0))
            KeyEvent.KEYCODE_DPAD_RIGHT -> Focus(row, (column + 1).coerceAtMost(sizes[row] - 1))
            KeyEvent.KEYCODE_DPAD_UP -> if (row == 0) Focus(row, column)
                else Focus(row - 1, column.coerceAtMost(sizes[row - 1] - 1))
            KeyEvent.KEYCODE_DPAD_DOWN -> if (row == sizes.lastIndex) Focus(row, column)
                else Focus(row + 1, column.coerceAtMost(sizes[row + 1] - 1))
            else -> Focus(row, column)
        }
    }

    // ---- Search (item 2) ----

    /** Lower case, without marks: "Mèo Đen" → "meo den", so a search without marks finds both. */
    fun plain(text: String): String =
        Normalizer.normalize(text.replace('đ', 'd').replace('Đ', 'D'), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .lowercase()
            .trim()
            .replace(Regex("\\s+"), " ")

    /**
     * Stickers whose tags or set name hold every word of [query], marks or not. Typed with marks,
     * the marks must match ("mèo" finds "mèo", not "mẹo"). Tag matches come first: a tag that is
     * the query, then one that starts with it, then the rest; within each, the catalog's order.
     */
    fun search(catalog: StickerCatalog, query: String): List<Sticker> {
        val withMarks = query.trim().lowercase().replace(Regex("\\s+"), " ")
        if (withMarks.isEmpty()) return emptyList()
        val hasMarks = plain(withMarks) != withMarks
        fun norm(text: String) = if (hasMarks) text.lowercase().trim().replace(Regex("\\s+"), " ") else plain(text)
        val q = norm(withMarks)
        val words = q.split(' ')
        val setNames = catalog.sets.associate { it.id to norm(it.name) }
        return catalog.stickers.mapNotNull { sticker ->
            val tags = sticker.tags.map(::norm)
            val texts = tags + listOfNotNull(setNames[sticker.setId]?.takeIf { it.isNotEmpty() })
            if (!words.all { word -> texts.any { it.contains(word) } }) return@mapNotNull null
            val rank = when {
                tags.any { it == q } -> 0
                tags.any { it.startsWith(q) } -> 1
                tags.any { it.contains(q) } -> 2
                else -> 3
            }
            rank to sticker
        }.sortedBy { it.first }.map { it.second }
    }
}
