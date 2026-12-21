package rocks.pkb.plektra.stickers

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.io.File
import java.util.concurrent.Executors
import rocks.pkb.plektra.R
import rocks.pkb.plektra.inputmethod.ui.KeyboardThemeColors
import rocks.pkb.plektra.stickers.StickerStripModel.Tab

/**
 * The sticker strip: one row of stickers at the top of the keyboard bar, with a row of tabs
 * (Favourites, Recent, the sets) above it. Hidden until [StickerKeyboard] opens it.
 *
 * Tap a sticker to send it; the strip stays open (item 5). While picking with keys the strip has an
 * accent border and the stickers fully on screen carry the letter (Q, W, E…) that sends them.
 */
internal class StickerStripView private constructor(context: Context) : LinearLayout(context) {

    companion object {
        /** A strip for a bar of the keyboard service; none for settings previews. */
        fun createFor(context: Context): StickerStripView? =
            if (StickerKeyboard.serviceOf(context) == null) null
            else StickerStripView(context).also(StickerKeyboard::register)

        private const val VISIBLE_CELLS = 5f
        private const val MIN_CELL_DP = 56f
        private const val MAX_CELL_DP = 96f
        private const val TAB_ROW_DP = 34f
    }

    private val store = StickerStore(context)
    private var catalog = StickerCatalog()
    private var tab: Tab = Tab.Favorites
    private var items: List<Sticker> = emptyList()
    private var picking = false

    private var textColor = Color.WHITE
    private var accentColor = 0xFFFFC107.toInt()
    private var chipColor = 0x33FFFFFF

    private val thumbnails = Thumbnails(store)
    private val adapter = StripAdapter()
    private val layoutManager = LinearLayoutManager(context, LinearLayoutManager.HORIZONTAL, false)

