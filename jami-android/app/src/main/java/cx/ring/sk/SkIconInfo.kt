/*
 * 白い熊 fork (sk), SK-ICONINFO: a long press on a toolbar icon opens a black-yellow info dialog
 * (白い熊, 2026-12-15: “The long tap on icons should show an info dialog in black-yellow.”).
 *
 * Upstream's action icons answer a long press with the platform tooltip, a grey bubble that
 * belongs to no theme. Every toolbar action icon (ActionMenuItemView) and every toolbar's ← button
 * gets a long-click listener instead; a handled long click suppresses the tooltip, and the
 * platform still gives the haptic tick.
 *
 * Only these two kinds of view are touched, because neither carries a long-click listener of its
 * own: AppCompat's ActionMenuItemView sets none (checked in 1.8.0), and Toolbar's navigation button
 * none either. The ⋮ overflow button is left alone — the conversation hooks its long press to the
 * UI settings page, and a later pass here would overwrite that.
 *
 * Attached to every non-TV activity by SkTheme.onActivityPostCreated; the scan runs on each global
 * layout and does not descend into lists, so it stays cheap. Setting the same listener twice is a
 * no-op.
 */
package cx.ring.sk

import android.app.Activity
import android.graphics.drawable.Drawable
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.ImageButton
import androidx.appcompat.view.menu.ActionMenuItemView
import androidx.appcompat.widget.Toolbar
import androidx.recyclerview.widget.RecyclerView
import cx.ring.R
import cx.ring.utils.DialogTheme
import cx.ring.utils.showThemed

object SkIconInfo {
    fun attach(activity: Activity) {
        val decor = activity.window?.decorView ?: return
        decor.viewTreeObserver.addOnGlobalLayoutListener { scan(decor) }
    }

    private val longPress = View.OnLongClickListener { v -> show(v); true }

    private fun scan(v: View) {
        when (v) {
            is ActionMenuItemView -> v.setOnLongClickListener(longPress)
            is RecyclerView, is AbsListView -> return
            is Toolbar -> {
                for (i in 0 until v.childCount) {
                    val c = v.getChildAt(i)
                    if (c is ImageButton && c.contentDescription != null
                        && c.contentDescription == v.navigationContentDescription)
                        c.setOnLongClickListener(longPress)
                    else scan(c)
                }
                return
            }
        }
        if (v is ViewGroup) for (i in 0 until v.childCount) scan(v.getChildAt(i))
    }

    private fun show(v: View) {
        val ctx = v.context ?: return
        val item = (v as? ActionMenuItemView)?.itemData
        val title: CharSequence = item?.title?.takeIf { it.isNotBlank() }
            ?: v.contentDescription?.takeIf { it.isNotBlank() }
            ?: return
        val more: CharSequence? = (item?.tooltipText ?: item?.contentDescription)
            ?.takeIf { it.isNotBlank() && it.toString() != title.toString() }
        val icon: Drawable? = (item?.icon ?: (v as? ImageButton)?.drawable)
            ?.constantState?.newDrawable(ctx.resources)?.mutate()
            ?.apply { setTint(skColor(SkRole.ACCENT)) }
        DialogTheme.builder(ctx)
            .setTitle(title)
            .apply { if (icon != null) setIcon(icon) }
            .apply { if (more != null) setMessage(more) }
            .setPositiveButton(R.string.sk_set_close, null)
            .showThemed()
    }
}
