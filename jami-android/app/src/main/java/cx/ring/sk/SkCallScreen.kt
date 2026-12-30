/*
 * 白い熊 fork (sk): the call screen — the look shared by every 白い熊 app with calls (白い熊,
 * 2026-12-30; first built in 白い熊 臨電話).
 *
 *  - SkCallScreenLayout arranges every state of the screen from the size it is given: stacked on
 *    one panel, the picture at the left and a pane with name and controls at the right from 600 dp on.
 *  - SkPosterView is the caller's picture: whole, never cropped, no frame, fading into the ground.
 *  - SkCallButton is a round, labelled button. Off = outlined; on, Answer, Decline and End =
 *    filled. Those are the only filled buttons of the app, and only on call screens.
 *  - SkCallGrid sets its visible children in centred rows of three.
 */
package cx.ring.sk

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.AppCompatImageView
import androidx.appcompat.widget.AppCompatTextView
import androidx.core.widget.TextViewCompat
import cx.ring.R
import cx.ring.utils.FontPrefs
import cx.ring.utils.FontUtil

/** Fonts and sizes of the call screen, as set on the UI page. */
object SkCallLook {
    /** The font of [category]; a size that was never set is [defaultSp], not the global default. */
    fun font(view: TextView, category: String, defaultSp: Float, defaultWeight: Int) {
        val c = view.context
        val weight = FontPrefs.effectiveWeight(c, category).let { if (it != 0) it else defaultWeight }
        view.typeface = FontUtil.resolveTypeface(FontPrefs.effectiveFamily(c, category), weight) ?: Typeface.DEFAULT
        val size = FontPrefs.getSize(c, category)
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (size > 0f) size else defaultSp)
    }
}

class SkPosterView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) :
    AppCompatImageView(context, attrs) {
    private var fadeLeft = false
    private var fadeTop = false
    private var fadeRight = false
    private var fadeBottom = false
    private val mask = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }

    /** Which edges fade: those that do not lie on the edge of the screen. */
    fun setEdges(left: Boolean, top: Boolean, right: Boolean, bottom: Boolean) {
        if (fadeLeft == left && fadeTop == top && fadeRight == right && fadeBottom == bottom) return
        fadeLeft = left
        fadeTop = top
        fadeRight = right
        fadeBottom = bottom
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (drawable == null || width == 0 || height == 0) return
        val w = width.toFloat()
        val h = height.toFloat()
        val layer = canvas.saveLayer(0f, 0f, w, h, null)
        super.onDraw(canvas)
        if (fadeBottom) fade(canvas, 0f, h * 0.93f, 0f, h * 0.45f)
        if (fadeTop) fade(canvas, 0f, 0f, 0f, h * 0.14f)
        if (fadeLeft) fade(canvas, 0f, 0f, w * 0.22f, 0f)
        if (fadeRight) fade(canvas, w, 0f, w * 0.68f, 0f)
        canvas.restoreToCount(layer)
    }

    /** Clear at the first point, opaque from the second one on. */
    private fun fade(canvas: Canvas, x0: Float, y0: Float, x1: Float, y1: Float) {
        mask.shader = LinearGradient(x0, y0, x1, y1, 0, -0x1000000, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), mask)
    }
}

