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
    /** Colours picked lately in the editor, newest first, at most [RECENT_COLOR_LIMIT]. */
    val recentColors: List<Int> = emptyList(),
    /** Longest side of the picture sent to an app: one of [SEND_SIZES]. */
    val sendSize: Int = DEFAULT_SEND_SIZE,
    /** Still-picture format per app (package name → [SendFormat.id]); others get PNG. */
    val sendFormats: Map<String, String> = emptyMap(),
    /** Apps stickers were sent to lately, newest first, to list in the format setting. */
    val sentApps: List<String> = emptyList(),
    /** Apps that flatten transparent stickers unless they are small (items 7e + 7g). */
    val limitedApps: List<String> = listOf(MESSENGER_PACKAGE),
    /** How much of the padded square a transparent sticker takes there, in %. */
    val messengerScale: Int = MessengerPrep.DEFAULT_SCALE,
    /** Frame around stickers sent there in full colour: [StickerFrames.Style.id] and colours (null: the style's). */
    val frameStyle: String = StickerFrames.Style.DEFAULT.id,
    val frameBackground: Int? = null,
    val frameLine: Int? = null,
    val frameLine2: Int? = null,
    /** V2: the settings used last to create several stickers at once; null before the first time. */
    val lastBatchEdits: StickerEdits? = null,
    /** E1: tags added lately on the sticker card, newest first, at most [RECENT_TAG_LIMIT]. */
    val recentTags: List<String> = emptyList(),
    /** E3: rows of stickers on the keyboard strip, 1 to [MAX_STRIP_ROWS]. */
    val stripRows: Int = 1,
    /** E4d: a swipe on the touch keyboard turns the strip's page only while picking with keys. */
    val swipeOnlyWhilePicking: Boolean = false,
) {
    /** E3: the next number of strip rows: 1 → 2 → 3 → 1. */
    fun withNextStripRows(): StickerCatalog = copy(stripRows = stripRows.coerceIn(1, MAX_STRIP_ROWS) % MAX_STRIP_ROWS + 1)

    /** Settings to start creating several stickers with: the last ones, else background removed + white border. */
    val batchEdits: StickerEdits get() = lastBatchEdits ?: StickerEdits.NEW_FROM_PHOTO

    val frameSpec: StickerFrames.Spec
        get() = StickerFrames.Spec(StickerFrames.Style.fromId(frameStyle), frameBackground, frameLine, frameLine2)

    fun isLimited(packageName: String?): Boolean = packageName != null && packageName in limitedApps

    fun withLimited(packageName: String, limited: Boolean): StickerCatalog = copy(
        limitedApps = if (limited) (limitedApps + packageName).distinct() else limitedApps - packageName,
    )

    fun withMessengerScale(percent: Int): StickerCatalog = copy(messengerScale = MessengerPrep.scaleOf(percent))

    /** A new frame style starts with its own colours. */
    fun withFrameStyle(style: StickerFrames.Style): StickerCatalog =
        if (style.id == frameStyle) this
        else copy(frameStyle = style.id, frameBackground = null, frameLine = null, frameLine2 = null)

    fun setMessengerMode(id: String, mode: MessengerPrep.Mode): StickerCatalog =
        copy(stickers = stickers.map { if (it.id == id) it.copy(messengerMode = mode.id) else it })

    fun withSendSize(size: Int): StickerCatalog = if (size in SEND_SIZES) copy(sendSize = size) else this

    fun formatFor(packageName: String?): SendFormat = SendFormat.fromId(packageName?.let { sendFormats[it] })

    fun withSendFormat(packageName: String, format: SendFormat): StickerCatalog = copy(
        sendFormats = if (format == SendFormat.DEFAULT) sendFormats - packageName else sendFormats + (packageName to format.id),
    )

    fun markSentTo(packageName: String?): StickerCatalog =
        if (packageName.isNullOrEmpty()) this
        else copy(sentApps = (listOf(packageName) + sentApps.filterNot { it == packageName }).take(SENT_APPS_LIMIT))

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

    // ---- Several stickers at once ----

    fun addTags(ids: List<String>, tags: List<String>): StickerCatalog {
        val added = cleanTags(tags)
        if (added.isEmpty()) return this
        return copy(stickers = stickers.map { if (it.id in ids) it.copy(tags = cleanTags(it.tags + added)) else it })
    }

    fun moveStickersToSet(ids: List<String>, setId: String): StickerCatalog {
        if (set(setId) == null) return this
        return copy(stickers = stickers.map { if (it.id in ids) it.copy(setId = setId) else it })
    }

    fun allFavorite(ids: List<String>): Boolean = ids.isNotEmpty() && ids.all { it in favorites }

    fun pinAll(ids: List<String>): StickerCatalog =
        copy(favorites = favorites + ids.filter { id -> sticker(id) != null && id !in favorites }.distinct())

    fun unpinAll(ids: List<String>): StickerCatalog = copy(favorites = favorites.filterNot { it in ids })

    /** Removes several stickers; returns them so their files can be removed. */
    fun deleteStickers(ids: List<String>): Pair<StickerCatalog, List<Sticker>> {
        val removed = stickers.filter { it.id in ids }
        val gone = removed.map { it.id }.toSet()
        return copy(
            stickers = stickers.filterNot { it.id in gone },
            favorites = favorites.filterNot { it in gone },
            lastSentId = lastSentId?.takeIf { it !in gone },
            recent = recent.filterNot { it in gone },
        ) to removed
    }

    /** Adds [duplicate] right after the sticker [originalId], in that sticker's set. */
    fun insertAfter(originalId: String, duplicate: Sticker): StickerCatalog {
        val index = stickers.indexOfFirst { it.id == originalId }
        if (index < 0 || sticker(duplicate.id) != null) return this
        val placed = duplicate.copy(setId = stickers[index].setId)
        return copy(stickers = stickers.toMutableList().apply { add(index + 1, placed) })
    }

    fun updateSticker(id: String, change: (Sticker) -> Sticker): StickerCatalog =
        if (sticker(id) == null) this else copy(stickers = stickers.map { if (it.id == id) change(it) else it })

    fun rememberColor(color: Int): StickerCatalog =
        copy(recentColors = (listOf(color) + recentColors.filterNot { it == color }).take(RECENT_COLOR_LIMIT))

    fun markSent(id: String): StickerCatalog = if (sticker(id) == null) this else copy(
        lastSentId = id,
        recent = (listOf(id) + recent.filterNot { it == id }).take(RECENT_LIMIT),
    )

    // ---- Favourites ----

    fun pin(id: String): StickerCatalog =
        if (sticker(id) == null || id in favorites) this else copy(favorites = favorites + id)

    fun unpin(id: String): StickerCatalog = copy(favorites = favorites.filterNot { it == id })

    /** E1: in or out of Favourites. */
    fun toggleFavorite(id: String): StickerCatalog = if (isFavorite(id)) unpin(id) else pin(id)

    /** E1: adds a cleaned [tag] to the sticker and to the tags offered next time. */
    fun addTag(id: String, tag: String): StickerCatalog {
        val clean = cleanTags(listOf(tag))
        val sticker = sticker(id) ?: return this
        if (clean.isEmpty()) return this
        return setTags(id, sticker.tags + clean)
            .copy(recentTags = (clean + recentTags).distinct().take(RECENT_TAG_LIMIT))
    }

    fun removeTag(id: String, tag: String): StickerCatalog {
        val sticker = sticker(id) ?: return this
        return setTags(id, sticker.tags - tag)
    }

    fun moveFavorite(from: Int, to: Int): StickerCatalog =
        if (!movable(favorites, from, to)) this else copy(favorites = favorites.moved(from, to))

    fun toJson(): String = JSON.encodeToString(serializer(), this)

    companion object {
        const val UNSORTED_SET_ID = "unsorted"
        const val RECENT_LIMIT = 30
        const val RECENT_COLOR_LIMIT = 8
        const val RECENT_TAG_LIMIT = 12
        const val MAX_STRIP_ROWS = 3
        val SEND_SIZES = listOf(256, 384, 512)
        const val DEFAULT_SEND_SIZE = 384
        const val SENT_APPS_LIMIT = 8
        const val MESSENGER_PACKAGE = "com.facebook.orca"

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
    /**
     * The picture the sticker is computed from (<id>-src.jpg or .png, at most 1024 px); null for
     * stickers from before batch C2, whose PNG becomes the source the first time they are edited.
     */
    val sourceFile: String? = null,
    /** Cached background-removal mask for [sourceFile] (<id>-mask.png); can be computed again. */
    val maskFile: String? = null,
    val edits: StickerEdits = StickerEdits(),
    /** How it goes to apps in [StickerCatalog.limitedApps]: [MessengerPrep.Mode.id]. */
    val messengerMode: String = MessengerPrep.Mode.AUTO.id,
) {
    val animated: Boolean get() = stillFile != null
    /** The PNG of this sticker: the picture itself, or the first frame of a GIF. */
    val pngFile: String get() = stillFile ?: file
}
