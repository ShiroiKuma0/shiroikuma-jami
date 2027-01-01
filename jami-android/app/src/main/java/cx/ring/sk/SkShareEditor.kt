/*
 * 白い熊 fork (sk): the editor of a pill of the share dialog — "Edit…" in the menu of a long press (the
 * black-yellow skill, "The editor of a share pill"): everything open, nothing behind a further tap. A
 * port of 白い熊 書類管理's skui/SkShareEditor.kt.
 *
 * It opens by itself, on a target that is not saved yet, when the app that was asked for a destination
 * says that it is a protected one: Cancel then keeps nothing of it. Nothing is written before Save.
 * "Reset" puts the form back to how the pill is by itself.
 */
package cx.ring.sk

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.SwitchCompat
import androidx.core.graphics.createBitmap
import androidx.core.view.isVisible
import com.bumptech.glide.Glide
import cx.ring.R
import cx.ring.utils.DialogTheme
import cx.ring.utils.Flash
import cx.ring.utils.showThemed
import kotlin.concurrent.thread

/** [isNew]: a direct target that is not in the dialog yet. */
internal class SkShareEditor(private val activity: Activity, private var pill: SkSharePill, private val isNew: Boolean, isProtected: Boolean, private val onSaved: () -> Unit) {
    private fun dp(v: Float) = activity.skDp(v)
    private val density = activity.resources.displayMetrics.density
    private val oldKey = pill.key

    private var icon: String?
    /** The icon of another app, or a picture, where [icon] says so. */
    private var png: String?
    private var color: Int?

    private val note = LinearLayout(activity)
    private val preview = FrameLayout(activity)
    private val sendTo = FrameLayout(activity)
    private val name = EditText(activity)
    private val icons = SkFlow(activity, dp(6f))
    private val taken = SkFlow(activity, dp(8f))
    private val colors = LinearLayout(activity)
    private val frameSwitch = SwitchCompat(activity)
    private val textSwitch = SwitchCompat(activity)
    private val frameRow = switchRow(frameSwitch, R.string.sk_share_color_frame)
    private val textRow = switchRow(textSwitch, R.string.sk_share_color_text)
    private val resetPill = TextView(activity)
    private val dialog: AlertDialog