class SkCallScreenLayout @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) :
    ViewGroup(context, attrs) {
    private val density = resources.displayMetrics.density

    private val poster: SkPosterView? get() = findViewById(R.id.sk_poster)
    private val fallback: View? get() = findViewById(R.id.contact_bubble)
    /** The participants' tiles: VISIBLE = shown, INVISIBLE = kept laid out so that it can tell
     *  when video arrives, GONE = no part of the screen. */
    private val video: View? get() = findViewById(R.id.participant_overlay_container)
    private val text: View? get() = findViewById(R.id.sk_text)
    private val controls: View? get() = findViewById(R.id.sk_controls)

    private val places = HashMap<View, Rect>()
    private var fullVideo = false
    private var pictureHidden = false
    private var topInset = 0

    /** The name had to give way to the video: the running time is then shown elsewhere. */
    var textHidden = false
        private set

    /** Told after every layout. */
    var onArranged: (() -> Unit)? = null

    /** Picture in picture: the video or the picture alone. */
    fun setFullVideo(value: Boolean) {
        if (fullVideo == value) return
        fullVideo = value
        requestLayout()
    }

    /** No picture: our own camera is shown behind this view. */
    fun setPictureHidden(value: Boolean) {
        if (pictureHidden == value) return
        pictureHidden = value
        requestLayout()
    }

    fun setTopInset(value: Int) {
        if (topInset == value) return
        topInset = value
        requestLayout()
    }

    private fun dp(value: Float): Int = (value * density + 0.5f).toInt()

    private fun place(view: View?, left: Int, top: Int, width: Int, height: Int) {
        if (view != null) places[view] = Rect(left, top, left + width.coerceAtLeast(0), top + height.coerceAtLeast(0))
    }

    private fun heightOf(view: View?, width: Int, limit: Int): Int {
        if (view == null || view.visibility == GONE) return 0
        view.measure(
            MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST))
        return view.measuredHeight
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(w, h)
        places.clear()
        textHidden = false
        val showsVideo = video?.visibility == VISIBLE
        when {
            fullVideo -> {
                textHidden = true
                place(video, 0, 0, w, h)
                if (!showsVideo) placePicture(0, 0, w, h, centred = true)
            }
            w >= dp(WIDE_DP) || w > h -> arrangeSideBySide(w, h, showsVideo)
            else -> arrangeStacked(w, h, showsVideo)
        }
        for (index in 0 until childCount) {
            val child = getChildAt(index)
            if (child.visibility == GONE) continue
            val rect = places[child]
            child.measure(
                MeasureSpec.makeMeasureSpec(rect?.width() ?: 0, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(rect?.height() ?: 0, MeasureSpec.EXACTLY))
        }
    }

    private fun arrangeStacked(w: Int, h: Int, showsVideo: Boolean) {
        val controlsH = heightOf(controls, w, h)
        val controlsTop = h - controlsH
        place(controls, 0, controlsTop, w, controlsH)
        place(video, 0, 0, w, controlsTop)
        if (showsVideo) {
            textHidden = true
            return
        }
        val textH = heightOf(text, w, h)
        if (pictureHidden) {
            place(text, 0, controlsTop - textH, w, textH)
            return
        }
        // The name reaches up over the faded end of the picture — further where the screen is
        // short, so that the picture can still run to both sides.
        val free = controlsTop - textH
        val picture = hasPicture()
        val space = free + if (picture) dp(MAX_OVERLAP_DP) else 0
        val end = placePicture(0, if (picture) 0 else topInset, w, space, centred = false)
        place(text, 0, if (picture) minOf(end - dp(OVERLAP_DP), free) else minOf(end, free), w, textH)
    }

    private fun arrangeSideBySide(w: Int, h: Int, showsVideo: Boolean) {
        val pane = minOf(dp(PANE_DP), w / 2)
        val left = w - pane
        val controlsH = heightOf(controls, pane, h)
        val gap = dp(PANE_GAP_DP)
        val textInPane = heightOf(text, pane, h)
        val total = textInPane + gap + controlsH
        var pictureBottom = h
        if (total <= h - topInset) {
            val start = topInset + (h - topInset - total) / 2
            place(text, left, start, pane, textInPane)
            place(controls, left, start + textInPane + gap, pane, controlsH)
        } else {
            // A low, wide screen: the name goes under the picture, the pane is the controls'.
            place(controls, left, maxOf(0, h - controlsH), pane, minOf(controlsH, h))
            val textH = heightOf(text, left, h)
            place(text, 0, h - textH, left, textH)
            pictureBottom = h - textH + if (hasPicture() && !showsVideo) dp(OVERLAP_DP) else 0
        }
        place(video, 0, 0, left, pictureBottom)
        if (!showsVideo && !pictureHidden)
            placePicture(0, 0, left + if (hasPicture()) dp(BLEED_DP) else 0, pictureBottom, centred = true)
    }

    private fun hasPicture(): Boolean {
        val drawable = poster?.drawable ?: return false
        return drawable.intrinsicWidth > 0 && drawable.intrinsicHeight > 0
    }

    /** Fits the picture, or the round stand-in, into the box; answers where it ends. */
    private fun placePicture(x: Int, y: Int, w: Int, bottom: Int, centred: Boolean): Int {
        val h = (bottom - y).coerceAtLeast(0)
        if (!hasPicture()) {
            val size = minOf(dp(STAND_IN_DP), w * 7 / 10, h * 7 / 10)
            place(fallback, x + (w - size) / 2, y + (h - size) / 2, size, size)
            return bottom
        }
        val drawable = poster!!.drawable
        val scale = minOf(w.toFloat() / drawable.intrinsicWidth, h.toFloat() / drawable.intrinsicHeight)
        val pw = minOf(w, (drawable.intrinsicWidth * scale + 0.5f).toInt())
        val ph = minOf(h, (drawable.intrinsicHeight * scale + 0.5f).toInt())
        val px = x + (w - pw) / 2
        val py = if (centred) y + (h - ph) / 2 else y
        place(poster, px, py, pw, ph)
        val slack = dp(1f)
        poster?.setEdges(
            left = px > slack,
            top = py > slack,
            right = px + pw < measuredWidth - slack,
            bottom = py + ph < measuredHeight - slack)
        return py + ph
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        for (index in 0 until childCount) {
            val child = getChildAt(index)
            if (child.visibility == GONE) continue
            val rect = places[child]
            if (rect == null) child.layout(0, 0, 0, 0) else child.layout(rect.left, rect.top, rect.right, rect.bottom)
        }
        // Posted: what follows this view may ask for a layout of its own.
        onArranged?.let { post(it) }
    }

    private companion object {
        /** From this width on, the picture and the controls stand side by side. */
        const val WIDE_DP = 600f
        const val PANE_DP = 420f
        const val PANE_GAP_DP = 28f
        /** How far the name reaches up over the faded end of the picture. */
        const val OVERLAP_DP = 48f
        const val MAX_OVERLAP_DP = 120f
        /** How far the faded right end of the picture reaches in under the pane. */
        const val BLEED_DP = 28f
        const val STAND_IN_DP = 200f
    }
}

