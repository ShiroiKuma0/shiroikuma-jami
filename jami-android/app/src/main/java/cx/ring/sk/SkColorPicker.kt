/*
 * 白い熊 fork (sk): the dialog that chooses any colour — a live preview, then sliders and the code, which follow
 * each other. The UI page and the editor of the share pills share it; the editor shows the pill itself as
 * the preview, and the swatches, and has no transparency.
 */
package cx.ring.sk

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import cx.ring.R
import cx.ring.utils.DialogTheme
import cx.ring.utils.showThemed

internal object SkColorPicker {
    /** What is offered to choose from, the same in every 白い熊 app: values of the user's, not colours of the look. */
    val SWATCHES: List<Int> = listOf(0xFF3399FF, 0xFFFFFF00, 0xFF8C8C00, 0xFFFF2222, 0xFFFF8800, 0xFF33DD33, 0xFF00DDEE, 0xFFFFFFFF).map { it.toInt() }

    fun disc(c: Context, color: Int): Drawable = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color); setStroke(maxOf(1, c.skDp(1f)), skColor(SkRole.DIVIDER)) }

    /** The chosen one has a ring around it with the ground between, so that yellow shows it too. */
    fun swatch(c: Context, color: Int, chosen: Boolean): Drawable = if (!chosen) disc(c, color) else LayerDrawable(arrayOf(
        GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.TRANSPARENT); setStroke(c.skDp(3f), skColor(SkRole.ACCENT)) }, InsetDrawable(disc(c, color), c.skDp(5f))))

    private fun hex(c: Int): String = if ((c ushr 24) == 0xFF) String.format("#%06X", c and 0xFFFFFF) else String.format("#%08X", c)

    /**
     * With [onDefault] there is a button that goes back to the default. With a [preview] that is drawn anew for every
     * colour, there are the swatches too and the colour is always opaque; without one a field of the colour is shown.
     */
    fun show(ctx: Context, title: CharSequence, initial: Int, onDefault: (() -> Unit)? = null, preview: ((Int) -> View)? = null, onPick: (Int) -> Unit) {
        val opaque = preview != null
        var now = if (opaque) initial or (0xFF shl 24) else initial
        val top = FrameLayout(ctx)
        val row = LinearLayout(ctx)
        val code = EditText(ctx).apply {
            hint = if (opaque) "#RRGGBB" else "#AARRGGBB"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setPadding(0, ctx.skDp(10f), 0, ctx.skDp(2f))
        }
        // by the shift of the channel in the colour
        val names = linkedMapOf(24 to R.string.sk_set_col_alpha, 16 to R.string.sk_set_col_red, 8 to R.string.sk_set_col_green, 0 to R.string.sk_set_col_blue).apply { if (opaque) remove(24) }
        val labels = names.mapValues { skText(ctx, "", 12f, skColor(SkRole.TEXT_SECONDARY)).apply { setPadding(0, ctx.skDp(6f), 0, 0) } }
        val bars = names.mapValues { SeekBar(ctx).apply { max = 255 } }
        var filling = false

        /** Everything follows [to], but not the field that is being written in. */
        fun set(to: Int, written: Boolean = false) {
            now = if (opaque) to or (0xFF shl 24) else to
            filling = true
            top.removeAllViews()
            if (preview != null) top.addView(preview(now), FrameLayout.LayoutParams(WRAP, WRAP))
            else top.addView(View(ctx).apply { background = skBox(ctx, skColor(SkRole.DIVIDER), 1f, 4f, now) }, FrameLayout.LayoutParams(FILL, ctx.skDp(56f)))
            if (opaque) for (i in SWATCHES.indices) row.getChildAt(i).background = swatch(ctx, SWATCHES[i], SWATCHES[i] == now)
            for ((shift, name) in names) {
                val value = now ushr shift and 0xFF
                labels.getValue(shift).text = "${ctx.getString(name)}:  $value"
                bars.getValue(shift).apply { if (progress != value) progress = value; contentDescription = ctx.getString(name) }
            }
            if (!written) { code.setText(hex(now)); code.setSelection(code.length()) }
            filling = false
        }

        for (each in SWATCHES) row.addView(View(ctx).apply { contentDescription = hex(each); setOnClickListener { set(each) } }, LinearLayout.LayoutParams(ctx.skDp(34f), ctx.skDp(34f)).apply { marginEnd = ctx.skDp(6f) })
        for ((shift, bar) in bars) bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) { if (fromUser && !filling) set(now and (0xFF shl shift).inv() or (progress shl shift)) }
            override fun onStartTrackingTouch(seekBar: SeekBar) {}
            override fun onStopTrackingTouch(seekBar: SeekBar) {}
        })
        code.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (filling) return
                val digits = s.toString().trim().removePrefix("#")
                if (digits.length == 6 || digits.length == 8) digits.toLongOrNull(16)?.let { set(if (digits.length == 6) it.toInt() or (0xFF shl 24) else it.toInt(), true) }
            }
        })
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ctx.skDp(20f), ctx.skDp(8f), ctx.skDp(20f), 0)
            // The field is not to open the keyboard by itself.
            isFocusableInTouchMode = true
            addView(top, LinearLayout.LayoutParams(FILL, WRAP))
            if (opaque) addView(HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(row) }, LinearLayout.LayoutParams(FILL, WRAP).apply { topMargin = ctx.skDp(10f) })
            for ((shift, bar) in bars) { addView(labels.getValue(shift)); addView(bar, LinearLayout.LayoutParams(FILL, WRAP)) }
            addView(code, LinearLayout.LayoutParams(FILL, WRAP))
        }
        set(now)
        DialogTheme.builder(ctx).setTitle(title)
            .setView(ScrollView(ctx).apply { addView(box) })
            .setPositiveButton(android.R.string.ok) { _, _ -> onPick(now) }
            .setNegativeButton(android.R.string.cancel, null)
            .apply { if (onDefault != null) setNeutralButton(R.string.sk_set_default_value) { _, _ -> onDefault() } }
            .showThemed()
    }
}
