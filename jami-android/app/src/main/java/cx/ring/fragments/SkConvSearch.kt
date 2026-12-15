/*
 *  shiroikuma.jami fork, SK-CONVSEARCH (白い熊, 2026-12-15): search in this conversation.
 *
 *  “Clicking on search before anything is entered shouldn't empty the conversation” and “search should
 *  show 1/12 items with forward and backward navigation”. The history stays on screen; each match is
 *  reached by jumping there and framing the message. The matches are counted newest first: ▲ goes to an
 *  older one, ▼ to a newer one, and the Enter key to the next older one.
 *
 *  The bar (sk_conv_search_bar.xml) sits under the conversation's header with one pane and opens from the
 *  magnifier there. With two panes SkWideFilterRow moves it into the band beside the filter pills, where it
 *  is always visible ([inBand]) and the header's magnifier is hidden.
 */
package cx.ring.fragments

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.RecyclerView
import cx.ring.R
import cx.ring.sk.SkRole
import cx.ring.sk.skColor
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.disposables.Disposable
import net.jami.model.interaction.Interaction

class SkConvSearch(
    val bar: View,
    private val list: RecyclerView,
    private val search: (String) -> Single<List<Interaction>>,
    private val positionOf: (String) -> Int,
    private val jump: (String) -> Unit,
    private val onInBandChanged: (Boolean) -> Unit,
) {
    private val field: EditText = bar.findViewById(R.id.sk_search_field)
    private val count: TextView = bar.findViewById(R.id.sk_search_count)
    private val older: View = bar.findViewById(R.id.sk_search_older)
    private val newer: View = bar.findViewById(R.id.sk_search_newer)
    private val close: View = bar.findViewById(R.id.sk_search_close)
    private val handler = Handler(Looper.getMainLooper())
    private var pending: Disposable? = null
    private var matches: List<String> = emptyList()
    private var index = -1

    /** The message framed on screen, or null. */
    var highlightId: String? = null
        private set

    /** True while the bar lives in the band beside the pills, where it is always shown. */
    var inBand = false
        set(value) {
            if (field == value) return
            field = value
            if (value) bar.isVisible = true
            else if (!isActive()) bar.isVisible = false
            onInBandChanged(value)
        }

    private val runQuery = Runnable { query(field.text?.toString().orEmpty().trim()) }

    private val frame = object : RecyclerView.ItemDecoration() {
        private val dp = list.resources.displayMetrics.density
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3 * dp }
        private val rect = RectF()
        private val a = IntArray(2)
        private val b = IntArray(2)
        override fun onDrawOver(c: Canvas, parent: RecyclerView, state: RecyclerView.State) {
            val id = highlightId ?: return
            val pos = positionOf(id).takeIf { it >= 0 } ?: return
            val row = parent.layoutManager?.findViewByPosition(pos) ?: return
            val target = row.findViewById<View>(R.id.message_content)?.takeIf { it.isShown && it.width > 0 } ?: row
            parent.getLocationInWindow(a); target.getLocationInWindow(b)
            val x = (b[0] - a[0]).toFloat(); val y = (b[1] - a[1]).toFloat()
            val inset = 1.5f * dp
            rect.set(x - inset, y - inset, x + target.width + inset, y + target.height + inset)
            paint.color = skColor(SkRole.ACCENT)
            c.drawRoundRect(rect, 18 * dp, 18 * dp, paint)
        }
    }

    init {
        bar.findViewById<ImageView>(R.id.sk_search_icon)
            ?.setColorFilter(skColor(SkRole.BAR_ICON_SEARCH))
        list.addItemDecoration(frame)
        field.doAfterTextChanged {
            handler.removeCallbacks(runQuery)
            handler.postDelayed(runQuery, 300)
        }
        field.setOnEditorActionListener { _, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH || event?.keyCode == KeyEvent.KEYCODE_ENTER) { step(+1); true } else false
        }
        older.setOnClickListener { step(+1) }
        newer.setOnClickListener { step(-1) }
        close.setOnClickListener { close() }
    }

    fun isActive(): Boolean = bar.isVisible && (!inBand || !field.text.isNullOrBlank())

    /** The header's magnifier (one pane): show the bar and type. */
    fun open() {
        bar.isVisible = true
        field.requestFocus()
        (bar.context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
            .showSoftInput(field, InputMethodManager.SHOW_IMPLICIT)
    }

    fun close() {
        field.setText("")
        handler.removeCallbacks(runQuery)
        clear()
        (bar.context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(field.windowToken, 0)
        field.clearFocus()
        if (!inBand) bar.isVisible = false
    }

    fun release() {
        handler.removeCallbacks(runQuery)
        pending?.dispose()
        list.removeItemDecoration(frame)
    }

    private fun clear() {
        pending?.dispose(); pending = null
        matches = emptyList(); index = -1
        if (highlightId != null) { highlightId = null; list.invalidate() }
        showCount()
    }

    private fun query(text: String) {
        clear()
        if (text.isEmpty()) return
        count.text = "…"; count.isVisible = true
        pending = search(escape(text)).subscribe({ found ->
            matches = found.sortedByDescending { it.timestamp }.mapNotNull { it.messageId }.distinct()
            index = if (matches.isEmpty()) -1 else 0
            showCount()
            if (index >= 0) go()
        }, { count.text = "!" })
    }

    private fun step(d: Int) {
        if (matches.isEmpty()) return
        index = (index + d).coerceIn(0, matches.size - 1)
        showCount(); go()
    }

    private fun go() {
        val id = matches.getOrNull(index) ?: return
        highlightId = id
        jump(id)
        list.invalidate()
    }

    private fun showCount() {
        val searching = !field.text.isNullOrBlank()
        count.isVisible = searching
        older.isVisible = searching && matches.size > 1
        newer.isVisible = searching && matches.size > 1
        if (searching) count.text = bar.context.getString(R.string.sk_search_count, index + 1, matches.size)
        older.isEnabled = index < matches.size - 1
        newer.isEnabled = index > 0
        older.alpha = if (older.isEnabled) 1f else 0.35f
        newer.alpha = if (newer.isEnabled) 1f else 0.35f
    }

    companion object {
        /** The daemon reads the query as a regular expression; the user means the letters typed. */
        fun escape(s: String): String = buildString {
            for (ch in s) { if (ch in "\\^$.|?*+()[]{}/") append('\\'); append(ch) }
        }
    }
}
