/*
 * 白い熊 fork (sk): the small views that the file dialog and the share dialog are put together from in code.
 */
package cx.ring.sk

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.widget.TextViewCompat

internal const val FILL = ViewGroup.LayoutParams.MATCH_PARENT
internal const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

internal fun Context.skDp(v: Float): Int = Math.round(v * resources.displayMetrics.density)
internal fun View.skDp(v: Float): Int = context.skDp(v)

/** A text of [sp], on lines of [line] sp where it is given. */
internal fun skText(c: Context, text: CharSequence, sp: Float, color: Int, bold: Boolean = false, line: Float = 0f, lines: Int = 0): TextView = TextView(c).apply {
    setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
    setTextColor(color)
    if (bold) typeface = Typeface.DEFAULT_BOLD
    includeFontPadding = false
    if (line > 0) {
        if (Build.VERSION.SDK_INT >= 28) isFallbackLineSpacing = false
        TextViewCompat.setLineHeight(this, TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, line, resources.displayMetrics).toInt())
    }
    if (lines > 0) { maxLines = lines; ellipsize = android.text.TextUtils.TruncateAt.END }
    this.text = text
}

internal fun skIcon(c: Context, icon: Int, color: Int): Drawable = ContextCompat.getDrawable(c, icon)!!.mutate().apply { setTint(color) }

internal fun skIconView(c: Context, icon: Int, color: Int): ImageView = ImageView(c).apply {
    setImageDrawable(skIcon(c, icon, color))
    scaleType = ImageView.ScaleType.FIT_CENTER
    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
}

/** The answer of a touch, inside corners of [radius] dp. */
internal fun skRipple(c: Context, radius: Float): Drawable =
    RippleDrawable(ColorStateList.valueOf(skColor(SkRole.PRESSED)), null, GradientDrawable().apply { cornerRadius = radius * c.resources.displayMetrics.density; setColor(Color.WHITE) })

/** A frame of [stroke] dp with corners of [radius] dp. */
internal fun skBox(c: Context, color: Int, stroke: Float, radius: Float, ground: Int = Color.TRANSPARENT): GradientDrawable = GradientDrawable().apply {
    cornerRadius = radius * c.resources.displayMetrics.density
    setColor(ground)
    setStroke(maxOf(1, c.skDp(stroke)), color)
}

/** An icon to tap, [size] dp to the finger and [icon] dp to the eye. */
internal fun skTool(c: Context, size: Float, icon: Float, onClick: () -> Unit): ImageView = ImageView(c).apply {
    val pad = c.skDp((size - icon) / 2)
    setPadding(pad, pad, pad, pad)
    scaleType = ImageView.ScaleType.FIT_CENTER
    background = skRipple(c, size / 2)
    setOnClickListener { onClick() }
}

/** An outlined pill with an icon before its words. */
internal fun skActionPill(c: Context, label: CharSequence, icon: Int, color: Int, sp: Float, main: Boolean = false, onClick: () -> Unit): TextView = TextView(c).apply {
    setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
    applySkPill(main)
    includeFontPadding = false
    text = label
    gravity = Gravity.CENTER
    maxLines = 1
    skPillIcon(icon, color)
    setOnClickListener { onClick() }
}

internal fun TextView.skPillIcon(icon: Int, color: Int) {
    val d = skIcon(context, icon, color)
    skDp(20f).let { d.setBounds(0, 0, it, it) }
    setCompoundDrawablesRelative(d, null, null, null)
    compoundDrawablePadding = skDp(8f)
}

/** A small pill of the search, 34 dp high: thick while it is [on]. */
internal fun skSmallPill(c: Context, on: Boolean, frame: Int, vararg inside: View, onClick: () -> Unit): LinearLayout = LinearLayout(c).apply {
    gravity = Gravity.CENTER_VERTICAL
    minimumHeight = skDp(34f)
    setPadding(skDp(11f), skDp(5f), skDp(11f), skDp(5f))
    background = skPillBackground(resources.displayMetrics.density, frame, Color.TRANSPARENT, on)
    isSelected = on
    inside.forEachIndexed { i, v -> addView(v, LinearLayout.LayoutParams(if (v is ImageView) skDp(18f) else WRAP, if (v is ImageView) skDp(18f) else WRAP).apply { if (i > 0) marginStart = skDp(6f) }) }
    setOnClickListener { onClick() }
}