class SkCallButton @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) :
    LinearLayout(context, attrs) {
    private val density = resources.displayMetrics.density
    private val icon = AppCompatImageView(context)
    private val label = AppCompatTextView(context)
    private val kind: Int
    private val column: Int
    private val defaultDp: Int
    private val sizeKey: String

    /** On = filled with the accent, the icon in the ground's colour. */
    var isOn = false
        set(value) {
            if (field == value) return
            field = value
            paint()
        }

    init {
        val a = context.obtainStyledAttributes(attrs, R.styleable.SkCallButton)
        kind = a.getInt(R.styleable.SkCallButton_skCallKind, KIND_CONTROL)
        val src = a.getResourceId(R.styleable.SkCallButton_skCallIcon, 0)
        val words = a.getText(R.styleable.SkCallButton_skCallLabel)
        a.recycle()
        when (kind) {
            KIND_SMALL -> { defaultDp = 56; column = 84; sizeKey = FontPrefs.CALL_SIZE_SMALL }
            KIND_CONTROL -> { defaultDp = 64; column = 112; sizeKey = FontPrefs.CALL_SIZE_CONTROL }
            else -> { defaultDp = 78; column = 112; sizeKey = FontPrefs.CALL_SIZE_DECISION }
        }
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        val size = dp(defaultDp * FontPrefs.getCallSizePct(context, sizeKey) / 100f)
        minimumWidth = maxOf(dp(column.toFloat()), size + dp(8f))
        icon.scaleType = ImageView.ScaleType.FIT_CENTER
        val pad = size * 27 / 100
        icon.setPadding(pad, pad, pad, pad)
        icon.isFocusable = true
        if (src != 0) icon.setImageResource(src)
        addView(icon, LayoutParams(size, size))
        label.gravity = Gravity.CENTER
        label.maxLines = 1
        label.ellipsize = TextUtils.TruncateAt.END
        label.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        label.typeface = FontUtil.resolveTypeface(FontPrefs.effectiveFamily(context, FontPrefs.DEFAULT), 700)
            ?: Typeface.DEFAULT_BOLD
        label.setTextColor(skColor(SkRole.CALL_LABEL))
        TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(label, 9, 16, 1, TypedValue.COMPLEX_UNIT_SP)
        addView(label, LayoutParams(minimumWidth, dp(24f)).apply { topMargin = dp(4f) })
        if (words != null) setLabel(words)
        paint()
    }

    private fun dp(v: Float): Int = Math.round(v * density)

    fun setIcon(res: Int) = icon.setImageResource(res)

    fun setLabel(text: CharSequence) {
        if (TextUtils.equals(label.text, text)) return
        label.text = text
        icon.contentDescription = text
    }

    fun setLabel(res: Int) = setLabel(context.getText(res))

    /** What a screen reader says, where the word under the button is too short. */
    fun setDescription(res: Int) { icon.contentDescription = context.getText(res) }

    /** Only the round button takes the touch. */
    override fun setOnClickListener(l: OnClickListener?) = icon.setOnClickListener(l)

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        icon.isEnabled = enabled
        alpha = if (enabled) 1f else 0.4f
    }

    private fun paint() {
        val fill: Int
        val ink: Int
        var ring = 0
        when {
            kind == KIND_ANSWER -> { fill = skColor(SkRole.CALL_ACCEPT); ink = skColor(SkRole.CALL_ACCEPT_GLYPH) }
            kind == KIND_END -> { fill = skColor(SkRole.CALL_DECLINE); ink = skColor(SkRole.CALL_DECLINE_GLYPH) }
            isOn -> { fill = skColor(SkRole.CALL_CTRL_ACTIVE); ink = skColor(SkRole.CALL_ON_GLYPH) }
            else -> { fill = skColor(SkRole.CALL_CTRL_GROUND); ink = skColor(SkRole.CALL_CTRL); ring = dp(2f) }
        }
        val body = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(fill)
            if (ring > 0) setStroke(ring, ink)
        }
        val pressed = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(-1) }
        icon.background = RippleDrawable(ColorStateList.valueOf((ink and 0x00FFFFFF) or 0x4D000000), body, pressed)
        icon.imageTintList = ColorStateList.valueOf(ink)
        icon.isSelected = isOn
    }

    private companion object {
        // attrs: skCallKind
        const val KIND_SMALL = 0
        const val KIND_CONTROL = 1
        const val KIND_ANSWER = 2
        const val KIND_END = 3
    }
}

