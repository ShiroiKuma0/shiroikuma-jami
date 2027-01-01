/*
 * 白い熊 fork (sk): the search of the file dialog as it is seen — the field, the pills under it, the help
 * with the tags, "How to search". What it finds, and how the text changes, is SkFileSearch.kt's; the
 * filters above the results are SkSearchFilters.kt's.
 */
package cx.ring.sk

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Typeface
import android.text.Editable
import android.text.InputType
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cx.ring.R

/** The three ways to search; the sign of each stands in the place of an icon. */
internal enum class SkSearchWay(val sign: String, val label: Int, val role: SkRole) {
    NAME("Aa", R.string.sk_fd_search_name, SkRole.SEARCH_NAME),
    TAGS("--", R.string.sk_fd_search_tags, SkRole.SEARCH_TAGS),
    REGEX("^…$", R.string.sk_fd_search_regex, SkRole.SEARCH_REGEX),
}

/** One search, from the tap on its tool until it ends; it begins with the name. [changed] is called when something else is looked for, [laid] when only the look of the search changed. */
@SuppressLint("ViewConstructor")
internal class SkFileSearchUi(private val c: Context, private val changed: () -> Unit, private val laid: () -> Unit, private val end: () -> Unit) : LinearLayout(c) {
    /** What stands in the place of the path and the list while it is open. */
    enum class Panel { HOW, TAGS }

    var regex = false
        private set
    var panel: Panel? = null
        private set
    var kind: SkFoundKind? = null
        private set
    var tags = emptySet<String>()
        private set
    var untagged = false
        private set
    /** The tags of every name that was looked at, and the tag list. */
    private var all = SkCounted()
    private var list: List<SkTag> = emptyList()

    private val field = EditText(c)
    private val close = skTool(c, 40f, 20f) { if (text.isEmpty()) end() else { regex = false; panel = null; clearFilters(); write("") } }
    private val pills = SkFlow(c, c.skDp(6f))
    private val offers = LinearLayout(c)
    private val offerLine = LinearLayout(c)
    private var allTags: View? = null
    val help = RecyclerView(c)
    private val blocks = Blocks()

    val text: String get() = this.field.text.toString()

    /** The tags are searched as soon as " -- " stands in the text, and no longer when it is taken out. */
    private val way: SkSearchWay get() = when { regex -> SkSearchWay.REGEX; SkSearchText.tagsFrom(text) >= 0 -> SkSearchWay.TAGS; else -> SkSearchWay.NAME }
    private var drawn: SkSearchWay? = null

    /** What is looked for; null with an empty field, where the open directory stays in sight. */
    val spec: SkSearchSpec? get() = if (text.isBlank()) null else SkSearchSpec(if (regex) text else text.trim(), regex, kind, tags, untagged)

    private class TagInk(color: Int) : ForegroundColorSpan(color)
    private class TagBold : StyleSpan(Typeface.BOLD)

