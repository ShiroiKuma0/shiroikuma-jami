/*
 * 白い熊 fork (sk): the scroll grip of a long list inside a dialog — 72 dp long, at most a third of the
 * list's height, 6 dp wide and 8 dp while held, on a 1.25 dp line at the right edge. Only the grip is
 * dragged; every other touch goes through to the list below. Where [count] is given, the figure floats
 * beside [corner] without a frame, the ground coming up softly around it. A port of 白い熊 記事's
 * sk/SkScrollBar.java, for lists laid out by a GridLayoutManager.
 */
package cx.ring.sk

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.MarginLayoutParams
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlin.math.abs

@SuppressLint("ViewConstructor")
class SkScrollGrip(
    context: Context, private val list: RecyclerView, private val corner: View? = null, private val count: (() -> String)? = null
) : View(context) {
    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val letters = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT_BOLD
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 17f, resources.displayMetrics)
        textAlign = Paint.Align.RIGHT
    }
    private val box = RectF()
    private var held = false
    private var heldPart = 0f
    private var heldAt = 0f

    init {
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) = invalidate()
        })
        list.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> invalidate() }
    }

    /** What a row takes, its margins included. */
    private fun tall(v: View): Int = v.height + (v.layoutParams as MarginLayoutParams).let { it.topMargin + it.bottomMargin }

    private val manager get() = list.layoutManager as GridLayoutManager

    /** Entries out of sight, at the least one while anything can be scrolled to. */
    private fun more(): Int = (manager.itemCount - list.childCount).coerceAtLeast(1)

    /** How far the list is scrolled, 0 to 1; below 0 where everything fits. */
    private fun part(): Float {
        val up = list.canScrollVertically(-1)
        val down = list.canScrollVertically(1)
        if (!up && !down) return -1f
        if (!down) return 1f
        if (!up) return 0f
        val first = list.getChildAt(0) ?: return 0f
        val gone = (list.paddingTop - first.top).toFloat() / tall(first).coerceAtLeast(1) * manager.spanCount
        return ((list.getChildAdapterPosition(first) + gone) / more()).coerceIn(0f, 1f)
    }

    private fun scrollTo(part: Float) {
        if (part >= 1f) { manager.scrollToPositionWithOffset(manager.itemCount - 1, 0); return }
        val spans = manager.spanCount
        val row = part * more() / spans
        val tall = list.getChildAt(0)?.let { tall(it) } ?: 0
        manager.scrollToPositionWithOffset(row.toInt() * spans, -Math.round((row - row.toInt()) * tall))
    }

    private fun grip() = minOf(72 * d, height / 3f)
    private fun top(part: Float) = part * (height - grip())

    override fun onDraw(canvas: Canvas) {
        val part = if (held) heldPart else part()
        if (part >= 0 && height > 0) {
            val right = width.toFloat()
            val middle = right - 3 * d
            paint.color = skColor(SkRole.DIVIDER)
            canvas.drawRect(middle - 0.625f * d, 0f, middle + 0.625f * d, height.toFloat(), paint)
            val wide = (if (held) 8 else 6) * d
            box.set(right - wide, top(part), right, top(part) + grip())
            paint.color = skColor(SkRole.FILE_GRIP)
            canvas.drawRoundRect(box, wide / 2, wide / 2, paint)
        }
        val text = count?.invoke().orEmpty()
        if (text.isNotEmpty() && corner != null && corner.width > 0) drawCount(canvas, text, corner)
    }

    private fun drawCount(canvas: Canvas, text: String, corner: View) {
        val right = corner.left - left - 12 * d
        val middle = (corner.top - top).toFloat()
        val left = right - letters.measureText(text)
        // Whole beneath the digits and gone 14 dp further out; in layers, since not every system draws a blur.
        val ground = skColor(SkRole.COUNT_GROUND)
        var covered = 0f
        for (i in 1..12) {
            val t = i / 12f
            val cover = t * t * (3 - 2 * t) * 0.97f
            val out = 3 * d + 11 * d * (1 - t)
            paint.color = (ground and 0x00FFFFFF) or (Math.round((ground ushr 24) * (cover - covered) / (1 - covered)) shl 24)
            covered = cover
            val half = 10 * d + out
            box.set(left - out, middle - half, right + out, middle + half)
            canvas.drawRoundRect(box, half, half, paint)
        }
        letters.color = skColor(SkRole.COUNT_TEXT)
        canvas.drawText(text, right, middle - (letters.ascent() + letters.descent()) / 2, letters)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val part = part()
                if (part < 0 || e.x < width - 20 * d || e.y < top(part) - 10 * d || e.y > top(part) + grip() + 10 * d) return false
                held = true
                heldPart = part
                heldAt = e.y - top(part)   // from here on, so that the grip does not jump
                list.stopScroll()
                parent?.requestDisallowInterceptTouchEvent(true)
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
            MotionEvent.ACTION_MOVE -> {
                val part = ((e.y - heldAt) / (height - grip()).coerceAtLeast(1f)).coerceIn(0f, 1f)
                if (abs(part - heldPart) > 0f) { heldPart = part; scrollTo(part) }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> held = false
        }
        invalidate()
        return true
    }
}
