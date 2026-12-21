package rocks.pkb.plektra.stickers

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The sticker library: sets, stickers, tags and the pinned favourites.
 *
 * Immutable: every change returns a new catalog. Unknown ids leave it unchanged. Stored as JSON
 * next to the pictures by [StickerStore].
 */
@Serializable
internal data class StickerCatalog(
    val sets: List<StickerSet> = listOf(StickerSet(UNSORTED_SET_ID, "")),
    val stickers: List<Sticker> = emptyList(),
    /** Sticker ids in the order the user chose. */
    val favorites: List<String> = emptyList(),
    /** Set picked last time a sticker was added; the default for the next one. */
    val lastUsedSetId: String = UNSORTED_SET_ID,
    /** Sticker sent last, for "send again". */
    val lastSentId: String? = null,
    /** Stickers sent lately, newest first, at most [RECENT_LIMIT]. */
    val recent: List<String> = emptyList(),
) {
    fun set(id: String): StickerSet? = sets.firstOrNull { it.id == id }
    fun sticker(id: String): Sticker? = stickers.firstOrNull { it.id == id }
    fun stickersIn(setId: String): List<Sticker> = stickers.filter { it.setId == setId }
    fun favoriteStickers(): List<Sticker> = favorites.mapNotNull(::sticker)
    fun recentStickers(): List<Sticker> = recent.mapNotNull(::sticker)
    fun isFavorite(id: String): Boolean = id in favorites

    /** The set new stickers go to by default: the last one used, if it still exists. */
    fun defaultSetId(): String = lastUsedSetId.takeIf { set(it) != null } ?: UNSORTED_SET_ID

    // ---- Sets ----

    fun createSet(id: String, name: String): StickerCatalog {
        val clean = cleanName(name) ?: return this
        if (set(id) != null) return this
        return copy(sets = sets + StickerSet(id, clean))
    }

    /** The "Unsorted" set keeps its built-in name. */
    fun renameSet(id: String, name: String): StickerCatalog {
        val clean = cleanName(name) ?: return this
        if (id == UNSORTED_SET_ID) return this
        return copy(sets = sets.map { if (it.id == id) it.copy(name = clean) else it })
    }

    fun moveSet(from: Int, to: Int): StickerCatalog =
        if (!movable(sets, from, to)) this else copy(sets = sets.moved(from, to))

    /**
     * Deletes a set. Its stickers move to "Unsorted" when [keepStickers], otherwise they are
     * deleted too and returned so their files can be removed. "Unsorted" cannot be deleted.
     */
    fun deleteSet(id: String, keepStickers: Boolean): Pair<StickerCatalog, List<Sticker>> {
        if (id == UNSORTED_SET_ID || set(id) == null) return this to emptyList()
        val remainingSets = sets.filterNot { it.id == id }
        if (keepStickers) {
            return copy(
                sets = remainingSets,
                stickers = stickers.map { if (it.setId == id) it.copy(setId = UNSORTED_SET_ID) else it },
                lastUsedSetId = if (lastUsedSetId == id) UNSORTED_SET_ID else lastUsedSetId,
            ) to emptyList()
        }
        val removed = stickersIn(id)
        val removedIds = removed.map { it.id }.toSet()
        return copy(
            sets = remainingSets,
            stickers = stickers.filterNot { it.id in removedIds },
            favorites = favorites.filterNot { it in removedIds },
            lastUsedSetId = if (lastUsedSetId == id) UNSORTED_SET_ID else lastUsedSetId,
            lastSentId = lastSentId?.takeIf { it !in removedIds },
            recent = recent.filterNot { it in removedIds },
        ) to removed
    }

    // ---- Stickers ----

    /** Adds [sticker] at the end of its set (or "Unsorted" if that set is gone). */
    fun addSticker(sticker: Sticker): StickerCatalog {
        if (sticker(sticker.id) != null) return this
        val setId = sticker.setId.takeIf { set(it) != null } ?: UNSORTED_SET_ID
        return copy(stickers = stickers + sticker.copy(setId = setId), lastUsedSetId = setId)
    }

    fun moveStickerToSet(id: String, setId: String): StickerCatalog {
        if (set(setId) == null) return this
        return copy(stickers = stickers.map { if (it.id == id) it.copy(setId = setId) else it })
    }

    fun setTags(id: String, tags: List<String>): StickerCatalog =
        copy(stickers = stickers.map { if (it.id == id) it.copy(tags = cleanTags(tags)) else it })

    /** Removes a sticker; returns it so its files can be removed. */
    fun deleteSticker(id: String): Pair<StickerCatalog, Sticker?> {
        val sticker = sticker(id) ?: return this to null
        return copy(
            stickers = stickers.filterNot { it.id == id },
            favorites = favorites.filterNot { it == id },
            lastSentId = lastSentId?.takeIf { it != id },
            recent = recent.filterNot { it == id },
        ) to sticker
    }

    fun markSent(id: String): StickerCatalog = if (sticker(id) == null) this else copy(
        lastSentId = id,
        recent = (listOf(id) + recent.filterNot { it == id }).take(RECENT_LIMIT),
    )

    // ---- Favourites ----

    fun pin(id: String): StickerCatalog =
        if (sticker(id) == null || id in favorites) this else copy(favorites = favorites + id)

    fun unpin(id: String): StickerCatalog = copy(favorites = favorites.filterNot { it == id })

    fun moveFavorite(from: Int, to: Int): StickerCatalog =
        if (!movable(favorites, from, to)) this else copy(favorites = favorites.moved(from, to))

    fun toJson(): String = JSON.encodeToString(serializer(), this)

    companion object {
        const val UNSORTED_SET_ID = "unsorted"
        const val RECENT_LIMIT = 30

        private val JSON = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }

        fun fromJson(text: String): StickerCatalog {
            val parsed = JSON.decodeFromString(serializer(), text)
            // "Unsorted" always exists, so stickers always have a set.
            return if (parsed.set(UNSORTED_SET_ID) != null) parsed
            else parsed.copy(sets = listOf(StickerSet(UNSORTED_SET_ID, "")) + parsed.sets)
        }

        fun cleanTags(tags: List<String>): List<String> =
            tags.flatMap { it.split(',') }
                .map { it.trim().replace(Regex("\\s+"), " ").lowercase() }
                .filter { it.isNotEmpty() }
                .distinct()

        private fun cleanName(name: String): String? = name.trim().replace(Regex("\\s+"), " ").ifEmpty { null }

        private fun movable(list: List<*>, from: Int, to: Int): Boolean =
            from in list.indices && to in list.indices && from != to

        private fun <T> List<T>.moved(from: Int, to: Int): List<T> =
            toMutableList().apply { add(to, removeAt(from)) }
    }
}

@Serializable
internal data class StickerSet(
    val id: String,
    /** Empty for the built-in "Unsorted" set, whose name comes from the app's language. */
    val name: String,
)

@Serializable
internal data class Sticker(
    val id: String,
    val setId: String,
    /** File name in the sticker folder: <id>.png, or <id>.gif for animated stickers. */
    val file: String,
    /** First frame as PNG, for animated stickers sent to apps that take no GIF. */
    val stillFile: String? = null,
    val width: Int,
    val height: Int,
    val tags: List<String> = emptyList(),
    val addedAt: Long = 0,
) {
    val animated: Boolean get() = stillFile != null
    /** The PNG of this sticker: the picture itself, or the first frame of a GIF. */
    val pngFile: String get() = stillFile ?: file
}
