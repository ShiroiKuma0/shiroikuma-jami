/*
 * 白い熊 fork (sk): the list of the file dialog in its five looks, and the thin line between its entries.
 * The measures are the black-yellow skill's ("The list, its tools and the places"): none is made larger.
 */
package cx.ring.sk

import android.content.Context
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Paint
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cx.ring.R
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The icon of a file, by what its name ends in. */
internal fun skFileIcon(name: String): Int = when (SkDisk.ending(name)) {
    "pdf" -> R.drawable.sk_ic_f_pdf
    "ttf", "otf", "ttc" -> R.drawable.sk_ic_f_font
    "txt", "md", "org", "json", "xml", "html", "htm", "csv", "tsv", "yaml", "yml", "ini", "conf", "srt" -> R.drawable.sk_ic_f_text_file
    else -> when (SkFoundKind.of(name, false)) {
        SkFoundKind.PICTURES -> R.drawable.sk_ic_f_image
        SkFoundKind.VIDEOS -> R.drawable.sk_ic_f_video
        SkFoundKind.AUDIO -> R.drawable.sk_ic_f_audio
        SkFoundKind.APPS -> R.drawable.sk_ic_q_android
        SkFoundKind.ARCHIVES -> R.drawable.sk_ic_archive
        else -> R.drawable.sk_ic_f_file
    }
}

/** An entry as the open form takes it: what a tap does (null: nothing), whether it is marked, whether it stands in full colour. */
internal class SkStand(val tap: (() -> Unit)?, val marked: Boolean, val bright: Boolean)

/** The heading over what was found in one directory; "" is the open one itself. */
internal class SkHeading(val dir: String, val count: Int)

/** A box as wide as it may be and [w] to [h] high. */
private class Shaped(c: Context) : FrameLayout(c) {
    var w = 5; var h = 4
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec) * h / w, MeasureSpec.EXACTLY))
}

internal class SkFileList(private val c: Context, private val stand: (SkDisk.Entry) -> SkStand, private val file: (SkDisk.Entry) -> File, private val here: () -> String) : RecyclerView.Adapter<SkFileList.Holder>() {
    var look = SkDisk.Look.COLUMNS
    /** Room for the date in the compact look. */
    var wide = false
    var rows: List<Any> = emptyList()

    private val nameInk = skColor(SkRole.TEXT); private val backInk = skColor(SkRole.FILE_BACK)
    private val note = skColor(SkRole.TEXT_SECONDARY); private val directory = skColor(SkRole.FILE_DIRECTORY)
    private val markInk = skColor(SkRole.FILE_MARK); private val line = Paint().apply { color = skColor(SkRole.FILE_ROW_LINE) }

    val tiles: Boolean get() = look == SkDisk.Look.TILES || look == SkDisk.Look.LARGE

    fun columns(width: Int): Int = when (look) {
        SkDisk.Look.COLUMNS -> width / c.skDp(300f)
        SkDisk.Look.LIST, SkDisk.Look.COMPACT -> 1
        SkDisk.Look.TILES -> width / c.skDp(104f)
        SkDisk.Look.LARGE -> width / c.skDp(168f)
    }.coerceAtLeast(1)

    /** The entries side by side are as high as the highest, so that the line under them runs straight. */
    val lines = object : RecyclerView.ItemDecoration() {
        override fun onDrawOver(canvas: Canvas, parent: RecyclerView, state: RecyclerView.State) {
            if (tiles) return
            val thick = c.skDp(1f).coerceAtLeast(1).toFloat()
            val columns = (parent.layoutManager as GridLayoutManager).spanCount
            for (i in 0 until parent.childCount) {
                val v = parent.getChildAt(i)
                val p = v.layoutParams as GridLayoutManager.LayoutParams
                canvas.drawRect(v.left.toFloat(), v.bottom - thick, v.right.toFloat(), v.bottom.toFloat(), line)
                if (p.spanSize == 1 && p.spanIndex < columns - 1) canvas.drawRect(v.right - thick, v.top.toFloat(), v.right.toFloat(), v.bottom.toFloat(), line)
            }
        }
    }

