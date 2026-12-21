package rocks.pkb.plektra.stickers

import kotlinx.serialization.Serializable

/**
 * How a sticker is made from its source picture. The sticker PNG is always computed again from
 * the source and these settings, in a fixed order: background removal, colour, frame. Sizes are
 * in pixels of the final sticker (at most 512 px).
 */
@Serializable
internal data class StickerEdits(
    val removeBackground: Boolean = false,
    /** Black and white, from before the saturation slider (item 6); read as saturation 0. */
    val grayscale: Boolean = false,
    /** Hue rotation in degrees, −180…180. */
    val hue: Int = 0,
    val frame: Frame = Frame.NONE,
    val outlineColor: Int = WHITE,
    val outlineWidth: Int = 9,
    val backgroundColor: Int = WHITE,
    val backgroundShape: Shape = Shape.ROUNDED,
    val backgroundPadding: Int = 16,
    /** Colour strength in %, 0 (black and white) … 200; 100 leaves the colours as they are. */
    val saturation: Int = 100,
) {
    /** The saturation to draw with: 0 for stickers saved black and white. */
    val colorSaturation: Int get() = if (grayscale) 0 else saturation

    /** The same edits with an old black and white switch turned into saturation 0. */
    fun normalized(): StickerEdits = if (grayscale) copy(grayscale = false, saturation = 0) else this

    enum class Frame(val outline: Boolean, val background: Boolean) {
        NONE(false, false),
        OUTLINE(true, false),
        BACKGROUND(false, true),
        OUTLINE_AND_BACKGROUND(true, true),
    }

    enum class Shape { ROUNDED, CIRCLE }

    /** The settings one can change, to apply only those to several stickers at once. */
    enum class Field {
        BACKGROUND_REMOVAL, SATURATION, HUE, FRAME,
        OUTLINE_COLOR, OUTLINE_WIDTH, BACKGROUND_COLOR, BACKGROUND_SHAPE, BACKGROUND_PADDING,
    }

    /** These edits with the [fields] taken from [other]. */
    fun withFields(other: StickerEdits, fields: Set<Field>): StickerEdits = copy(
        removeBackground = if (Field.BACKGROUND_REMOVAL in fields) other.removeBackground else removeBackground,
        grayscale = if (Field.SATURATION in fields) other.grayscale else grayscale,
        saturation = if (Field.SATURATION in fields) other.saturation else saturation,
        hue = if (Field.HUE in fields) other.hue else hue,
        frame = if (Field.FRAME in fields) other.frame else frame,
        outlineColor = if (Field.OUTLINE_COLOR in fields) other.outlineColor else outlineColor,
        outlineWidth = if (Field.OUTLINE_WIDTH in fields) other.outlineWidth else outlineWidth,
        backgroundColor = if (Field.BACKGROUND_COLOR in fields) other.backgroundColor else backgroundColor,
        backgroundShape = if (Field.BACKGROUND_SHAPE in fields) other.backgroundShape else backgroundShape,
        backgroundPadding = if (Field.BACKGROUND_PADDING in fields) other.backgroundPadding else backgroundPadding,
    )

    /** The fields in which [other] differs from these edits. */
    fun differences(other: StickerEdits): Set<Field> =
        Field.entries.filter { withFields(other, setOf(it)) != this }.toSet()

    companion object {
        const val WHITE = 0xFFFFFFFF.toInt()
        const val MIN_OUTLINE = 2
        const val MAX_OUTLINE = 24
        const val MAX_PADDING = 64
        const val MAX_SATURATION = 200

        /** A new sticker made from a photo: background removed, white border. */
        val NEW_FROM_PHOTO = StickerEdits(removeBackground = true, frame = Frame.OUTLINE)
    }
}
