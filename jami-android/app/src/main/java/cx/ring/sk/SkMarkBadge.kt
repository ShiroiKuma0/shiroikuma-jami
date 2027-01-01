/*
 * 白い熊 fork (sk): the mark on a message chosen for forwarding — a wash over the row and, beside the
 * bubble, a round badge with its number, the order in which the messages were marked and in which they
 * are sent. It is drawn over the row and takes no room in it.
 */
package cx.ring.sk

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.view.View
import android.view.ViewGroup

/** [bubble] lies somewhere inside [row]; the badge stands at its [right] or left side, level with its top. */
class SkMarkBadge(private val row: ViewGroup, private val bubble: View?, private val right: Boolean, private val number: Int, private val wash: Int) : Drawable() {
    private val density = row.resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
        textSize = 13f * row.resources.displayMetrics.scaledDensity
    }
    private val place = Rect()
    private val pill = RectF()

    override fun draw(canvas: Canvas) {
        canvas.drawColor(wash)
        val label = number.toString()
        val tall = maxOf(24f * density, paint.fontSpacing + 4f * density)
        val wide = maxOf(tall, paint.measureText(label) + 12f * density)
        val edge = 4f * density
        place.set(0, 0, row.width, row.height)
        if (bubble != null && bubble.isAttachedToWindow && bubble.width > 0) {
            place.set(0, 0, bubble.width, bubble.height)
            runCatching { row.offsetDescendantRectToMyCoords(bubble, place) }
        }
        // where the bubble fills the row the badge lies over its corner
        val left = (if (right) place.right + edge else place.left - edge - wide).coerceIn(edge, maxOf(edge, row.width - wide - edge))
        val top = place.top.toFloat().coerceIn(0f, maxOf(0f, row.height - tall))
        val stroke = 2f * density
        pill.set(left, top, left + wide, top + tall)
        pill.inset(stroke / 2, stroke / 2)
        paint.style = Paint.Style.FILL
        paint.color = skColor(SkRole.BACKGROUND)
        canvas.drawRoundRect(pill, tall / 2, tall / 2, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = stroke
        paint.color = skColor(SkRole.MARK_ON)
        canvas.drawRoundRect(pill, tall / 2, tall / 2, paint)
        paint.style = Paint.Style.FILL
        canvas.drawText(label, pill.centerX(), pill.centerY() - (paint.ascent() + paint.descent()) / 2, paint)
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java") override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
