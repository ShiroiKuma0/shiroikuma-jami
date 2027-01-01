/*
 * 白い熊 fork (sk): the share dialog in place of the system's sheet (the black-yellow skill, "Share dialog
 * — our own, in every app that shares"): every app that takes what is shared, as an outlined pill with
 * its own icon, in two columns where the screen is wide. A pill is held and moved to its place, and the
 * order is kept for every later share; held and let go, it shows its menu, and "Edit…" there leads to SkShareEditor. A port of 白い熊 記事's
 * sk/SkShare.java.
 */
package cx.ring.sk

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.net.Uri
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import cx.ring.R
import cx.ring.utils.DialogTheme
import cx.ring.utils.Flash
import cx.ring.utils.showThemed
import java.text.Collator
import kotlin.concurrent.thread

class SkShare private constructor(private val activity: Activity, private val send: Intent, private val targets: MutableList<SkSharePill>) {
    private val edits = SkShareLinks.edits(activity)

    companion object {
        private const val FRAME = 2f   // dp, the frame that DialogTheme draws behind the contents

        /** Shares [send], an ACTION_SEND or ACTION_SEND_MULTIPLE that is not wrapped into a chooser. */
        fun show(context: Context, send: Intent) {
            val activity = SkFiles.activityOf(context)
            if (activity == null) {
                context.startActivity(Intent.createChooser(send, context.getString(R.string.share_via)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            }
            // Names and icons of some thirty apps are read from their packages: not on the drawing thread.
            thread(name = "sk-share") {
                val targets = targets(activity, send)
                activity.runOnUiThread { if (!activity.isFinishing && !activity.isDestroyed) SkShare(activity, send, targets).open() }
            }
        }

        private fun targets(c: Context, send: Intent): MutableList<SkSharePill> {
            val pm = c.packageManager
            val hidden = SkShareLinks.hidden(c)
            val collator = Collator.getInstance()
            val apps = pm.queryIntentActivities(send, PackageManager.MATCH_DEFAULT_ONLY)
                .filter { it.activityInfo.exported && it.activityInfo.packageName != c.packageName }
                .map { ComponentName(it.activityInfo.packageName, it.activityInfo.name) to it }
                .filter { it.first.flattenToString() !in hidden }
                .map { (component, info) -> SkSharePill(info.loadLabel(pm).toString(), info.loadIcon(pm), component = component) }
                // by the name of its own, so that renaming moves nothing
                .sortedWith { a, b -> collator.compare(a.name, b.name) }
            // Where the app is gone the pill stays, so that it can be removed.
            val links = SkShareLinks.all(c).map { SkSharePill(it.name, runCatching { pm.getApplicationIcon(it.app) }.getOrNull(), link = it) }
            // An app without a place, a new one, keeps to the alphabet behind those that have one.
            val places = SkShareLinks.order(c).withIndex().associate { it.value to it.index }
            return (links + apps).sortedBy { places[it.key] ?: Int.MAX_VALUE }.toMutableList()
        }
    }

    private val columns = if (activity.resources.configuration.screenWidthDp >= 600) 2 else 1
    private val pills = Pills()
    private val list = RecyclerView(activity)
    private lateinit var dialog: AlertDialog
    private fun dp(v: Float) = activity.skDp(v)

    // ---- the order

    /** The panel shows only the apps for the kind of thing being shared. Those not on it stay behind the one they used to follow. */
    private fun keepOrder() {
        val shown = targets.map { it.key }
        val merged = ArrayList<String>()
        val behind = HashMap<String, ArrayList<String>>()
        var last: String? = null
        for (key in SkShareLinks.order(activity)) {
            val l = last
            if (key in shown) last = key else if (l == null) merged += key else behind.getOrPut(l) { ArrayList() } += key
        }
        for (key in shown) { merged += key; behind[key]?.let { merged += it } }
        SkShareLinks.storeOrder(activity, merged)
    }

    private fun move(from: Int, to: Int) { targets.add(to, targets.removeAt(from)); pills.notifyItemMoved(from, to) }
    private fun moveAndKeep(from: Int, to: Int) { move(from, to); list.scrollToPosition(to); keepOrder() }

    // ---- the panel

    private fun open() {
        list.layoutManager = GridLayoutManager(activity, columns)
        list.adapter = pills
        // Below the last line there is room for the button that floats over the list.
        list.setPadding(dp(13f) - dp(FRAME), dp(4f), dp(13f) - dp(FRAME), dp(46f))
        list.clipToPadding = false
        ItemTouchHelper(Drag()).attachToRecyclerView(list)

        val cancel = TextView(activity).apply {
            setText(android.R.string.cancel)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            applySkPill(fill = Color.TRANSPARENT)
            background = LayerDrawable(arrayOf(GradientDrawable().apply { setColor(skColor(SkRole.DIALOG_GROUND)); cornerRadius = dp(100f).toFloat() }, background))
            setOnClickListener { dialog.dismiss() }
        }
        val fade = Fade(activity)
        val grip = SkScrollGrip(activity, list, cancel) {
            val last = (list.layoutManager as GridLayoutManager).findLastVisibleItemPosition()
            // "Add…" is not counted.
            if (last < 0 || !list.canScrollVertically(1) && !list.canScrollVertically(-1)) "" else "${minOf(last + 1, targets.size)}/${targets.size}"
        }
        val pane = Pane(activity).apply {
            setPadding(dp(FRAME), 0, dp(FRAME), dp(FRAME))
            addView(list, FrameLayout.LayoutParams(FILL, WRAP))
            addView(fade, FrameLayout.LayoutParams(FILL, FILL))
            addView(grip, FrameLayout.LayoutParams(FILL, FILL).apply { rightMargin = dp(3f); bottomMargin = dp(4f) })
            addView(cancel, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.RIGHT).apply { rightMargin = dp(16f) - dp(FRAME); bottomMargin = dp(8f) - dp(FRAME) })
        }
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() { override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) = fade.invalidate() })
        list.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fade.invalidate() }
        dialog = DialogTheme.builder(activity).setTitle(R.string.share_via)
            .setIcon(SkGlyphDrawable(SkGlyph.EXPORT, skColor(SkRole.DIALOG_TITLE), dp(24f)))
            .setView(pane).showThemed()
        fit()
    }

    /** As tall as the list; what lies over it takes its size from it. */
    private inner class Pane(c: Context) : FrameLayout(c) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            var tall = MeasureSpec.getSize(heightMeasureSpec)
            if (MeasureSpec.getMode(heightMeasureSpec) != MeasureSpec.EXACTLY) {
                measureChildWithMargins(list, widthMeasureSpec, 0, heightMeasureSpec, 0)
                tall = list.measuredHeight + paddingTop + paddingBottom
            }
            super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(tall, MeasureSpec.EXACTLY))
        }
    }

    /** The list comes out of the ground and goes back into it, wherever more of it follows. */
    private inner class Fade(c: Context) : View(c) {
        private val paint = Paint()
        override fun onDraw(canvas: Canvas) {
            val above = if (list.canScrollVertically(-1)) list.computeVerticalScrollOffset() else 0
            val below = if (list.canScrollVertically(1)) list.computeVerticalScrollRange() - list.computeVerticalScrollExtent() - list.computeVerticalScrollOffset() else 0
            val top = dp(48f).toFloat(); val bottom = dp(80f).toFloat(); val tall = height.toFloat()
            if (above > 0) band(canvas, 0f, top, minOf(1f, above / top), 0f)
            if (below > 0) band(canvas, tall - bottom, tall, 0f, minOf(1f, below / bottom))
        }
        private fun band(canvas: Canvas, from: Float, to: Float, first: Float, last: Float) {
            val ground = skColor(SkRole.DIALOG_GROUND) and 0x00FFFFFF
            paint.shader = LinearGradient(0f, from, 0f, to, ground or (Math.round(first * 255) shl 24), ground or (Math.round(last * 255) shl 24), Shader.TileMode.CLAMP)
            canvas.drawRect(0f, from, width.toFloat(), to, paint)
        }
    }

    /**
     * The window is centred on the whole screen, the status bar included: one that is as tall as the screen lets it be has
     * its top frame beneath that bar. So it stays clear of the higher bar at both ends, and the list scrolls inside.
     */
    private fun fit() {
        val window = dialog.window ?: return
        val screen = activity.window.decorView
        if (screen.height == 0) return
        val bars = ViewCompat.getRootWindowInsets(screen)?.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
        val bar = maxOf(bars?.top ?: 0, bars?.bottom ?: 0)
        val width = minOf(screen.width - dp(32f), dp(if (columns == 2) 620f else 420f))
        val panel = window.decorView
        panel.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(screen.height - 2 * (bar + dp(8f)), View.MeasureSpec.AT_MOST))
        window.setLayout(width, panel.measuredHeight)
    }

    private fun start(intent: Intent) = try {
        activity.startActivity(intent)
    } catch (e: ActivityNotFoundException) {
        Flash.show(activity, R.string.sk_share_gone)
    } catch (e: SecurityException) {
        Flash.show(activity, R.string.sk_share_gone)
    }

    private fun send(t: SkSharePill) {
        dialog.dismiss()
        t.link?.let { sendTo(it); return }
        // A task of its own for the other app, as the system's sheet gives it.
        val intent = Intent(send).setComponent(t.component).addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
        if (intent.hasExtra(Intent.EXTRA_STREAM)) intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        start(intent)
    }

    // ---- direct targets

    private fun sendTo(link: SkShareLinks.Link) {
        @Suppress("DEPRECATION")
        val files = when (val stream = send.extras?.get(Intent.EXTRA_STREAM)) { is Uri -> listOf(stream); is List<*> -> stream.filterIsInstance<Uri>(); else -> emptyList() }
        if (files.isNotEmpty()) { deliver(link, files, send.type ?: "*/*"); return }
        val text = send.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty()
        SkShareLinks.saying(activity, link, text, send.getCharSequenceExtra(Intent.EXTRA_SUBJECT)?.toString())?.let { start(it.inside(link)); return }
        val out = runCatching { SkShareLinks.textFile(activity, send.getCharSequenceExtra(Intent.EXTRA_SUBJECT)?.toString(), text) }.getOrNull()
        if (out == null) Flash.show(activity, R.string.generic_error) else deliver(link, listOf(out), if (out.path?.endsWith(".html") == true) "text/html" else "text/plain")
    }

    private fun deliver(link: SkShareLinks.Link, files: List<Uri>, type: String) {
        val intent = SkShareLinks.sending(activity, link, files, type)
        if (intent == null) { Flash.show(activity, R.string.sk_share_gone); return }
        // The transfer may outlive the window it began in, and with it the right to read.
        if (link.app != activity.packageName) for (file in files) runCatching { activity.grantUriPermission(link.app, file, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        start(intent.inside(link))
    }

    /** A chat of this app is told that this app itself shares: only then does it take a file of the app's own. */
    private fun Intent.inside(link: SkShareLinks.Link): Intent = apply { if (link.app == activity.packageName) putExtra(SkSendActivity.EXTRA_INSIDE, SkSendActivity.INSIDE) }

    private fun again() { dialog.dismiss(); show(activity, send) }

    /** The menu of "Add…": the apps that offer places of their own, and the hidden apps. */
    private fun add() {
        val share = skColor(SkRole.MENU_ICON_SHARE)
        val rows = ArrayList<Line>()
        rows += Line(activity.getString(R.string.sk_target_here), R.drawable.sk_ic_add_circle, share, true) { pick(activity.packageName) }
        for ((app, name) in SkShareLinks.offering(activity)) rows += Line(activity.getString(R.string.sk_share_direct_in, name), R.drawable.sk_ic_add_circle, share, true) { pick(app) }
        val hidden = SkShareLinks.hidden(activity).size
        if (hidden > 0) rows += Line(activity.getString(R.string.sk_share_hidden_apps, hidden), R.drawable.sk_ic_eye, skColor(SkRole.MENU_ICON_VIEW), true) { showHidden() }
        menu(activity.getString(R.string.sk_share_add_title), rows)
    }

    private fun pick(app: String) = SkShareLinks.pick(activity, app, null) { link, protected ->
        // The name of a protected contact would stand in every share: the editor asks first, and Cancel keeps nothing.
        if (protected) {
            val icon = runCatching { activity.packageManager.getApplicationIcon(link.app) }.getOrNull()
            SkShareEditor(activity, SkSharePill(link.name, icon, link = link), true, true, ::again)
        } else if (SkShareLinks.save(activity, null, link, null)) again()
        else Flash.show(activity, R.string.sk_share_exists)
    }

    private fun showHidden() {
        val pm = activity.packageManager
        menu(activity.getString(R.string.sk_share_show_again), SkShareLinks.hidden(activity).map { key ->
            // No longer installed: its address stands for the name.
            val label = runCatching { pm.getActivityInfo(ComponentName.unflattenFromString(key)!!, 0).loadLabel(pm).toString() }.getOrDefault(key)
            Line(label, R.drawable.sk_ic_eye, skColor(SkRole.MENU_ICON_VIEW)) { SkShareLinks.hide(activity, key, false); again() }
        })
    }

    private fun menu(t: SkSharePill) {
        val at = targets.indexOf(t); val end = targets.size - 1
        val view = skColor(SkRole.MENU_ICON_VIEW)
        val rows = ArrayList<Line>()
        rows += Line(activity.getString(R.string.sk_share_edit), R.drawable.sk_ic_edit, skColor(SkRole.MENU_ICON_MESSAGE), true) { SkShareEditor(activity, t, false, false, ::again) }
        if (at > 0) rows += Line(activity.getString(R.string.sk_share_first), R.drawable.sk_ic_arrow_up, view) { moveAndKeep(at, 0) }
        if (at < end) rows += Line(activity.getString(R.string.sk_share_last), R.drawable.sk_ic_arrow_down, view) { moveAndKeep(at, end) }
        if (SkShareLinks.order(activity).isNotEmpty()) rows += Line(activity.getString(R.string.sk_share_reset), R.drawable.sk_ic_refresh, skColor(SkRole.MENU_ICON_CALL)) { SkShareLinks.storeOrder(activity, emptyList()); again() }
        if (t.link != null) {
            rows += Line(activity.getString(R.string.sk_share_remove), R.drawable.sk_ic_delete, skColor(SkRole.MENU_ICON_DELETE)) { SkShareLinks.remove(activity, t.link); again() }
        } else rows += Line(activity.getString(R.string.sk_share_hide), R.drawable.sk_ic_eye_off, skColor(SkRole.MENU_ICON_BLOCK)) { SkShareLinks.hide(activity, t.key, true); again() }
        menu(t.shownName(edits[t.key]), rows)
    }

    /** A row of a menu; [opens]: it leads on to something. */
    private class Line(val label: String, val icon: Int, val color: Int, val opens: Boolean = false, val run: () -> Unit)

    private fun menu(title: String, lines: List<Line>) {
        var shown: AlertDialog? = null
        val rows = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16f), dp(8f), dp(16f), dp(16f)) }
        lines.forEachIndexed { i, l ->
            rows.addView(pill(skIcon(activity, l.icon, l.color), 22f, l.label, l.opens).apply { setOnClickListener { shown?.dismiss(); l.run() } },
                LinearLayout.LayoutParams(FILL, WRAP).apply { if (i > 0) topMargin = dp(8f) })
        }
        shown = DialogTheme.builder(activity).setTitle(title).setView(ScrollView(activity).apply { addView(rows) }).showThemed()
    }

    // ---- the pills

    private fun frame(held: Boolean, color: Int = skColor(SkRole.MENU_ROW_FRAME)) = skPillBackground(activity.resources.displayMetrics.density, color, Color.TRANSPARENT, held)

    private fun pill(icon: Drawable?, size: Float, label: String, opens: Boolean): LinearLayout = LinearLayout(activity).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(12f), dp(7f), dp(14f), dp(7f))
        minimumHeight = dp(42f)
        background = frame(false)
        addView(ImageView(activity).apply { setImageDrawable(icon) }, LinearLayout.LayoutParams(dp(size), dp(size)).apply { marginEnd = dp(10f) })
        addView(skText(activity, label, 16f, skColor(SkRole.MENU_LABEL), lines = 1), LinearLayout.LayoutParams(0, WRAP, 1f))
        if (opens) addView(skIconView(activity, R.drawable.sk_ic_chevron, skColor(SkRole.MENU_LABEL)), LinearLayout.LayoutParams(dp(18f), dp(18f)))
    }

    private class Holder(row: View) : RecyclerView.ViewHolder(row)

    private inner class Pills : RecyclerView.Adapter<Holder>() {
        override fun getItemCount() = targets.size + 1   // the last one is "Add…"
        override fun getItemViewType(position: Int) = if (position < targets.size) 0 else 1

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val row = if (viewType == 1) pill(skIcon(activity, R.drawable.sk_ic_add_circle, skColor(SkRole.MENU_ICON_SHARE)), 28f, activity.getString(R.string.sk_share_add), true).apply { setOnClickListener { add() } }
                else pill(null, 28f, "", false)
            row.layoutParams = RecyclerView.LayoutParams(FILL, WRAP).apply { dp(3f).let { setMargins(it, it, it, it) } }
            return Holder(row)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val t = targets.getOrNull(position) ?: return
            val row = holder.itemView as LinearLayout
            val edit = edits[t.key]
            (row.getChildAt(0) as ImageView).setImageDrawable(t.icon(activity, edit))
            (row.getChildAt(1) as TextView).apply { text = t.shownName(edit); setTextColor(t.textColor(edit)) }
            row.background = frame(false, t.frameColor(edit))
            row.setOnClickListener { send(t) }
        }
    }

    private inner class Drag : ItemTouchHelper.Callback() {
        private var moved = false
        private var held: SkSharePill? = null

        override fun getMovementFlags(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder): Int =
            if (viewHolder.itemViewType == 1) 0 else makeMovementFlags(ItemTouchHelper.UP or ItemTouchHelper.DOWN or if (columns > 1) ItemTouchHelper.START or ItemTouchHelper.END else 0, 0)

        override fun onMove(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder): Boolean {
            val from = viewHolder.bindingAdapterPosition; val to = target.bindingAdapterPosition
            if (from < 0 || to < 0 || to >= targets.size) return false
            move(from, to)
            moved = true
            return true
        }

        override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {}

        override fun onSelectedChanged(viewHolder: RecyclerView.ViewHolder?, actionState: Int) {
            super.onSelectedChanged(viewHolder, actionState)
            if (actionState != ItemTouchHelper.ACTION_STATE_DRAG || viewHolder == null) return
            moved = false
            held = targets.getOrNull(viewHolder.bindingAdapterPosition)
            held?.let { viewHolder.itemView.background = frame(true, it.frameColor(edits[it.key])) }
        }

        override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
            super.clearView(recyclerView, viewHolder)
            val was = held ?: return
            viewHolder.itemView.background = frame(false, was.frameColor(edits[was.key]))
            held = null
            if (!dialog.isShowing) return
            if (moved) keepOrder() else menu(was)
        }
    }
}