    init {
        val edit = if (isNew) null else SkShareLinks.edits(activity)[pill.key]
        icon = edit?.icon
        png = edit?.png
        color = edit?.color
        frameSwitch.isChecked = edit?.colorsFrame ?: false
        textSwitch.isChecked = edit?.colorsText ?: false
        for (s in listOf(frameSwitch, textSwitch)) s.setOnCheckedChangeListener { _, _ -> refresh() }

        val caution = skColor(SkRole.MENU_ICON_SHARE)
        note.apply {
            setPadding(dp(12f), dp(8f), dp(12f), dp(8f))
            background = skBox(activity, caution, 1.25f, 14f)
            addView(skIconView(activity, R.drawable.sk_ic_q_lock, caution), LinearLayout.LayoutParams(dp(18f), dp(18f)).apply { marginEnd = dp(8f) })
            addView(skText(activity, activity.getString(R.string.sk_target_protected), 14f, caution, line = 19f), LinearLayout.LayoutParams(0, WRAP, 1f))
            isVisible = isProtected
        }
        name.apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            isSingleLine = true
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            setTextColor(skColor(SkRole.FIELD_TEXT))
            setHintTextColor(skColor(SkRole.TEXT_HINT))
            fun frame(focused: Boolean) { background = skBox(activity, skColor(SkRole.FIELD_FRAME), if (focused) 2f else 1.25f, 14f); setPadding(dp(12f), dp(9f), dp(12f), dp(9f)) }
            frame(false)
            setOnFocusChangeListener { _, focused -> frame(focused) }
            setText(pill.shownName(edit))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) = refresh()
            })
        }
        colors.gravity = Gravity.CENTER_VERTICAL
        val form = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20f), dp(4f), dp(20f), dp(8f))
            // The first field is not to open the keyboard by itself.
            isFocusableInTouchMode = true
            fun full(v: View) = addView(v, LinearLayout.LayoutParams(FILL, WRAP))
            full(note)
            full(preview)
            if (pill.link != null) { full(caption(R.string.sk_share_send_to)); full(sendTo) }
            full(caption(R.string.sk_share_name)); full(name)
            full(caption(R.string.sk_share_icon)); full(icons)
            addView(taken, LinearLayout.LayoutParams(FILL, WRAP).apply { topMargin = dp(8f) })
            full(caption(R.string.sk_share_color))
            full(HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false; addView(colors) })
            full(frameRow); full(textRow)
        }
        // What does not fit scrolls, the foot stays.
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(ScrollView(activity).apply { addView(form) }, LinearLayout.LayoutParams(FILL, 0, 1f))
            addView(foot(), LinearLayout.LayoutParams(FILL, WRAP))
        }
        rebuildSendTo()
        rebuildIcons()
        rebuildColors()
        refresh()
        dialog = DialogTheme.builder(activity).setTitle(R.string.sk_share_editor_title)
            .setIcon(skIcon(activity, R.drawable.sk_ic_edit, skColor(SkRole.DIALOG_TITLE)))
            .setView(content).showThemed()
    }

    // ---- parts

    private fun caption(text: Int) = skText(activity, activity.getString(text), 13f, skColor(SkRole.TEXT_SECONDARY)).apply { setPadding(0, dp(12f), 0, dp(4f)) }

    private fun switchRow(switch: SwitchCompat, text: Int) = LinearLayout(activity).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(4f), 0, dp(4f))
        SkSwitches.style(switch)
        switch.contentDescription = activity.getString(text)
        addView(switch)
        addView(skText(activity, activity.getString(text), 16f, skColor(SkRole.DIALOG_TEXT)), LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(12f) })
        setOnClickListener { if (switch.isEnabled) switch.toggle() }
    }

    private fun foot(): View {
        fun small(v: TextView, text: Int, main: Boolean, run: () -> Unit) = v.apply {
            setText(text)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            maxLines = 1
            gravity = Gravity.CENTER
            applySkPill(main)
            setOnClickListener { run() }
        }
        return Foot(activity, small(resetPill, R.string.sk_share_editor_reset, false, ::reset),
            small(TextView(activity), android.R.string.cancel, false) { dialog.dismiss() },
            small(TextView(activity), if (isNew) R.string.sk_target_add else R.string.sk_share_save, true, ::save)).apply { setPadding(dp(20f), dp(8f), dp(20f), dp(16f)) }
    }

    private fun rebuildSendTo() {
        val link = pill.link ?: return
        sendTo.removeAllViews()
        sendTo.addView(LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12f), dp(7f), dp(14f), dp(7f))
            background = skPillBackground(density, skColor(SkRole.PILL_FRAME), skColor(SkRole.PILL_GROUND))
            addView(ImageView(activity).apply { setImageDrawable(pill.appIcon() ?: SkSharePill.glyph(activity, "send", null)) }, LinearLayout.LayoutParams(dp(22f), dp(22f)).apply { marginEnd = dp(8f) })
            addView(skText(activity, link.name, 15f, skColor(SkRole.PILL_TEXT), lines = 1), LinearLayout.LayoutParams(0, WRAP, 1f))
            addView(skIconView(activity, R.drawable.sk_ic_chevron, skColor(SkRole.PILL_TEXT)), LinearLayout.LayoutParams(dp(18f), dp(18f)))
            setOnClickListener { choose(link) }
        })
    }

    private fun rebuildIcons() {
        icons.removeAllViews()
        for (key in listOf(null) + SkSharePill.GLYPHS.map { it.first }) icons.addView(ImageView(activity).apply {
            setImageDrawable(if (key == null) pill.ownIcon(activity) else SkSharePill.glyph(activity, key, color))
            scaleType = ImageView.ScaleType.FIT_CENTER
            dp(9f).let { setPadding(it, it, it, it) }
            isSelected = key == icon && png == null
            background = skBox(activity, skColor(if (isSelected) SkRole.ACCENT else SkRole.DIVIDER), if (isSelected) 3f else 1f, 10f)
            setOnClickListener { take(key, null) }
        }, ViewGroup.LayoutParams(dp(44f), dp(44f)))
        // Any app's icon and any picture; the one in use shows it.
        taken.removeAllViews()
        fun way(key: String, label: Int, glyph: Int, open: () -> Unit) {
            val on = png != null && icon == key
            val ink = skColor(SkRole.PILL_TEXT)
            val shown = SkShareLinks.decoded(activity, png.takeIf { on }) ?: skIcon(activity, glyph, ink)
            taken.addView(LinearLayout(activity).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12f), dp(7f), dp(14f), dp(7f))
                background = skPillBackground(density, skColor(if (on) SkRole.ACCENT else SkRole.PILL_FRAME), skColor(SkRole.PILL_GROUND), on)
                isSelected = on
                addView(ImageView(activity).apply { setImageDrawable(shown) }, LinearLayout.LayoutParams(dp(22f), dp(22f)).apply { marginEnd = dp(8f) })
                addView(skText(activity, activity.getString(label), 15f, ink, on, lines = 1))
                addView(skIconView(activity, R.drawable.sk_ic_chevron, ink), LinearLayout.LayoutParams(dp(18f), dp(18f)))
                setOnClickListener { open() }
            }, ViewGroup.LayoutParams(WRAP, WRAP))
        }
        way(SkShareLinks.ICON_APP, R.string.sk_share_app_icon, R.drawable.sk_ic_q_android) { SkAppPicker.show(activity) { app -> take(SkShareLinks.ICON_APP, SkShareLinks.encoded(drawn(app))) } }
        way(SkShareLinks.ICON_PICTURE, R.string.sk_share_picture, R.drawable.sk_ic_q_image, ::choosePicture)
    }

    private fun take(key: String?, picture: String?) { icon = key; png = picture; rebuildIcons(); rebuildColors(); refresh() }

    private fun drawn(icon: Drawable): Bitmap = createBitmap(ICON_PX, ICON_PX).also { icon.setBounds(0, 0, ICON_PX, ICON_PX); icon.draw(Canvas(it)) }

    private fun choosePicture() {
        val host = activity as? ComponentActivity ?: return
        var launcher: ActivityResultLauncher<PickVisualMediaRequest>? = null
        launcher = host.activityResultRegistry.register("sk_share_picture_" + System.nanoTime(), SkPickMedia(R.string.sk_share_picture_for)) { uri ->
            launcher?.unregister()
            if (uri == null) return@register
            thread(name = "sk-share-picture") {
                // Its middle square, turned as the picture says.
                val square = runCatching { Glide.with(activity.applicationContext).asBitmap().load(uri).override(ICON_PX, ICON_PX).centerCrop().submit().get().let { SkShareLinks.encoded(it) } }.getOrNull()
                activity.runOnUiThread { if (square == null) Flash.show(activity, R.string.sk_share_picture_unreadable) else take(SkShareLinks.ICON_PICTURE, square) }
            }
        }
        launcher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }

    private fun rebuildColors() {
        colors.removeAllViews()
        val own = color
        // First: the colours the icon has by itself.
        // The icon of an app and a picture have colours of their own, as the pill's own icon has.
        val fill = if (icon != null && png == null) SkColorPicker.disc(activity, SkSharePill.glyphColor) else GradientDrawable(GradientDrawable.Orientation.TL_BR,
            intArrayOf(skColor(SkRole.MENU_ICON_BLOCK), skColor(SkRole.MENU_ICON_SHARE), skColor(SkRole.MENU_ICON_CONTACT), skColor(SkRole.MENU_ICON_MESSAGE)))
            .apply { shape = GradientDrawable.OVAL; setStroke(maxOf(1, dp(1f)), skColor(SkRole.DIVIDER)) }
        colors.addView(LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4f), dp(4f), dp(12f), dp(4f))
            background = skPillBackground(density, skColor(if (own == null) SkRole.ACCENT else SkRole.PILL_FRAME), Color.TRANSPARENT, own == null)
            isSelected = own == null
            addView(View(activity).apply { background = fill }, LinearLayout.LayoutParams(dp(34f), dp(34f)).apply { marginEnd = dp(6f) })
            addView(skText(activity, activity.getString(R.string.sk_share_own_colors), 14f, skColor(SkRole.DIALOG_TEXT), own == null))
            setOnClickListener { pickColor(null) }
        }, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = dp(8f) })
        for (each in SkColorPicker.SWATCHES) colors.addView(View(activity).apply {
            background = SkColorPicker.swatch(activity, each, own == each)
            contentDescription = String.format("#%06X", each and 0xFFFFFF)
            isSelected = own == each
            setOnClickListener { pickColor(each) }
        }, LinearLayout.LayoutParams(dp(34f), dp(34f)).apply { marginEnd = dp(6f) })
        // Last: any other colour. It shows the one in use when that is none of the swatches.
        val other = own?.takeIf { it !in SkColorPicker.SWATCHES }
        colors.addView(skText(activity, "…", 16f, skColor(SkRole.DIALOG_TEXT)).apply {
            gravity = Gravity.CENTER
            background = SkColorPicker.swatch(activity, other ?: Color.TRANSPARENT, other != null)
            setOnClickListener { SkColorPicker.show(activity, activity.getString(R.string.sk_share_color), own ?: SkSharePill.glyphColor, preview = { look(edit(it)) }) { pickColor(it) } }
        }, LinearLayout.LayoutParams(dp(34f), dp(34f)))
    }

    private fun pickColor(value: Int?) { color = value; rebuildColors(); rebuildIcons(); refresh() }

    // ---- state

    /** What differs from the pill as it is by itself; null for nothing. */
    private fun edit(color: Int? = this.color): SkShareLinks.Edit? = SkShareLinks.Edit(name.text.toString().trim().takeIf { it.isNotEmpty() && it != pill.name }, icon, png, color,
        color != null && frameSwitch.isChecked, color != null && textSwitch.isChecked).takeIf { it.isChanged }

    private fun refresh() {
        val edit = edit()
        name.hint = pill.name
        resetPill.isVisible = edit != null
        for ((row, switch) in listOf(frameRow to frameSwitch, textRow to textSwitch)) {
            switch.isEnabled = color != null
            row.alpha = if (color != null) 1f else 0.38f
        }
        preview.removeAllViews()
        preview.addView(look(edit), FrameLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(8f) })
    }

    /** The pill as it will look with [edit]. */
    private fun look(edit: SkShareLinks.Edit?): View = LinearLayout(activity).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(12f), dp(7f), dp(14f), dp(7f))
        background = skPillBackground(density, pill.frameColor(edit), skColor(SkRole.PILL_GROUND), true)
        addView(ImageView(activity).apply { setImageDrawable(pill.icon(activity, edit)) }, LinearLayout.LayoutParams(dp(28f), dp(28f)).apply { marginEnd = dp(10f) })
        addView(skText(activity, pill.shownName(edit), 16f, pill.textColor(edit), true, lines = 1))
    }

    private fun reset() {
        icon = null
        png = null
        color = null
        frameSwitch.isChecked = false
        textSwitch.isChecked = false
        name.setText(pill.name)
        name.setSelection(name.length())
        rebuildIcons()
        rebuildColors()
        refresh()
    }

    private fun choose(link: SkShareLinks.Link) = SkShareLinks.pick(activity, link.app, link.destination) { chosen, protected ->
        if (chosen.key != oldKey && SkShareLinks.all(activity).any { it.key == chosen.key }) Flash.show(activity, R.string.sk_share_exists)
        else {
            // A name of one's own stays, the name of the old destination does not.
            val named = edit()?.name != null
            pill = SkSharePill(chosen.name, pill.app, link = chosen)
            if (!named) name.setText(chosen.name)
            note.isVisible = protected
            rebuildSendTo()
            rebuildIcons()
            refresh()
        }
    }

    private fun save() {
        val link = pill.link
        if (link == null) SkShareLinks.setEdit(activity, pill.key, edit())
        else if (!SkShareLinks.save(activity, if (isNew) null else oldKey, link, edit())) { Flash.show(activity, R.string.sk_share_exists); return }
        dialog.dismiss()
        onSaved()
    }

    /** Reset at the left, the others at the right; Reset on a line of its own when too narrow. */
    @SuppressLint("ViewConstructor")
    private class Foot(c: Context, private val reset: View, private val cancel: View, private val save: View) : ViewGroup(c) {
        private val gap = c.skDp(8f)
        private var stacked = false

        init { addView(reset); addView(cancel); addView(save) }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val width = MeasureSpec.getSize(widthMeasureSpec)
            val inner = width - paddingLeft - paddingRight
            for (v in listOf(reset, cancel, save)) v.measure(MeasureSpec.makeMeasureSpec(inner, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            stacked = reset.isVisible && reset.measuredWidth + gap + cancel.measuredWidth + gap + save.measuredWidth > inner
            setMeasuredDimension(width, paddingTop + (if (stacked) reset.measuredHeight + gap else 0) + maxOf(cancel.measuredHeight, save.measuredHeight) + paddingBottom)
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            fun place(v: View, x: Int, y: Int) {
                val left = if (layoutDirection == LAYOUT_DIRECTION_RTL) width - x - v.measuredWidth else x
                v.layout(left, y, left + v.measuredWidth, y + v.measuredHeight)
            }
            val y = paddingTop + if (stacked) reset.measuredHeight + gap else 0
            if (reset.isVisible) place(reset, paddingLeft, paddingTop)
            val x = width - paddingRight - save.measuredWidth
            place(save, x, y)
            place(cancel, x - gap - cancel.measuredWidth, y)
        }
    }

    private companion object { const val ICON_PX = 96 }
}
