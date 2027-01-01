/*
 * 白い熊 fork (sk): the list of the apps on the phone, to take one's icon for a share pill. Those that can be
 * started from the home screen are listed: the manifest's queries make them visible, and no right to see
 * every package is needed.
 */
package cx.ring.sk

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.ResolveInfo
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.text.Editable
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cx.ring.R
import cx.ring.utils.DialogTheme
import cx.ring.utils.showThemed
import java.text.Collator
import java.util.concurrent.Executors

internal class SkAppPicker private constructor(private val activity: Activity, private val onPick: (Drawable) -> Unit) {
    private class App(val info: ResolveInfo, val name: String) { val id: String get() = info.activityInfo.packageName; var icon: Drawable? = null }

    companion object {
        /** [onPick] gets the icon of the app that was tapped. */
        fun show(activity: Activity, onPick: (Drawable) -> Unit) { SkAppPicker(activity, onPick) }
    }

    private fun dp(v: Float) = activity.skDp(v)
    private val worker = Executors.newSingleThreadExecutor()
    private var all: List<App> = emptyList()
    private var shown: List<App> = emptyList()
    private var sisters = false
    private val field = EditText(activity)
    private val count = skText(activity, "", 13f, skColor(SkRole.TEXT_SECONDARY), lines = 1)
    private val empty = skTool(activity, 40f, 20f) { field.setText("") }
    private val family = TextView(activity)
    private val rows = Rows()
    private val dialog: AlertDialog

    init {
        field.apply {
            background = null
            setPadding(0, 0, 0, 0)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setTextColor(skColor(SkRole.FIELD_TEXT))
            setHintTextColor(skColor(SkRole.TEXT_HINT))
            setHint(R.string.sk_app_search)
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) = narrow()
            })
        }
        empty.setImageDrawable(skIcon(activity, R.drawable.sk_ic_f_close, skColor(SkRole.FILE_TOOL)))
        empty.contentDescription = activity.getString(R.string.sk_fd_search_empty)
        val search = LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(40f)
            background = skPillFrame(resources.displayMetrics.density, skColor(SkRole.PILL_FRAME), 0, false)
            setPadding(dp(12f), 0, dp(4f), 0)
            addView(skIconView(activity, R.drawable.sk_ic_search, skColor(SkRole.FILE_TOOL)), LinearLayout.LayoutParams(dp(20f), dp(20f)))
            addView(field, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(8f) })
            addView(count, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = dp(8f); marginEnd = dp(8f) })
            addView(empty, LinearLayout.LayoutParams(dp(40f), dp(40f)))
        }
        // 族: the sister apps only.
        family.apply {
            text = "族"
            gravity = Gravity.CENTER
            includeFontPadding = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            contentDescription = activity.getString(R.string.sk_app_family)
            setOnClickListener { sisters = !sisters; narrow() }
        }
        val list = RecyclerView(activity).apply { layoutManager = LinearLayoutManager(activity); adapter = rows }
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16f), dp(8f), dp(16f), 0)
            // The field is not to open the keyboard by itself.
            isFocusableInTouchMode = true
            addView(search, LinearLayout.LayoutParams(FILL, WRAP))
            addView(family, LinearLayout.LayoutParams(dp(46f), dp(46f)).apply { topMargin = dp(2f) })
            // As tall while a search leaves two apps as with all of them; it gives way to the keyboard.
            addView(list, LinearLayout.LayoutParams(FILL, activity.resources.displayMetrics.heightPixels * 55 / 100, 1f))
        }
        narrow()
        dialog = DialogTheme.builder(activity).setTitle(R.string.sk_app_title)
            .setIcon(skIcon(activity, R.drawable.sk_ic_q_android, skColor(SkRole.DIALOG_TITLE)))
            .setView(content).setNegativeButton(android.R.string.cancel, null).showThemed()
        dialog.setOnDismissListener { worker.shutdownNow() }
        worker.execute {
            val pm = activity.packageManager
            val collator = Collator.getInstance()
            val found = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                .map { App(it, it.loadLabel(pm).toString()) }.distinctBy { it.id to it.name }
                .sortedWith { a, b -> collator.compare(a.name, b.name).let { if (it != 0) it else a.id.compareTo(b.id) } }
            activity.runOnUiThread { all = found; narrow() }
        }
    }

    @SuppressLint("NotifyDataSetChanged")
    private fun narrow() {
        val text = field.text.toString().trim()
        shown = all.filter { (!sisters || it.id.startsWith("shiroikuma.")) && (text.isEmpty() || it.name.contains(text, true) || it.id.contains(text, true)) }
        rows.notifyDataSetChanged()
        val found = shown.size.toString()
        count.text = if (all.isEmpty()) "" else SpannableStringBuilder("$found / ${all.size}").apply { setSpan(StyleSpan(Typeface.BOLD), 0, found.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
        empty.visibility = if (field.text.isEmpty()) View.GONE else View.VISIBLE
        val ink = skColor(SkRole.FILTER_BASE)
        family.setTextColor(ink)
        family.typeface = if (sisters) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        family.isSelected = sisters
        family.background = skRoundFilter(activity, ink, sisters)
    }

    private inner class Holder(row: LinearLayout) : RecyclerView.ViewHolder(row) {
        val icon = row.getChildAt(0) as ImageView
        val name = (row.getChildAt(1) as LinearLayout).getChildAt(0) as TextView
        val id = (row.getChildAt(1) as LinearLayout).getChildAt(1) as TextView
        var app: App? = null
    }

    private inner class Rows : RecyclerView.Adapter<Holder>() {
        override fun getItemCount() = shown.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4f), dp(7f), dp(4f), dp(7f))
            background = skRipple(activity, 10f)
            layoutParams = RecyclerView.LayoutParams(FILL, WRAP)
            addView(ImageView(activity), LinearLayout.LayoutParams(dp(36f), dp(36f)).apply { marginEnd = dp(12f) })
            addView(LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                addView(skText(activity, "", 16f, skColor(SkRole.DIALOG_TEXT), lines = 1))
                addView(skText(activity, "", 12f, skColor(SkRole.TEXT_SECONDARY), lines = 1))
            }, LinearLayout.LayoutParams(0, WRAP, 1f))
        })

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val app = shown[position]
            holder.app = app
            holder.name.text = app.name
            holder.id.text = app.id
            holder.icon.setImageDrawable(app.icon)
            holder.itemView.setOnClickListener {
                dialog.dismiss()
                onPick(app.info.loadIcon(activity.packageManager))
            }
            // Some hundred icons are not read before they are seen, and never on the drawing thread.
            if (app.icon == null && !worker.isShutdown) worker.execute {
                val icon = app.icon ?: runCatching { app.info.loadIcon(activity.packageManager) }.getOrNull() ?: return@execute
                activity.runOnUiThread { app.icon = icon; if (holder.app === app) holder.icon.setImageDrawable(icon) }
            }
        }
    }
}