    init {
        orientation = VERTICAL
        setPadding(0, 0, 0, skDp(8f))
        addView(LinearLayout(c).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = skPillFrame(resources.displayMetrics.density, skColor(SkRole.PILL_FRAME), 0, false)
            setPadding(skDp(12f), 0, 0, 0)
            addView(skIconView(c, R.drawable.sk_ic_search, skColor(SkRole.FILE_TOOL)), LayoutParams(skDp(20f), skDp(20f)))
            addView(field, LayoutParams(0, WRAP, 1f).apply { marginStart = skDp(8f) })
            addView(close, LayoutParams(skDp(40f), skDp(40f)))
        }, LayoutParams(FILL, WRAP).apply { marginStart = skDp(14f); marginEnd = skDp(14f) })
        field.apply {
            background = null
            setPadding(0, 0, 0, 0)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setTextColor(skColor(SkRole.FIELD_TEXT))
            setHintTextColor(skColor(SkRole.TEXT_HINT))
            hint = c.getString(R.string.sk_fd_search_field)
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            setOnEditorActionListener { _, _, _ -> letKeyboardGo(); true }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable) { ink(s); if (panel == Panel.TAGS && way != SkSearchWay.TAGS) panel = null; draw(); changed() }
            })
        }
        addView(pills, LayoutParams(FILL, WRAP).apply { setMargins(skDp(14f), skDp(8f), skDp(14f), 0) })
        offerLine.apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(HorizontalScrollView(c).apply { isHorizontalScrollBarEnabled = false; addView(offers) }, LayoutParams(0, WRAP, 1f))
        }
        addView(offerLine, LayoutParams(FILL, WRAP).apply { setMargins(skDp(14f), skDp(8f), skDp(14f), 0) })
        help.layoutManager = LinearLayoutManager(c)
        help.adapter = blocks
        draw()
    }

    /** The part of the text that asks for tags, bold and in their colour. */
    private fun ink(s: Editable) {
        for (old in s.getSpans(0, s.length, TagInk::class.java)) s.removeSpan(old)
        for (old in s.getSpans(0, s.length, TagBold::class.java)) s.removeSpan(old)
        val from = if (way == SkSearchWay.TAGS) SkSearchText.tagsFrom(s.toString()) else -1
        if (from < 0) return
        s.setSpan(TagInk(skColor(SkRole.SEARCH_TAGS)), from, s.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        s.setSpan(TagBold(), from, s.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    fun begin() {
        field.requestFocus()
        field.post { c.getSystemService(InputMethodManager::class.java)?.showSoftInput(field, 0) }
    }

    fun letKeyboardGo() {
        c.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(windowToken, 0)
        field.clearFocus()
    }

    private fun write(to: String) { field.setText(to); field.setSelection(field.length()) }

    private fun go(to: SkSearchWay) {
        if (to != SkSearchWay.TAGS && panel == Panel.TAGS) panel = null
        if (to != way) when (to) {
            SkSearchWay.NAME -> { regex = false; write(SkSearchText.toName(text)) }
            SkSearchWay.TAGS -> { regex = false; write(SkSearchText.toTags(text)) }
            // a sign with nothing behind it was only the way of the tags
            SkSearchWay.REGEX -> { val bare = SkSearchText.word(text)?.isEmpty() == true && text.trimEnd().endsWith("--"); regex = true; write(if (bare) SkSearchText.toName(text) else text) }
        }
        draw(); laid()
    }

    fun show(to: Panel?) { panel = to; if (to != null) letKeyboardGo(); draw(); laid() }

    fun clearFilters() { kind = null; tags = emptySet(); untagged = false }
    fun kind(to: SkFoundKind?) { kind = if (kind == to) null else to; changed() }
    fun toggle(chip: String) {
        if (chip == SkSearchFilters.UNTAGGED) untagged = !untagged else SkSearchFilters.tagOf(chip).let { tags = if (it in tags) tags - it else tags + it }
        changed()
    }
    fun dropFilters() { clearFilters(); changed() }

    fun know(all: SkCounted, list: List<SkTag>) { this.all = all; this.list = list; drawOffers(); if (panel == Panel.TAGS) drawHelp() }

    /** In very little room only the field stays; the suggestions give way to the opened filters as well. */
    fun fit(veryLow: Boolean, noOffers: Boolean) {
        pills.visibility = if (veryLow) View.GONE else View.VISIBLE
        offerLine.visibility = if (veryLow || noOffers || way != SkSearchWay.TAGS || panel == Panel.HOW) View.GONE else View.VISIBLE
    }

    private fun word(text: String, color: Int, bold: Boolean = false, sp: Float = 15f) = skText(c, text, sp, color, bold, lines = 1)

    private var drawnPanel: Panel? = null
    private fun draw() {
        close.setImageDrawable(skIcon(c, R.drawable.sk_ic_f_close, skColor(SkRole.FILE_TOOL)))
        close.contentDescription = c.getString(if (text.isEmpty()) R.string.sk_fd_search_end else R.string.sk_fd_search_empty)
        val now = way
        if (now != drawn || panel != drawnPanel || pills.childCount == 0) {
            drawn = now; drawnPanel = panel
            val frame = skColor(SkRole.PILL_FRAME); val ink = skColor(SkRole.PILL_TEXT)
            pills.removeAllViews()
            for (w in SkSearchWay.entries) pills.addView(skSmallPill(c, w == now, frame, word(w.sign, skColor(w.role), true), word(c.getString(w.label), ink, w == now)) { go(w) })
            val open = panel == Panel.HOW
            pills.addView(skSmallPill(c, open, frame, skIconView(c, R.drawable.sk_ic_book_open, skColor(SkRole.SEARCH_HOW)), word(c.getString(R.string.sk_fd_search_how), ink, open)) { show(if (open) null else Panel.HOW) })
        }
        drawOffers()
        if (panel != null) drawHelp()
    }

    /** The tags that begin with the word being typed, and at the end of the line the way to all of them. */
    private fun drawOffers() {
        if (way != SkSearchWay.TAGS) return
        offers.removeAllViews()
        SkSearchText.offers(text, all, list).forEachIndexed { i, o ->
            offers.addView(chip(o, false) { write(SkSearchText.completed(text, o.tag)) }, LayoutParams(WRAP, WRAP).apply { if (i > 0) marginStart = skDp(6f) })
        }
        allTags?.let { offerLine.removeView(it) }
        val open = panel == Panel.TAGS; val ink = skColor(SkRole.PILL_TEXT)
        allTags = skSmallPill(c, open, skColor(SkRole.PILL_FRAME), word(c.getString(R.string.sk_fd_search_all_tags), ink, open, 14f), skIconView(c, R.drawable.sk_ic_drop_down, ink)) { show(if (open) null else Panel.TAGS) }
            .also { offerLine.addView(it, LayoutParams(WRAP, WRAP).apply { marginStart = skDp(8f) }) }
    }

    private fun chip(o: SkSearchText.Offer, on: Boolean, onClick: () -> Unit): View {
        val blue = skColor(SkRole.SEARCH_TAGS); val note = skColor(SkRole.TEXT_SECONDARY)
        val inside = listOfNotNull(word(o.tag, skColor(SkRole.DIALOG_TEXT), on, 14f), o.also.ifEmpty { null }?.let { word(it, note, sp = 13f) }, word(o.count.toString(), blue, sp = 13f))
        return skSmallPill(c, on, blue, *inside.toTypedArray(), onClick = onClick)
    }

    // ---- the panel in the place of the list; in blocks, so that thousands of tags are not drawn at once

    val title: Int get() = when { panel == Panel.TAGS -> R.string.sk_fd_search_choose; way == SkSearchWay.TAGS -> R.string.sk_fd_search_how_tags; way == SkSearchWay.REGEX -> R.string.sk_fd_search_how_regex; else -> R.string.sk_fd_search_how_name }

    private class Blocks : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        var of: List<() -> View> = emptyList()
        override fun getItemCount() = of.size
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = object : RecyclerView.ViewHolder(FrameLayout(parent.context).apply { layoutParams = RecyclerView.LayoutParams(FILL, WRAP); setPadding(0, 0, 0, skDp(6f)) }) {}
        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) = (holder.itemView as FrameLayout).run { removeAllViews(); addView(of[position](), FrameLayout.LayoutParams(FILL, WRAP)) }
    }

    private fun heading(text: String): () -> View = { skText(c, text, 14f, skColor(SkRole.TEXT_SECONDARY), true).apply { setPadding(0, skDp(8f), 0, 0) } }

    @SuppressLint("NotifyDataSetChanged")
    private fun drawHelp() {
        blocks.of = if (panel == Panel.TAGS) tagBlocks() else howBlocks()
        blocks.notifyDataSetChanged()
    }

    private fun tagBlocks(): List<() -> View> {
        val panel = SkSearchText.panel(text, all, list)
        val out = ArrayList<() -> View>()
        out += { skText(c, c.getString(R.string.sk_fd_search_choose_note), 14f, skColor(SkRole.TEXT_SECONDARY)) }
        fun chips(name: String, of: List<SkSearchText.Offer>) {
            if (of.isEmpty()) return
            out += heading(name)
            of.chunked(60).forEach { some -> out += { SkFlow(c, c.skDp(6f)).apply { some.forEach { o -> addView(chip(o, SkSearchText.has(this@SkFileSearchUi.text, o.tag, list)) { write(SkSearchText.toggled(this@SkFileSearchUi.text, o.tag, list)) }) } } } }
        }
        val tags = c.getString(R.string.sk_fd_search_group_tags)
        chips(c.getString(R.string.sk_fd_search_chosen), panel.chosen)
        panel.groups.forEach { (name, of) -> chips(name.ifEmpty { tags }, of) }
        chips(c.getString(R.string.sk_fd_search_group_codes), panel.codes)
        chips(c.getString(R.string.sk_fd_search_group_years), panel.years)
        // without a list every tag is only what was found
        chips(if (list.isEmpty()) tags else c.getString(R.string.sk_fd_search_unlisted), panel.unlisted)
        return out
    }

    private fun howBlocks(): List<() -> View> {
        val out = ArrayList<() -> View>()
        val ink = skColor(SkRole.DIALOG_TEXT); val note = skColor(SkRole.TEXT_SECONDARY)
        fun line(text: Int, color: Int) { out += { skText(c, c.getString(text), 15f, color, line = 20f) } }
        fun samples(of: List<Pair<String, Int>>, role: SkRole) = of.forEach { (sample, says) -> out += { explained(skSmallPill(c, false, skColor(role), word(sample, skColor(role), true, 14f)) { panel = null; write(sample); laid() }, says) } }
        when (way) {
            SkSearchWay.NAME -> { line(R.string.sk_fd_search_name_1, ink); line(R.string.sk_fd_search_name_2, ink); line(R.string.sk_fd_search_name_3, note) }
            SkSearchWay.TAGS -> {
                line(R.string.sk_fd_search_tags_1, ink); line(R.string.sk_fd_search_tags_2, ink)
                out += heading(c.getString(R.string.sk_fd_search_examples)); samples(TAG_SAMPLES, SkRole.SEARCH_TAGS)
                line(R.string.sk_fd_search_tags_3, note); line(R.string.sk_fd_search_tags_4, note)
            }
            SkSearchWay.REGEX -> {
                line(R.string.sk_fd_search_regex_1, ink)
                out += heading(c.getString(R.string.sk_fd_search_signs))
                REGEX_SIGNS.forEach { (sign, says) -> out += { explained(word(sign, skColor(SkRole.SEARCH_REGEX), true), says) } }
                out += heading(c.getString(R.string.sk_fd_search_examples)); samples(REGEX_SAMPLES, SkRole.SEARCH_REGEX)
            }
        }
        return out
    }

    /** What is explained and its explanation: side by side, or on a narrow screen under each other. */
    private fun explained(what: View, says: Int): View = LinearLayout(c).apply {
        val narrow = help.width < skDp(448f)
        val text: TextView = skText(c, c.getString(says), if (narrow) 14f else 15f, skColor(SkRole.DIALOG_TEXT), line = if (narrow) 18f else 19f)
        if (narrow) {
            orientation = VERTICAL
            addView(what, LayoutParams(WRAP, WRAP))
            addView(text, LayoutParams(FILL, WRAP).apply { marginStart = skDp(12f); topMargin = skDp(2f) })
        } else {
            gravity = Gravity.CENTER_VERTICAL
            addView(FrameLayout(c).apply { addView(what, FrameLayout.LayoutParams(WRAP, WRAP)) }, LayoutParams(0, WRAP, 0.35f))
            addView(text, LayoutParams(0, WRAP, 0.65f))
        }
    }

    private companion object {
        val TAG_SAMPLES = listOf(
            "sumo -- 相撲" to R.string.sk_fd_search_eg_both, "-- [227]" to R.string.sk_fd_search_eg_code, "-- 2019" to R.string.sk_fd_search_eg_year, "-- 相撲 歴史" to R.string.sk_fd_search_eg_and,
            "-- 相撲|歴史" to R.string.sk_fd_search_eg_or, "-- 相撲 -歴史" to R.string.sk_fd_search_eg_not, "--" to R.string.sk_fd_search_eg_all,
        )
        val REGEX_SIGNS = listOf(
            "." to R.string.sk_fd_search_sign_any, ".*" to R.string.sk_fd_search_sign_many, "^   $" to R.string.sk_fd_search_sign_ends, "[abc]   [0-9]" to R.string.sk_fd_search_sign_set, "\\d" to R.string.sk_fd_search_sign_digit,
            "*   +   ?   {4}" to R.string.sk_fd_search_sign_times, "a|b   ( )" to R.string.sk_fd_search_sign_or, "\\.   \\[   \\(" to R.string.sk_fd_search_sign_self,
        )
        val REGEX_SAMPLES = listOf(
            "\\.pdf$" to R.string.sk_fd_search_eg_pdf, "^IMG_2026" to R.string.sk_fd_search_eg_img, "\\.(jpg|png)$" to R.string.sk_fd_search_eg_pictures, "\\[227\\]" to R.string.sk_fd_search_eg_contains,
        )
    }
}