/** Its visible children in centred rows of three, all cells of one size. */
class SkCallGrid @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : ViewGroup(context, attrs) {
    private val gap = Math.round(resources.displayMetrics.density * 10f)
    private var cellW = 0
    private var cellH = 0

    private fun shown(): List<View> = (0 until childCount).map { getChildAt(it) }.filter { it.visibility != GONE }

    @SuppressLint("DrawAllocation")
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        val views = shown()
        for (v in views) v.measure(free, free)
        cellW = views.maxOfOrNull { it.measuredWidth } ?: 0
        cellH = views.maxOfOrNull { it.measuredHeight } ?: 0
        val limit = MeasureSpec.getSize(widthMeasureSpec)
        if (MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED) cellW = minOf(cellW, limit / COLUMNS)
        val rows = (views.size + COLUMNS - 1) / COLUMNS
        setMeasuredDimension(cellW * COLUMNS, if (rows == 0) 0 else rows * cellH + (rows - 1) * gap)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        shown().chunked(COLUMNS).forEachIndexed { row, line ->
            val start = (width - line.size * cellW) / 2
            val top = row * (cellH + gap)
            line.forEachIndexed { i, v ->
                // A child wider than its cell stays centred on it.
                val x = start + i * cellW + (cellW - v.measuredWidth) / 2
                v.layout(x, top, x + v.measuredWidth, top + v.measuredHeight)
            }
        }
    }

    private companion object { const val COLUMNS = 3 }
}
