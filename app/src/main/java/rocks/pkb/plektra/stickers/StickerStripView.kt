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
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.GridLayoutManager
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
 *
 * Batch E: a long press opens the sticker's card above the strip ([StickerCardView]); 🔍 (or Space
 * while picking) opens the search, typed with the hardware keys ([StickerTextField]).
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

    // ---- Batch E: card and search ----
    private val card = StickerCardView(context, store, thumbnails::load, onSend = ::send, onClose = ::closeCard)
    private val cardKeys: (Int, KeyEvent?) -> Boolean = { keyCode, event -> card.onKey(keyCode, event) }
    private val searchKeys: (Int, KeyEvent?) -> Boolean = ::onSearchKey
    /** Non-null while the strip shows search results. */
    private var searchQuery: String? = null
    /** Non-null while the search is being typed. */
    private var searchField: StickerTextField? = null
    private val adapter = StripAdapter()
    /** E3: stickers in 1 to 3 rows, filling each column top to bottom. */
    private val layoutManager = GridLayoutManager(context, 1, GridLayoutManager.HORIZONTAL, false)
    var rows: Int = 1
        private set
    private val rowsButton = TextView(context).apply {
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        typeface = Typeface.DEFAULT_BOLD
        contentDescription = context.getString(R.string.sticker_strip_rows)
        setOnClickListener { cycleRows() }
    }

    private val tabsRow = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    private val tabsScroll = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        addView(tabsRow, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }
    private val searchBox = TextView(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        maxLines = 1
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        setPadding(dp(10f), 0, dp(10f), 0)
        visibility = GONE
        setOnClickListener { openSearch() }
    }
    private val searchButton = TextView(context).apply {
        text = "🔍"
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        contentDescription = context.getString(R.string.sticker_search)
        setOnClickListener { if (searchQuery == null) openSearch() else closeSearch() }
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
            addView(searchBox, LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
            addView(rowsButton, LayoutParams(dp(TAB_ROW_DP + 4f), ViewGroup.LayoutParams.MATCH_PARENT))
            addView(searchButton, LayoutParams(dp(TAB_ROW_DP + 4f), ViewGroup.LayoutParams.MATCH_PARENT))
            addView(closeButton, LayoutParams(dp(TAB_ROW_DP + 8f), ViewGroup.LayoutParams.MATCH_PARENT))
        }
        // The card sits above the strip, on top of the keyboard bar.
        addView(card, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(StickerCardView.CARD_DP)).apply {
            bottomMargin = dp(4f)
        })
        addView(header, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(TAB_ROW_DP)))
        addView(body, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, cellSize()))
        applyColors()
    }

    // ---- Called by StickerKeyboard ----

    fun open() {
        card.hide()
        searchQuery = null
        searchField = null
        catalog = store.load()
        applyRows(catalog.stripRows)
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
        closeOverlays()
        visibility = GONE
        adapter.submit(emptyList())
        thumbnails.clear()
    }

    /** Sends the sticker labelled with the letter of [slot] (row × 10 + column, E3). */
    fun sendSlot(slot: Int) {
        positionOfSlot(slot)?.let { items.getOrNull(it) }?.let(::send)
    }

    /** E3: 1 → 2 → 3 → 1 rows, remembered. */
    fun cycleRows() {
        catalog = store.update { it.withNextStripRows() }
        applyRows(catalog.stripRows)
    }

    /** E4: scrolls by [share] of the strip's width (from a swipe on the touch keyboard). */
    fun scrollByShare(share: Float) {
        if (visibility != VISIBLE || card.isShowing) return
        list.scrollBy((share * list.width).toInt(), 0)
    }

    private fun applyRows(count: Int) {
        rows = count.coerceIn(1, StickerCatalog.MAX_STRIP_ROWS)
        layoutManager.spanCount = rows
        (body.layoutParams as LayoutParams).height = cellSize() * rows
        body.requestLayout()
        rowsButton.text = "⇕$rows"
        list.post { updateKeyLabels() }
    }

    /** The columns fully on screen, or null when none is. */
    private fun visibleColumns(): IntRange? {
        val first = layoutManager.findFirstCompletelyVisibleItemPosition()
        val last = layoutManager.findLastCompletelyVisibleItemPosition()
        if (first == RecyclerView.NO_POSITION || last == RecyclerView.NO_POSITION) return null
        // A column that starts on screen but whose first cell is cut off is not counted.
        val firstColumn = (first + rows - 1) / rows
        return firstColumn..(last / rows)
    }

    private fun positionOfSlot(slot: Int): Int? {
        val columns = visibleColumns() ?: return null
        if (columns.first + slot % StickerStripModel.ROW_WIDTH > columns.last) return null
        val position = StickerStripModel.positionOf(slot, rows, columns.first)
        return position.takeIf { it in items.indices }
    }

    fun stepTab(step: Int) {
        leaveSearch()
        showTab(StickerStripModel.neighbour(StickerStripModel.tabs(catalog), tab, step))
    }

    /** E1: Shift + the letter of a sticker while picking opens its card. */
    fun openCardForSlot(slot: Int) {
        positionOfSlot(slot)?.let { items.getOrNull(it) }?.let { openCard(it, byKeys = true) }
    }

    /** The card and the search let go of the keys; the strip shows its tab again. */
    fun closeOverlays() {
        val hadCard = card.isShowing
        card.hide()
        releaseKeys()
        val searching = searchQuery != null
        searchQuery = null
        searchField = null
        if (visibility == VISIBLE && (hadCard || searching)) {
            renderHeader()
            refreshKeepingScroll()
        }
    }

    // ---- E1: the card ----

    private fun openCard(sticker: Sticker, byKeys: Boolean) {
        searchField = null
        card.show(sticker.id, byKeys)
        StickerKeyboard.keyHandler = cardKeys
        renderHeader()
    }

    private fun closeCard() {
        if (!card.isShowing) return
        card.hide()
        releaseKeys()
        // Changes made on the card show now, not while it was open.
        refreshKeepingScroll()
    }

    private fun releaseKeys() {
        val handler = StickerKeyboard.keyHandler
        if (handler === cardKeys || handler === searchKeys) StickerKeyboard.keyHandler = null
    }

    /** Reloads the stickers of the tab or the search, keeping the place in the list. */
    private fun refreshKeepingScroll() {
        catalog = store.load()
        val query = searchQuery
        if (query == null && tab !in StickerStripModel.tabs(catalog)) {
            showTab(StickerStripModel.initialTab(catalog))
            return
        }
        val position = layoutManager.findFirstVisibleItemPosition()
        val offset = list.getChildAt(0)?.left ?: 0
        items = if (query != null) StickerCardModel.search(catalog, query) else StickerStripModel.stickers(catalog, tab)
        adapter.submit(items)
        if (position != RecyclerView.NO_POSITION) layoutManager.scrollToPositionWithOffset(position, offset)
        updateEmptyText()
        if (query == null) renderTabs()
        list.post { updateKeyLabels() }
    }

    // ---- E2: search ----

    /** Opens the search, or goes back to typing it. */
    fun openSearch() {
        card.hide()
        val query = searchQuery ?: ""
        val starting = searchQuery == null
        searchQuery = query
        searchField = StickerTextField(query, telex = { StickerTextField.telexOptions(context) })
        StickerKeyboard.keyHandler = searchKeys
        renderHeader()
        if (starting) applySearch()
    }

    private fun onSearchKey(keyCode: Int, event: KeyEvent?): Boolean {
        val field = searchField ?: return false
        val repeat = (event?.repeatCount ?: 0) > 0
        when (field.onKey(keyCode, StickerTextField.charFor(keyCode, event), repeat)) {
            StickerTextField.Outcome.Changed -> {
                searchQuery = field.text
                applySearch()
            }
            StickerTextField.Outcome.Submit -> {
                // Back to picking among the results: Q…P send them.
                searchField = null
                releaseKeys()
                if (!StickerKeyboard.isPicking) StickerKeyboard.togglePicking()
                renderHeader()
            }
            StickerTextField.Outcome.Cancel -> closeSearch()
            StickerTextField.Outcome.Ignored -> Unit
        }
        return true // nothing typed for the search reaches the app
    }

    private fun closeSearch() {
        leaveSearch()
        showTab(tab)
    }

    private fun leaveSearch() {
        if (searchQuery == null) return
        searchQuery = null
        searchField = null
        releaseKeys()
        renderHeader()
    }

    private fun applySearch() {
        catalog = store.load()
        items = StickerCardModel.search(catalog, searchQuery.orEmpty())
        adapter.submit(items)
        list.scrollToPosition(0)
        updateEmptyText()
        renderHeader()
        list.post { updateKeyLabels() }
    }

    private fun renderHeader() {
        val query = searchQuery
        tabsScroll.visibility = if (query == null) VISIBLE else GONE
        searchBox.visibility = if (query == null) GONE else VISIBLE
        if (query != null) {
            val typing = searchField != null
            searchBox.text = when {
                query.isEmpty() && typing -> context.getString(R.string.sticker_search_hint) + " ▌"
                query.isEmpty() -> context.getString(R.string.sticker_search_hint)
                typing -> "$query▌"
                else -> query
            }
            searchBox.alpha = if (query.isEmpty()) 0.7f else 1f
        }
        searchButton.background = if (query != null) GradientDrawable().apply {
            cornerRadius = dp(14f).toFloat()
            setColor(accentColor)
        } else null
        searchButton.setTextColor(textColor)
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
        updateEmptyText()
        renderTabs()
        list.post { updateKeyLabels() }
    }

    private fun updateEmptyText() {
        emptyText.visibility = if (items.isEmpty()) VISIBLE else GONE
        emptyText.text = context.getString(
            when {
                catalog.stickers.isEmpty() -> R.string.sticker_strip_library_empty
                searchQuery?.isEmpty() == true -> R.string.sticker_search_hint
                searchQuery != null -> R.string.sticker_search_none
                tab == Tab.Favorites -> R.string.sticker_strip_favorites_empty
                tab == Tab.Recent -> R.string.sticker_strip_recent_empty
                else -> R.string.sticker_set_empty
            }
        )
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
                setOnClickListener {
                    if (card.isShowing) closeCard()
                    leaveSearch()
                    showTab(candidate)
                }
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

    /** Letters on the stickers fully on screen: Q, W, E… on the first row, A, S, D… and Z, X, C… below (E3). */
    private fun updateKeyLabels() {
        val columns = if (picking) visibleColumns() else null
        for (index in 0 until list.childCount) {
            val child = list.getChildAt(index)
            val holder = list.getChildViewHolder(child) as? Cell ?: continue
            val position = holder.bindingAdapterPosition
            val column = position / rows
            val label = if (columns != null && position >= 0 && column in columns) {
                StickerStripModel.slotLabel(position % rows, column - columns.first)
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
        rowsButton.setTextColor(textColor)
        searchBox.setTextColor(textColor)
        searchBox.background = GradientDrawable().apply {
            cornerRadius = dp(14f).toFloat()
            setColor(chipColor)
        }
        card.applyTheme(textColor, accentColor, chipColor)
        renderHeader()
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
            frame.setOnClickListener {
                // With the card open, a tap on the strip closes it rather than sending.
                if (card.isShowing) closeCard() else items.getOrNull(bindingAdapterPosition)?.let(::send)
            }
            frame.setOnLongClickListener {
                val sticker = items.getOrNull(bindingAdapterPosition) ?: return@setOnLongClickListener false
                frame.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                openCard(sticker, byKeys = false)
                true
            }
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