    private val tabsRow = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    private val tabsScroll = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        addView(tabsRow, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }
    private val closeButton = TextView(context).apply {
        text = "✕"
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        contentDescription = context.getString(R.string.sticker_strip_close)
        setOnClickListener { StickerKeyboard.close() }
    }
    private val list = RecyclerView(context).apply {
        layoutManager = this@StickerStripView.layoutManager
        adapter = this@StickerStripView.adapter
        itemAnimator = null
        overScrollMode = OVER_SCROLL_NEVER
        addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) = updateKeyLabels()
        })
    }
    private val emptyText = TextView(context).apply {
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        val pad = dp(12f)
        setPadding(pad, 0, pad, 0)
        visibility = GONE
    }
    private val body = FrameLayout(context).apply {
        addView(list, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        addView(emptyText, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    init {
        orientation = VERTICAL
        visibility = GONE
        layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        val header = LinearLayout(context).apply {
            orientation = HORIZONTAL
            addView(tabsScroll, LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
            addView(closeButton, LayoutParams(dp(TAB_ROW_DP + 8f), ViewGroup.LayoutParams.MATCH_PARENT))
        }
        addView(header, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(TAB_ROW_DP)))
        addView(body, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, cellSize()))
        applyColors()
    }

    // ---- Called by StickerKeyboard ----

    fun open() {
        catalog = store.load()
        (body.layoutParams as LayoutParams).height = cellSize()
        visibility = VISIBLE
        showTab(StickerStripModel.initialTab(catalog))
    }

    /** Shows the key letters and the accent border while picking with keys. */
    fun setPicking(on: Boolean) {
        if (picking == on) return
        picking = on
        applyColors()
        updateKeyLabels()
    }

    fun close() {
        if (visibility == GONE) return
        visibility = GONE
        adapter.submit(emptyList())
        thumbnails.clear()
    }

    /** Sends the [slot]-th sticker fully on screen (the one labelled with that letter). */
    fun sendSlot(slot: Int) {
        val first = layoutManager.findFirstCompletelyVisibleItemPosition()
        val last = layoutManager.findLastCompletelyVisibleItemPosition()
        if (first == RecyclerView.NO_POSITION) return
        val position = first + slot
        if (position <= last) items.getOrNull(position)?.let(::send)
    }

    fun stepTab(step: Int) {
        showTab(StickerStripModel.neighbour(StickerStripModel.tabs(catalog), tab, step))
    }

    fun scrollPage(direction: Int) {
        list.smoothScrollBy(direction * (list.width - cellSize()).coerceAtLeast(cellSize()), 0)
    }

    /** Takes the keyboard theme's colours. */
    fun applyTheme(colors: KeyboardThemeColors) {
        if (textColor == colors.textAndIcons && accentColor == colors.accent && chipColor == colors.statusBarButton) return
        textColor = colors.textAndIcons
        accentColor = colors.accent
        chipColor = colors.statusBarButton
        applyColors()
        if (visibility == VISIBLE) {
            renderTabs()
            adapter.notifyDataSetChanged()
        }
    }

    // ---- Contents ----

    private fun send(sticker: Sticker) {
        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        val service = StickerKeyboard.service(context) ?: return
        StickerSender.send(service, sticker)
    }

    private fun showTab(newTab: Tab) {
        tab = newTab
        items = StickerStripModel.stickers(catalog, tab)
        adapter.submit(items)
        list.scrollToPosition(0)
        emptyText.visibility = if (items.isEmpty()) VISIBLE else GONE
        emptyText.text = context.getString(
            when {
                catalog.stickers.isEmpty() -> R.string.sticker_strip_library_empty
                tab == Tab.Favorites -> R.string.sticker_strip_favorites_empty
                tab == Tab.Recent -> R.string.sticker_strip_recent_empty
                else -> R.string.sticker_set_empty
            }
        )
        renderTabs()
        list.post { updateKeyLabels() }
    }

    private fun renderTabs() {
        tabsRow.removeAllViews()
        var selectedChip: View? = null
        StickerStripModel.tabs(catalog).forEach { candidate ->
            val selected = candidate == tab
            val chip = TextView(context).apply {
                text = tabLabel(candidate)
                gravity = Gravity.CENTER
                maxLines = 1
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                setTextColor(if (selected) contrastOn(accentColor) else textColor)
                background = GradientDrawable().apply {
                    cornerRadius = dp(14f).toFloat()
                    setColor(if (selected) accentColor else chipColor)
                }
                setPadding(dp(12f), 0, dp(12f), 0)
                setOnClickListener { showTab(candidate) }
            }
            val params = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(TAB_ROW_DP - 8f)).apply {
                marginStart = dp(4f)
                marginEnd = dp(2f)
            }
            tabsRow.addView(chip, params)
            if (selected) selectedChip = chip
        }
        selectedChip?.let { chip -> tabsScroll.post { tabsScroll.smoothScrollTo((chip.left - dp(24f)).coerceAtLeast(0), 0) } }
    }

    private fun tabLabel(tab: Tab): String = when (tab) {
        Tab.Favorites -> "★ " + context.getString(R.string.sticker_favorites)
        Tab.Recent -> "🕘 " + context.getString(R.string.sticker_recent)
        is Tab.Set -> catalog.set(tab.id)?.name?.takeIf { it.isNotEmpty() }
            ?: context.getString(R.string.sticker_set_unsorted)
    }

    /** Letters on the stickers fully on screen, in order: Q, W, E… */
    private fun updateKeyLabels() {
        val first = layoutManager.findFirstCompletelyVisibleItemPosition()
        val last = layoutManager.findLastCompletelyVisibleItemPosition()
        for (index in 0 until list.childCount) {
            val child = list.getChildAt(index)
            val holder = list.getChildViewHolder(child) as? Cell ?: continue
            val position = holder.bindingAdapterPosition
            val label = if (picking && first != RecyclerView.NO_POSITION && position in first..last) {
                StickerStripModel.slotLabel(position - first)
            } else null
            holder.setKeyLabel(label)
        }
    }

    private fun applyColors() {
        background = if (picking) {
            GradientDrawable().apply {
                cornerRadius = dp(6f).toFloat()
                setStroke(dp(2f), accentColor)
                setColor(ColorUtils.setAlphaComponent(accentColor, 0x1A))
            }
        } else null
        closeButton.setTextColor(textColor)
        emptyText.setTextColor(ColorUtils.setAlphaComponent(textColor, 0xB0))
    }

    private fun cellSize(): Int {
        val width = resources.displayMetrics.widthPixels
        return (width / VISIBLE_CELLS).toInt().coerceIn(dp(MIN_CELL_DP), dp(MAX_CELL_DP))
    }

    private fun dp(value: Float): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    private fun contrastOn(color: Int): Int =
        if (ColorUtils.calculateLuminance(color) > 0.5) Color.BLACK else Color.WHITE

    // ---- Cells ----

    private inner class StripAdapter : RecyclerView.Adapter<Cell>() {
        private var stickers: List<Sticker> = emptyList()

        fun submit(newStickers: List<Sticker>) {
            stickers = newStickers
            notifyDataSetChanged()
        }

        override fun getItemCount(): Int = stickers.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Cell = Cell(FrameLayout(parent.context))

        override fun onBindViewHolder(holder: Cell, position: Int) {
            holder.bind(stickers[position], position)
            list.post { updateKeyLabels() }
        }
    }

    private inner class Cell(private val frame: FrameLayout) : RecyclerView.ViewHolder(frame) {
        private val image = ImageView(context).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            val pad = dp(5f)
            setPadding(pad, pad, pad, pad)
        }
        private val keyLabel = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            minWidth = dp(16f)
            setPadding(dp(3f), 0, dp(3f), 0)
            visibility = GONE
        }
        private val gifBadge = TextView(context).apply {
            text = "GIF"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 8f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(3f), 0, dp(3f), 0)
            visibility = GONE
        }

        init {
            val size = cellSize()
            frame.layoutParams = RecyclerView.LayoutParams(size, size)
            frame.addView(image, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            frame.addView(keyLabel, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.START).apply { setMargins(dp(3f), dp(3f), 0, 0) })
            frame.addView(gifBadge, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, dp(3f), dp(3f)) })
            frame.setOnClickListener { items.getOrNull(bindingAdapterPosition)?.let(::send) }
        }

        fun bind(sticker: Sticker, position: Int) {
            val size = cellSize()
            frame.layoutParams = (frame.layoutParams ?: RecyclerView.LayoutParams(size, size)).apply {
                width = size
                height = size
            }
            frame.contentDescription = sticker.tags.joinToString(", ").ifEmpty {
                context.getString(R.string.sticker_strip_cell, position + 1)
            }
            keyLabel.setTextColor(contrastOn(accentColor))
            keyLabel.background = GradientDrawable().apply {
                cornerRadius = dp(4f).toFloat()
                setColor(ColorUtils.setAlphaComponent(accentColor, 0xE0))
            }
            gifBadge.visibility = if (sticker.animated) VISIBLE else GONE
            gifBadge.setTextColor(Color.WHITE)
            gifBadge.background = GradientDrawable().apply {
                cornerRadius = dp(3f).toFloat()
                setColor(0x99000000.toInt())
            }
            image.tag = sticker.id
            image.setImageBitmap(null)
            thumbnails.load(sticker.pngFile, size) { bitmap ->
                if (image.tag == sticker.id) image.setImageBitmap(bitmap)
            }
        }

        fun setKeyLabel(label: String?) {
            keyLabel.text = label
            keyLabel.visibility = if (label == null) GONE else VISIBLE
        }
    }

    /** Small copies of the sticker PNGs, decoded off the main thread and kept while the strip is open. */
    private class Thumbnails(private val store: StickerStore) {
        private val executor = Executors.newSingleThreadExecutor()
        private val main = Handler(Looper.getMainLooper())
        private val cache = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
            override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
        }

        fun load(fileName: String, size: Int, onLoaded: (Bitmap) -> Unit) {
            val key = "$fileName@$size"
            cache.get(key)?.let { onLoaded(it); return }
            executor.execute {
                val bitmap = decode(store.file(fileName), size) ?: return@execute
                main.post {
                    cache.put(key, bitmap)
                    onLoaded(bitmap)
                }
            }
        }

        fun clear() = cache.evictAll()

        private fun decode(file: File, size: Int): Bitmap? = runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= size && bounds.outHeight / (sample * 2) >= size) sample *= 2
            BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
        }.getOrNull()
    }
}