    abstract class Holder(v: View) : RecyclerView.ViewHolder(v) { abstract fun bind(row: Any) }

    override fun getItemCount() = rows.size
    override fun getItemViewType(position: Int) = if (rows[position] is SkHeading) -1 else look.ordinal
    override fun onBindViewHolder(holder: Holder, position: Int) = holder.bind(rows[position])
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder = when (viewType) {
        -1 -> Heading()
        SkDisk.Look.COMPACT.ordinal -> Compact()
        SkDisk.Look.TILES.ordinal -> Tile(false)
        SkDisk.Look.LARGE.ordinal -> Tile(true)
        else -> Row()
    }

    /** When an entry was changed, the same in every language. */
    private fun stamp(e: SkDisk.Entry): String = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(Date(e.changed))

    private inner class Heading : Holder(LinearLayout(c)) {
        private val name = skText(c, "", 15f, nameInk, bold = true, lines = 1).apply { ellipsize = TextUtils.TruncateAt.START; isSingleLine = true }
        private val count = skText(c, "", 14f, note)
        init {
            (itemView as LinearLayout).apply {
                layoutParams = RecyclerView.LayoutParams(FILL, WRAP)
                gravity = Gravity.CENTER_VERTICAL
                setPadding(skDp(14f), skDp(7f), skDp(14f), skDp(7f))
                addView(skIconView(c, R.drawable.sk_ic_directory, directory), LinearLayout.LayoutParams(skDp(20f), skDp(20f)))
                addView(name, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = skDp(10f) })
                addView(count, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = skDp(8f) })
            }
        }
        override fun bind(row: Any) {
            row as SkHeading
            name.text = if (row.dir.isEmpty()) here() else "/ " + row.dir.replace("/", " / ")
            count.text = row.count.toString()
        }
    }

    /** An entry: outside its mark, and inside it. */
    private abstract inner class Marked(private val inner: LinearLayout, private val mark: Float) : Holder(FrameLayout(c)) {
        fun put(outX: Float, outY: Float, height: Int) = (itemView as FrameLayout).run {
            layoutParams = RecyclerView.LayoutParams(FILL, WRAP)
            setPadding(skDp(outX), skDp(outY), skDp(outX), skDp(outY))
            addView(inner, FrameLayout.LayoutParams(FILL, height))
        }
        fun stands(s: SkStand) {
            inner.background = if (s.marked) skBox(c, markInk, mark, 12f) else null
            inner.foreground = if (s.tap != null) skRipple(c, 12f) else null
            inner.isSelected = s.marked
            if (s.tap != null) inner.setOnClickListener { s.tap.invoke() } else { inner.setOnClickListener(null); inner.isClickable = false }
        }
        fun ink(s: SkStand) = if (s.bright) nameInk else backInk
        fun icon(v: ImageView, e: SkDisk.Entry, s: SkStand) =
            v.setImageDrawable(skIcon(c, if (e.directory) R.drawable.sk_ic_directory else skFileIcon(e.name), if (e.directory) directory else ink(s)))
    }

    private inner class Row(private val inner: LinearLayout = LinearLayout(c)) : Marked(inner, 3f) {
        private val icon = ImageView(c)
        private val name = skText(c, "", 16f, nameInk, line = 19f, lines = 2)
        private val about = skText(c, "", 13f, note, line = 15f, lines = 1)
        init {
            inner.gravity = Gravity.CENTER_VERTICAL
            inner.setPadding(c.skDp(10f), c.skDp(3f), c.skDp(10f), c.skDp(3f))
            inner.addView(icon, LinearLayout.LayoutParams(c.skDp(24f), c.skDp(24f)))
            inner.addView(LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; addView(name); addView(about) }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = c.skDp(12f) })
            put(4f, 0f, FILL)
        }
        override fun bind(row: Any) {
            val e = row as SkDisk.Entry; val s = stand(e)
            stands(s); icon(icon, e, s)
            name.text = e.name; name.setTextColor(ink(s))
            about.text = if (e.directory) stamp(e) else stamp(e) + " · " + SkDisk.size(e.size)
        }
    }

    /** One line an entry, its name cut in the middle. The mark is thinner: at 3 dp it would cut the letters' tails. */
    private inner class Compact(private val inner: LinearLayout = LinearLayout(c)) : Marked(inner, 2f) {
        private val icon = ImageView(c)
        private val name = skText(c, "", 14f, nameInk, line = 17f).apply { isSingleLine = true; ellipsize = TextUtils.TruncateAt.MIDDLE }
        private val about = skText(c, "", 12f, note, lines = 1)
        init {
            inner.gravity = Gravity.CENTER_VERTICAL
            inner.setPadding(c.skDp(8f), c.skDp(1f), c.skDp(8f), c.skDp(1f))
            inner.addView(icon, LinearLayout.LayoutParams(c.skDp(16f), c.skDp(16f)))
            inner.addView(name, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = c.skDp(8f) })
            inner.addView(about, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = c.skDp(10f) })
            put(4f, 0f, FILL)
        }
        override fun bind(row: Any) {
            val e = row as SkDisk.Entry; val s = stand(e)
            stands(s); icon(icon, e, s)
            name.text = e.name; name.setTextColor(ink(s))
            about.text = listOfNotNull(if (wide) stamp(e) else null, if (e.directory) null else SkDisk.size(e.size)).joinToString(" · ")
            about.visibility = if (about.text.isEmpty()) View.GONE else View.VISIBLE
        }
    }

    /** The picture of a file that has one, else its icon as large as a picture would be, and the name under it. */
    private inner class Tile(private val large: Boolean, private val inner: LinearLayout = LinearLayout(c)) : Marked(inner, 3f) {
        private val picture = ImageView(c)
        private val name = skText(c, "", 13f, nameInk, line = 15f, lines = 2).apply { gravity = Gravity.CENTER_HORIZONTAL }
        private val about: TextView? = if (large) skText(c, "", 12f, note, line = 14f, lines = 1) else null
        init {
            inner.orientation = LinearLayout.VERTICAL
            inner.gravity = Gravity.CENTER_HORIZONTAL
            inner.setPadding(c.skDp(4f), c.skDp(4f), c.skDp(4f), c.skDp(2f))
            inner.addView(Shaped(c).apply {
                if (large) { w = 4; h = 3 }
                addView(picture, FrameLayout.LayoutParams(FILL, FILL))
                clipToOutline = true
                outlineProvider = object : ViewOutlineProvider() { override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(0, 0, view.width, view.height, c.skDp(8f).toFloat()) }
            }, LinearLayout.LayoutParams(FILL, WRAP))
            inner.addView(name, LinearLayout.LayoutParams(FILL, WRAP).apply { topMargin = c.skDp(1f) })
            about?.let { inner.addView(it, LinearLayout.LayoutParams(WRAP, WRAP)) }
            put(1f, 1f, WRAP)
        }
        override fun bind(row: Any) {
            val e = row as SkDisk.Entry; val s = stand(e)
            stands(s)
            name.text = e.name; name.setTextColor(ink(s))
            about?.text = if (e.directory) stamp(e) else SkDisk.size(e.size)
            picture.tag = null
            // an icon is drawn with a margin inside its square: it is enlarged by that margin
            picture.scaleType = ImageView.ScaleType.FIT_CENTER
            (if (e.directory) 1.5f else 1.2f).let { picture.scaleX = it; picture.scaleY = it }
            picture.imageAlpha = 255
            icon(picture, e, s)
            if (SkFilePictures.has(e)) SkFilePictures.into(picture, file(e), e) { b ->
                picture.scaleX = 1f; picture.scaleY = 1f
                picture.scaleType = ImageView.ScaleType.CENTER_CROP
                picture.imageAlpha = if (s.bright) 255 else 115
                picture.setImageBitmap(b)
            }
        }
    }
}
