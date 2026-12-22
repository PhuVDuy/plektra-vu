package rocks.pkb.plektra.stickers

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.graphics.ColorUtils
import rocks.pkb.plektra.R
import rocks.pkb.plektra.stickers.StickerCardModel.Focus
import rocks.pkb.plektra.stickers.StickerCardModel.Pane

/**
 * Plektra VU, batch E item 1: the card a long press on a strip sticker opens, above the strip.
 * It shows the sticker large (tap it to send), and buttons for Favourites, tags, set and the full
 * editor. Every change is saved at once; the strip shows it when the card closes. The card stays
 * until the user closes it (✕, Back, a tap on the strip) or sends the sticker.
 *
 * With keys: the arrows move between its items, Enter presses the one marked, Back closes. While
 * a new tag is typed, every key goes to the tag ([StickerTextField]); Enter adds it, Back stops.
 */
internal class StickerCardView(
    context: Context,
    private val store: StickerStore,
    private val loadPicture: (fileName: String, size: Int, onLoaded: (Bitmap) -> Unit) -> Unit,
    private val onSend: (Sticker) -> Unit,
    private val onClose: () -> Unit,
) : LinearLayout(context) {

    private class Item(val view: View, val action: () -> Unit)

    private var stickerId: String? = null
    private var pane = Pane.NONE
    private var tagField: StickerTextField? = null
    private var focus = Focus(0, 0)
    private var keyFocusShown = false
    private var rows: List<List<Item>> = emptyList()

    private var textColor = Color.WHITE
    private var accentColor = 0xFFFFC107.toInt()
    private var chipColor = 0x33FFFFFF

    private val preview = ImageView(context).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        val pad = dp(4f)
        setPadding(pad, pad, pad, pad)
    }
    private val previewFrame = FrameLayout(context).apply {
        addView(preview, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }
    private val buttonRow = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    private val paneRows = List(2) {
        LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
    }
    private val paneScrolls = paneRows.map { row ->
        HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(row, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
    }

    init {
        orientation = HORIZONTAL
        visibility = GONE
        val pad = dp(4f)
        setPadding(pad, pad, pad, pad)
        isClickable = true // taps between the items stay on the card
        addView(previewFrame, LayoutParams(dp(CARD_DP - 8f), ViewGroup.LayoutParams.MATCH_PARENT))
        val column = LinearLayout(context).apply {
            orientation = VERTICAL
            addView(buttonRow, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(ROW_DP + 4f)))
            paneScrolls.forEach { addView(it, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(ROW_DP))) }
        }
        addView(column, LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply { marginStart = dp(4f) })
    }

    val isShowing: Boolean get() = visibility == VISIBLE
    val isTyping: Boolean get() = tagField != null

    fun show(id: String, byKeys: Boolean) {
        stickerId = id
        pane = Pane.NONE
        tagField = null
        focus = Focus(0, 0)
        keyFocusShown = byKeys
        visibility = VISIBLE
        val sticker = store.load().sticker(id) ?: return hide()
        preview.setImageBitmap(null)
        preview.tag = sticker.id
        val size = dp(CARD_DP)
        loadPicture(sticker.pngFile, size) { bitmap -> if (preview.tag == sticker.id) preview.setImageBitmap(bitmap) }
        render()
    }

    fun hide() {
        if (visibility == GONE) return
        visibility = GONE
        tagField = null
        stickerId = null
        preview.setImageBitmap(null)
    }

    fun applyTheme(text: Int, accent: Int, chip: Int) {
        textColor = text
        accentColor = accent
        chipColor = chip
        background = GradientDrawable().apply {
            cornerRadius = dp(10f).toFloat()
            setColor(ColorUtils.setAlphaComponent(ColorUtils.blendARGB(chip, Color.BLACK, 0.55f), 0xF2))
            setStroke(dp(1f), ColorUtils.setAlphaComponent(accent, 0x99))
        }
        previewFrame.background = GradientDrawable().apply {
            cornerRadius = dp(8f).toFloat()
            setColor(ColorUtils.setAlphaComponent(chip, 0x55))
        }
        if (isShowing) render()
    }

    /** A key while the card is open; true when the card took it. */
    fun onKey(keyCode: Int, event: KeyEvent?): Boolean {
        val field = tagField
        if (field != null) {
            val repeat = (event?.repeatCount ?: 0) > 0
            when (field.onKey(keyCode, StickerTextField.charFor(keyCode, event), repeat)) {
                StickerTextField.Outcome.Changed -> render()
                StickerTextField.Outcome.Submit -> submitTag(field)
                StickerTextField.Outcome.Cancel -> { tagField = null; render() }
                StickerTextField.Outcome.Ignored -> Unit
            }
            return true // nothing typed for the tag reaches the app
        }
        if ((event?.repeatCount ?: 0) > 0) return true
        return when (keyCode) {
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> { onClose(); true }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                focus = if (keyFocusShown) StickerCardModel.move(focus, keyCode, rows.map { it.size }) else focus
                keyFocusShown = true
                render()
                true
            }
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_DPAD_CENTER -> {
                keyFocusShown = true
                rows.getOrNull(focus.row)?.getOrNull(focus.column)?.action?.invoke()
                true
            }
            // Any other key closes the card and types as usual.
            else -> if (StickerStripModel.isModifier(keyCode)) false else { onClose(); false }
        }
    }

    // ---- Contents ----

    private fun current(): Pair<StickerCatalog, Sticker>? {
        val catalog = store.load()
        val sticker = stickerId?.let(catalog::sticker) ?: return null
        return catalog to sticker
    }

    private fun change(block: (StickerCatalog, String) -> StickerCatalog) {
        val id = stickerId ?: return
        store.update { block(it, id) }
        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        render()
    }

    private fun submitTag(field: StickerTextField) {
        val text = field.text.trim()
        if (text.isEmpty()) {
            tagField = null
            render()
            return
        }
        tagField = StickerTextField(telex = { StickerTextField.telexOptions(context) }) // ready for one more
        change { catalog, id -> catalog.addTag(id, text) }
    }

    private fun render() {
        val (catalog, sticker) = current() ?: return hide()
        val newRows = mutableListOf<List<Item>>()

        // Buttons
        buttonRow.removeAllViews()
        val favorite = catalog.isFavorite(sticker.id)
        val buttons = listOf(
            Item(previewFrame) { send(sticker) },
            Item(chip(if (favorite) "★" else "☆", selected = favorite, bold = true) {
                change { c, id -> c.toggleFavorite(id) }
                Toast.makeText(context,
                    context.getString(if (favorite) R.string.sticker_card_unfavorited else R.string.sticker_card_favorited),
                    Toast.LENGTH_SHORT).show()
            }, ::noop),
            Item(chip("🏷 " + context.getString(R.string.sticker_card_tags), selected = pane == Pane.TAGS) {
                togglePane(Pane.TAGS)
            }, ::noop),
            Item(chip("📁 " + context.getString(R.string.sticker_card_set), selected = pane == Pane.SETS) {
                togglePane(Pane.SETS)
            }, ::noop),
            Item(chip("✏️ " + context.getString(R.string.sticker_card_edit)) { edit(sticker) }, ::noop),
            Item(chip("✕") { onClose() }, ::noop),
        )
        // The chips run their own click; Enter on them clicks the view.
        val buttonItems = buttons.map { item -> if (item.view === previewFrame) item else Item(item.view) { item.view.performClick() } }
        buttonItems.drop(1).forEach { buttonRow.addView(it.view, chipParams()) }
        newRows += buttonItems
        previewFrame.setOnClickListener { send(sticker) }

        // Pane
        paneRows.forEach { it.removeAllViews() }
        when (pane) {
            Pane.NONE -> {
                val set = catalog.set(sticker.setId)?.name?.takeIf { it.isNotEmpty() }
                    ?: context.getString(R.string.sticker_set_unsorted)
                paneRows[0].addView(label(context.getString(R.string.sticker_card_info, set,
                    sticker.tags.joinToString(", ").ifEmpty { "—" })))
                paneRows[1].addView(label(context.getString(R.string.sticker_card_send_hint)))
            }
            Pane.TAGS -> {
                val current = sticker.tags.map { tag ->
                    Item(chip("$tag ✕") { change { c, id -> c.removeTag(id, tag) } }, ::noop)
                }
                val field = tagField
                val fieldChip = chip(
                    if (field == null) "+ " + context.getString(R.string.sticker_card_new_tag) else field.text + "▌",
                    selected = field != null,
                ) {
                    tagField = tagField ?: StickerTextField(telex = { StickerTextField.telexOptions(context) })
                    render()
                }
                val row0 = (current + Item(fieldChip, ::noop)).map { Item(it.view) { it.view.performClick() } }
                row0.forEach { paneRows[0].addView(it.view, chipParams()) }
                val suggested = StickerCardModel.suggestedTags(catalog, sticker).map { tag ->
                    Item(chip("+ $tag") { change { c, id -> c.addTag(id, tag) } }, ::noop)
                }.map { Item(it.view) { it.view.performClick() } }
                if (suggested.isEmpty()) paneRows[1].addView(label(context.getString(R.string.sticker_card_no_suggested)))
                suggested.forEach { paneRows[1].addView(it.view, chipParams()) }
                newRows += row0
                if (suggested.isNotEmpty()) newRows += suggested
                if (field != null) paneScrolls[0].post { paneScrolls[0].fullScroll(View.FOCUS_RIGHT) }
            }
            Pane.SETS -> {
                val sets = catalog.sets.map { set ->
                    val name = set.name.ifEmpty { context.getString(R.string.sticker_set_unsorted) }
                    val here = set.id == sticker.setId
                    Item(chip(if (here) "✓ $name" else name, selected = here) {
                        if (!here) change { c, id -> c.moveStickerToSet(id, set.id) }
                    }, ::noop)
                }.map { Item(it.view) { it.view.performClick() } }
                val half = (sets.size + 1) / 2
                val first = if (sets.size > 4) sets.take(half) else sets
                val second = if (sets.size > 4) sets.drop(half) else emptyList()
                first.forEach { paneRows[0].addView(it.view, chipParams()) }
                second.forEach { paneRows[1].addView(it.view, chipParams()) }
                newRows += first
                if (second.isNotEmpty()) newRows += second
            }
        }
        rows = newRows
        focus = StickerCardModel.move(focus, KeyEvent.KEYCODE_UNKNOWN, rows.map { it.size })
        showFocus()
    }

    private fun togglePane(target: Pane) {
        pane = if (pane == target) Pane.NONE else target
        tagField = null
        render()
    }

    private fun showFocus() {
        rows.forEachIndexed { r, row ->
            row.forEachIndexed { c, item ->
                val marked = keyFocusShown && r == focus.row && c == focus.column
                (item.view.background as? GradientDrawable)?.setStroke(if (marked) dp(2f) else 0, accentColor)
                if (item.view === previewFrame) {
                    (previewFrame.background as? GradientDrawable)?.setStroke(if (marked) dp(2f) else 0, accentColor)
                }
            }
        }
        val marked = rows.getOrNull(focus.row)?.getOrNull(focus.column)?.view
        if (keyFocusShown && marked != null) {
            (marked.parent?.parent as? HorizontalScrollView)?.let { scroll ->
                scroll.post { scroll.smoothScrollTo((marked.left - dp(24f)).coerceAtLeast(0), 0) }
            }
        }
    }

    private fun send(sticker: Sticker) {
        onSend(sticker)
        onClose()
    }

    private fun edit(sticker: Sticker) {
        if (sticker.animated) {
            Toast.makeText(context, context.getString(R.string.sticker_card_gif_not_editable), Toast.LENGTH_LONG).show()
        }
        val intent = Intent(context, StickerSettingsActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        if (!sticker.animated) intent.putExtra(StickerSettingsActivity.EXTRA_EDIT_STICKER, sticker.id)
        runCatching { context.startActivity(intent) }
        onClose()
    }

    private fun chip(text: String, selected: Boolean = false, bold: Boolean = false, onClick: () -> Unit): TextView =
        TextView(context).apply {
            this.text = text
            gravity = Gravity.CENTER
            maxLines = 1
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = if (selected || bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            setTextColor(if (selected) contrastOn(accentColor) else textColor)
            background = GradientDrawable().apply {
                cornerRadius = dp(13f).toFloat()
                setColor(if (selected) accentColor else chipColor)
            }
            setPadding(dp(10f), 0, dp(10f), 0)
            setOnClickListener {
                keyFocusShown = false
                onClick()
            }
        }

    private fun label(text: String): TextView = TextView(context).apply {
        this.text = text
        maxLines = 1
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        setTextColor(ColorUtils.setAlphaComponent(textColor, 0xC0))
        setPadding(dp(6f), 0, dp(6f), 0)
    }

    private fun chipParams() = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(ROW_DP - 6f)).apply {
        marginEnd = dp(4f)
    }

    private fun noop() = Unit

    private fun dp(value: Float): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    private fun contrastOn(color: Int): Int =
        if (ColorUtils.calculateLuminance(color) > 0.5) Color.BLACK else Color.WHITE

    companion object {
        /** Card height: the large picture, beside a row of buttons and two rows for the pane. */
        const val CARD_DP = 112f
        private const val ROW_DP = 34f
    }
}
