/*
 * 白い熊 fork (sk): the one file dialog of the house (白い熊, 2026-12-31; the black-yellow skill, "File dialog
 * — one for every disk operation"), in its three forms: a file saved, a file opened, a directory chosen.
 *
 * Almost the whole screen, the app dimmed around it. From the top: what is done; the list's tools, the
 * path, the storage; the list in a box of its own, in one of five looks; the name, where a file is
 * saved; Cancel and the main pill, which repeats the head's icon. In little room the head and the
 * storage step aside, then the tools and the name's label.
 *
 * An activity on a transparent window, so that whatever used to open Android's picker can open it and
 * gets its answer the same way: "file://" addresses in `data`, several in `clipData`. SkFiles.kt puts
 * the question and falls back to Android's picker where the access to all files is missing.
 */
package cx.ring.sk

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.MimeTypeMap
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.addCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cx.ring.R
import cx.ring.utils.DialogTheme
import cx.ring.utils.Flash
import cx.ring.utils.showDestructive
import java.io.File
import java.util.concurrent.Executors

class SkFileActivity : AppCompatActivity() {
    private companion object {
        const val ORDER = "files_order"
        const val HIDDEN = "files_hidden"
        const val LOOK = "files_look_"
        const val STATE_AT = "at"
        const val STATE_NAME = "name"
    }

    private lateinit var mode: SkFiles.Mode
    private var endings: Set<String>? = null
    private var types: List<String> = emptyList()
    private var several = false
    private lateinit var lookKey: String

    private val main = Handler(Looper.getMainLooper())
    private val workers = Executors.newCachedThreadPool()
    private lateinit var volumes: List<SkDisk.Volume>
    private lateinit var used: List<String>

    private lateinit var at: File
    private var order = SkDisk.Order.NAME
    private var hidden = false
    /** What lies here: null while it is read; unreadable where it cannot be. */
    private var lying: List<SkDisk.Entry>? = null
    private var unreadable = false
    private var empty = false
    /** By the path from the open directory, since a search finds what lies further down. */
    private var marked = emptySet<String>()
    private var tagList: List<SkTag> = emptyList()
    @Volatile private var reading = 0

    private var search: SkFileSearchUi? = null
    private var tree: SkFileTree? = null
    private var found: SkFound? = null
    @Volatile private var walking = 0
    @Volatile private var finding = 0

    private lateinit var panel: FrameLayout
    private lateinit var column: LinearLayout
    private lateinit var head: View
    private lateinit var headLine: View
    private lateinit var tools: LinearLayout
    private lateinit var toolsGap: View
    private lateinit var searchTool: ImageView
    private lateinit var orderTool: ImageView
    private lateinit var lookTool: ImageView
    private lateinit var hiddenTool: ImageView
    private lateinit var searchBox: FrameLayout
    private lateinit var helpBox: LinearLayout
    private lateinit var helpTitle: TextView
    private lateinit var helpList: FrameLayout
    private lateinit var pathBox: LinearLayout
    private lateinit var room: Room
    private lateinit var filters: SkFilterHead
    private lateinit var listBox: LinearLayout
    private lateinit var count: TextView
    private var markAll: TextView? = null
    private lateinit var says: TextView
    private lateinit var listArea: FrameLayout
    private lateinit var list: RecyclerView
    private lateinit var rows: SkFileList
    private var nameLabel: View? = null
    private var name: EditText? = null
    private lateinit var doIt: TextView
    private var menu: View? = null

    private val picturesOnly: Boolean get() = mode == SkFiles.Mode.OPEN && endings == null && types.isNotEmpty() && types.all { it.startsWith("image/") || it.startsWith("video/") }
    private val modeIcon: Int get() = when (mode) { SkFiles.Mode.SAVE -> R.drawable.sk_ic_save; SkFiles.Mode.OPEN -> R.drawable.sk_ic_f_file; SkFiles.Mode.DIRECTORY -> R.drawable.sk_ic_directory }
    private val modeColor: Int get() = skColor(when (mode) { SkFiles.Mode.SAVE -> SkRole.FILE_SAVE; SkFiles.Mode.OPEN -> SkRole.FILE_OPEN; SkFiles.Mode.DIRECTORY -> SkRole.FILE_DIRECTORY })
    private val looking: Boolean get() = search?.spec != null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(Activity.RESULT_CANCELED)
        // not exported, but a state restored after the access was taken away would show an empty dialog
        if (!SkFiles.available()) { finish(); return }
        mode = SkFiles.Mode.entries.firstOrNull { it.name == intent.getStringExtra(SkFiles.EXTRA_MODE) } ?: SkFiles.Mode.OPEN
        endings = intent.getStringArrayExtra(SkFiles.EXTRA_ENDINGS)?.toSet()
        types = intent.getStringArrayExtra(Intent.EXTRA_MIME_TYPES).orEmpty().toList()
        several = mode == SkFiles.Mode.OPEN && intent.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false)
        lookKey = LOOK + if (picturesOnly) "pictures" else mode.name.lowercase()

        val prefs = SkFiles.prefs(this)
        volumes = SkDisk.volumes(this)
        used = prefs.getString(SkFiles.KEY_USED, null).orEmpty().split('\n').filter { it.isNotEmpty() }
        order = SkDisk.Order.entries.firstOrNull { it.name == prefs.getString(ORDER, null) } ?: SkDisk.Order.NAME
        hidden = prefs.getBoolean(HIDDEN, false)
        at = SkDisk.nearest((savedInstanceState?.getString(STATE_AT) ?: intent.getStringExtra(SkFiles.EXTRA_START) ?: used.firstOrNull())?.let { File(it) }, volumes)

        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        build(savedInstanceState?.getString(STATE_NAME) ?: intent.getStringExtra(Intent.EXTRA_TITLE).orEmpty().replace('/', '_').replace('\n', ' '))
        rows.look = SkDisk.Look.entries.firstOrNull { it.name == prefs.getString(lookKey, null) } ?: if (picturesOnly) SkDisk.Look.TILES else SkDisk.Look.COLUMNS

        // Back closes a menu that is open, then the help of the search, else the dialog
        onBackPressedDispatcher.addCallback(this) {
            val s = search
            if (menu != null) closeMenu() else if (s?.panel != null) s.show(null) else finish()
        }
        workers.execute { val tags = SkTagStore.tags(applicationContext); main.post { tagList = tags; if (search != null) { tellTags(); look() } } }
        drawTools()
        read()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (::at.isInitialized) outState.putString(STATE_AT, at.path)
        name?.let { outState.putString(STATE_NAME, it.text.toString()) }
    }

    override fun onDestroy() {
        reading++; walking++; finding++
        main.removeCallbacksAndMessages(null)
        workers.shutdownNow()
        super.onDestroy()
    }

    // ---- the panel, from the top

    @SuppressLint("ClickableViewAccessibility")
    private fun build(suggested: String) {
        val c: Context = this
        val divider = skColor(SkRole.DIVIDER); val note = skColor(SkRole.TEXT_SECONDARY); val boxFrame = skColor(SkRole.FILE_BOX_FRAME)
        panel = FrameLayout(c).apply {
            background = skBox(c, skColor(SkRole.DIALOG_FRAME), 3f, 24f, skColor(SkRole.DIALOG_GROUND))
            skDp(3f).let { setPadding(it, it, it, it) }
            clipToOutline = true
            isClickable = true
        }
        column = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; isFocusableInTouchMode = true }
        panel.addView(column, FrameLayout.LayoutParams(FILL, FILL))

        head = LinearLayout(c).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(skDp(16f), skDp(12f), skDp(16f), skDp(12f))
            addView(skIconView(c, modeIcon, modeColor).apply { background = skBox(c, modeColor, 2.5f, 25f); skDp(11f).let { setPadding(it, it, it, it) } }, LinearLayout.LayoutParams(skDp(50f), skDp(50f)))
            addView(LinearLayout(c).apply {
                orientation = LinearLayout.VERTICAL
                addView(skText(c, getString(when (mode) { SkFiles.Mode.SAVE -> R.string.sk_fd_save_title; SkFiles.Mode.OPEN -> R.string.sk_fd_open_title; SkFiles.Mode.DIRECTORY -> R.string.sk_fd_directory_title }), 22f, skColor(SkRole.DIALOG_TITLE), true).apply { ViewCompat.setAccessibilityHeading(this, true) })
                intent.getIntExtra(SkFiles.EXTRA_WHAT, 0).takeIf { it != 0 }?.let { addView(skText(c, getString(it), 14f, note, lines = 2).apply { setPadding(0, skDp(2f), 0, 0) }) }
            }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = skDp(14f) })
        }
        column.addView(head, LinearLayout.LayoutParams(FILL, WRAP))
        headLine = View(c).apply { setBackgroundColor(divider) }
        column.addView(headLine, LinearLayout.LayoutParams(FILL, skDp(1f)))

        searchTool = skTool(c, 44f, 24f) { if (search == null) beginSearch() else endSearch() }
        orderTool = skTool(c, 44f, 24f) { orderMenu() }.apply { contentDescription = getString(R.string.sk_fd_sort) }
        lookTool = skTool(c, 44f, 24f) { lookMenu() }.apply { contentDescription = getString(R.string.sk_fd_look) }
        hiddenTool = skTool(c, 44f, 24f) { hidden = !hidden; SkFiles.prefs(c).edit().putBoolean(HIDDEN, hidden).apply(); drawTools(); if (search != null) walk(); read() }
        tools = LinearLayout(c).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(skDp(18f), 0, skDp(10f), 0)
            addView(skText(c, getString(if (mode == SkFiles.Mode.SAVE) R.string.sk_fd_save_in else R.string.sk_fd_location), 18f, skColor(SkRole.DIALOG_TITLE), lines = 1), LinearLayout.LayoutParams(0, WRAP, 1f))
            for (t in listOf(searchTool, orderTool, lookTool, hiddenTool)) addView(t, LinearLayout.LayoutParams(skDp(44f), skDp(44f)))
        }
        column.addView(tools, LinearLayout.LayoutParams(FILL, skDp(52f)))
        toolsGap = View(c)
        column.addView(toolsGap, LinearLayout.LayoutParams(FILL, skDp(10f)))

        searchBox = FrameLayout(c)
        column.addView(searchBox, LinearLayout.LayoutParams(FILL, WRAP))
        helpTitle = skText(c, "", 18f, skColor(SkRole.DIALOG_TITLE), true)
        helpList = FrameLayout(c).apply { setPadding(skDp(16f), 0, skDp(16f), skDp(1.25f)) }
        helpBox = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            background = skBox(c, skColor(SkRole.PILL_FRAME), 1.25f, 16f)
            addView(LinearLayout(c).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(skDp(16f), skDp(6f), skDp(6f), 0)
                addView(helpTitle, LinearLayout.LayoutParams(0, WRAP, 1f))
                addView(skTool(c, 40f, 20f) { search?.show(null) }.apply { setImageDrawable(skIcon(c, R.drawable.sk_ic_f_close, skColor(SkRole.FILE_TOOL))); contentDescription = getString(R.string.sk_set_close) }, LinearLayout.LayoutParams(skDp(40f), skDp(40f)))
            })
            addView(helpList, LinearLayout.LayoutParams(FILL, 0, 1f))
        }
        column.addView(helpBox, LinearLayout.LayoutParams(FILL, 0, 1f).apply { setMargins(skDp(14f), 0, skDp(14f), skDp(4f)) })

        pathBox = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; background = skBox(c, boxFrame, 1.25f, 14f) }
        column.addView(pathBox, LinearLayout.LayoutParams(FILL, WRAP).apply { marginStart = skDp(14f); marginEnd = skDp(14f) })
        room = Room(c)
        column.addView(room, LinearLayout.LayoutParams(FILL, WRAP).apply { setMargins(skDp(18f), skDp(8f), skDp(18f), 0) })
        filters = SkFilterHead(c).apply {
            screen = SkSearchFilters.SCREEN
            onOpened = { fit() }
            listener = object : SkFilterHead.Listener {
                override fun onClearAll() { search?.dropFilters() }
                override fun onState(stateId: String?) { search?.kind(SkFoundKind.entries.firstOrNull { it.name == stateId }) }
                override fun onChip(group: SkFilterModel.Group, chip: SkFilterModel.Chip) { search?.toggle(chip.id) }
            }
        }
        column.addView(filters, LinearLayout.LayoutParams(FILL, WRAP).apply { marginStart = skDp(4f); marginEnd = skDp(4f) })

        // the list, in a box of its own that takes the room that is left
        count = skText(c, "", 14f, note, lines = 2)
        val listHead = LinearLayout(c).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = skDp(48f)
            setPadding(skDp(16f), 0, skDp(8f), 0)
            addView(count, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginEnd = skDp(8f) })
            if (mode != SkFiles.Mode.OPEN) addView(skActionPill(c, getString(R.string.sk_fd_new_directory), R.drawable.sk_ic_directory_new, skColor(SkRole.FILE_DIRECTORY), 14f) { newDirectory() })
            else if (several) addView(skActionPill(c, getString(R.string.sk_fd_mark_all), R.drawable.sk_ic_mark_all, skColor(SkRole.PILL_TEXT), 14f) { markAll() }.also { markAll = it })
        }
        says = skText(c, "", 15f, note).apply { skDp(16f).let { setPadding(it, it, it, it) } }
        rows = SkFileList(c, ::stand, { File(at, it.path) }, { volumes.firstOrNull { it.root == at }?.label ?: at.name })
        list = RecyclerView(c).apply {
            layoutManager = GridLayoutManager(c, 1).apply { spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() { override fun getSpanSize(position: Int) = if (rows.rows.getOrNull(position) is SkHeading) spanCount else 1 } }
            adapter = rows
            itemAnimator = null
            clipToPadding = false
            addItemDecoration(rows.lines)
        }
        listArea = FrameLayout(c).apply { addView(list, FrameLayout.LayoutParams(FILL, FILL)); addView(SkScrollGrip(c, list), FrameLayout.LayoutParams(FILL, FILL)) }
        listBox = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            background = skBox(c, boxFrame, 1.25f, 16f)
            skDp(1.25f).let { setPadding(it, it, it, it) }
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() { override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(0, 0, view.width, view.height, skDp(16f).toFloat()) }
            addView(listHead, LinearLayout.LayoutParams(FILL, WRAP))
            addView(View(c).apply { setBackgroundColor(divider) }, LinearLayout.LayoutParams(FILL, skDp(1f)))
            addView(says, LinearLayout.LayoutParams(FILL, WRAP))
            addView(listArea, LinearLayout.LayoutParams(FILL, 0, 1f))
        }
        column.addView(listBox, LinearLayout.LayoutParams(FILL, 0, 1f).apply { setMargins(skDp(14f), skDp(10f), skDp(14f), skDp(4f)) })

        val foot = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(skDp(14f), skDp(6f), skDp(14f), skDp(14f)) }
        if (mode == SkFiles.Mode.SAVE) buildName(foot, suggested)
        doIt = skActionPill(c, "", modeIcon, modeColor, 16f, main = true) { finishUp() }
        // too wide for one line — "Use this directory" in Japanese on the folded screen — the pills stand under each other
        foot.addView(SkFlow(c, skDp(12f), skDp(8f), atEnd = true).apply {
            addView(skActionPill(c, getString(android.R.string.cancel), R.drawable.sk_ic_f_close, skColor(SkRole.PILL_TEXT), 16f) { finish() })
            addView(doIt)
        }, LinearLayout.LayoutParams(FILL, WRAP).apply { topMargin = skDp(12f) })
        column.addView(foot, LinearLayout.LayoutParams(FILL, WRAP))

        val screen = FrameLayout(c).apply { setBackgroundColor(skColor(SkRole.FILE_SURROUND)); addView(panel, FrameLayout.LayoutParams(FILL, FILL)) }
        ViewCompat.setOnApplyWindowInsetsListener(screen) { v, insets ->
            val i = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            val m = skDp(10f)
            v.setPadding(i.left + m, i.top + m, i.right + m, i.bottom + m)
            WindowInsetsCompat.CONSUMED
        }
        setContentView(screen)
        panel.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob -> if (r - l != or - ol || b - t != ob - ot) panel.post { closeMenu(); fit() } }
        list.addOnLayoutChangeListener { _, l, _, r, _, ol, _, or, _ -> if (r - l != or - ol) list.post { span() } }
        column.requestFocus()
        fit()
    }

    private fun buildName(foot: LinearLayout, suggested: String) {
        val c: Context = this
        nameLabel = LinearLayout(c).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(skDp(4f), 0, 0, skDp(4f))
            addView(skIconView(c, R.drawable.sk_ic_edit, skColor(SkRole.FILE_NAME)), LinearLayout.LayoutParams(skDp(18f), skDp(18f)))
            addView(skText(c, getString(R.string.sk_fd_name), 14f, skColor(SkRole.DIALOG_TEXT), true), LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = skDp(6f) })
        }.also { foot.addView(it) }
        val kind = skIconView(c, skFileIcon(suggested), skColor(SkRole.FILE_NAME))
        val field = EditText(c).apply {
            background = null
            setPadding(0, skDp(11f), 0, skDp(11f))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            setTextColor(skColor(SkRole.FIELD_TEXT))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            // a long name wraps, but Enter ends the writing
            setHorizontallyScrolling(false)
            maxLines = 3
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            setText(suggested)
            contentDescription = getString(R.string.sk_fd_name)
            setOnEditorActionListener { _, _, _ -> letKeyboardGo(); true }
        }
        val box = LinearLayout(c).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = skBox(c, skColor(SkRole.FIELD_FRAME), 1.25f, 14f)
            setPadding(skDp(12f), skDp(2f), skDp(12f), skDp(2f))
            addView(kind, LinearLayout.LayoutParams(skDp(24f), skDp(24f)))
            addView(field, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = skDp(10f) })
        }
        field.setOnFocusChangeListener { _, on -> box.background = skBox(c, skColor(SkRole.FIELD_FRAME), if (on) 2f else 1.25f, 14f) }
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable) { kind.setImageDrawable(skIcon(c, skFileIcon(s.toString()), skColor(SkRole.FILE_NAME))); drawPill() }
        })
        name = field
        foot.addView(box, LinearLayout.LayoutParams(FILL, WRAP))
    }

    private fun letKeyboardGo() {
        getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(panel.windowToken, 0)
        column.requestFocus()
    }

    /** What the room allows to be seen. */
    private fun fit() {
        val density = resources.displayMetrics.density
        val tall = if (panel.height > 0) (panel.height - 2 * skDp(3f)) / density else 2000f
        val s = search
        // opened filters take the room of the head, the path and the storage, never that of the list and the pills
        val filtering = looking && filters.isOpened && s?.panel == null && tall < 1100
        val low = filtering || tall < (if (s == null) 560 else 700)
        val veryLow = tall < 330
        val helping = s?.panel != null
        fun View.shown(on: Boolean) { visibility = if (on) View.VISIBLE else View.GONE }
        head.shown(!low); headLine.shown(!low)
        tools.shown(!veryLow); toolsGap.shown(veryLow)
        s?.fit(veryLow, filtering && tall < 700)
        helpBox.shown(helping)
        s?.let { helpTitle.setText(it.title) }
        pathBox.shown(!helping && !filtering)
        room.shown(!helping && !low)
        filters.shown(!helping && !veryLow && looking && found != null && found?.error == null)
        filters.noBar = low && !filters.isOpened
        filters.mostHeight = Math.round(((tall - 390) / 2).coerceIn(80f, 330f) * density)
        listBox.shown(!helping)
        nameLabel?.shown(!veryLow)
        rows.wide = panel.width >= 560 * density
        span()
    }

    @SuppressLint("NotifyDataSetChanged")
    private fun span() {
        val columns = rows.columns(list.width)
        val g = list.layoutManager as GridLayoutManager
        if (g.spanCount != columns) { g.spanCount = columns; rows.notifyDataSetChanged() }
        list.setPadding(0, if (rows.tiles) skDp(2f) else 0, 0, skDp(8f))
    }

    private fun drawTools() {
        fun ImageView.show(icon: Int) = setImageDrawable(skIcon(context, icon, skColor(SkRole.FILE_TOOL)))
        searchTool.show(if (search == null) R.drawable.sk_ic_search else R.drawable.sk_ic_search_off)
        searchTool.contentDescription = getString(if (search == null) R.string.sk_fd_search_by else R.string.sk_fd_search_end)
        orderTool.show(order.icon)
        lookTool.show(rows.look.icon)
        hiddenTool.show(if (hidden) R.drawable.sk_ic_eye else R.drawable.sk_ic_eye_off)
        hiddenTool.contentDescription = getString(if (hidden) R.string.sk_fd_hidden else R.string.sk_fd_hidden_off)
    }

    // ---- what is shown

    /** Another directory: the marks are dropped and a search ends. */
    private fun enter(dir: File) {
        closeMenu()
        if (dir == at) return
        at = dir
        marked = emptySet()
        if (search != null) endSearch()
        read()
    }

    private fun read() {
        val mine = ++reading
        val dir = at; val order = order; val hidden = hidden
        lying = null
        unreadable = false
        drawPath()
        if (!looking) drawList(true)
        workers.execute {
            val all = runCatching { SkDisk.list(dir) }.getOrNull()
            val sorted = SkDisk.sorted(all.orEmpty().filter { hidden || !it.name.startsWith(".") }, order)
            val total = dir.totalSpace; val free = dir.usableSpace
            main.post {
                if (mine != reading) return@post
                lying = sorted
                unreadable = all == null
                empty = all?.isEmpty() == true
                room.show(total, free)
                if (!looking) drawList(true)
                drawPill()
            }
        }
    }

    private val shown: List<SkDisk.Entry> get() = if (looking) found?.groups.orEmpty().flatMap { it.second } else lying.orEmpty()

    /** [anew]: another list, which begins at its top. */
    @SuppressLint("NotifyDataSetChanged")
    private fun drawList(anew: Boolean) {
        val here = shown
        rows.rows = if (looking) found?.groups.orEmpty().flatMap { (dir, of) -> listOf<Any>(SkHeading(dir, of.size)) + of } else here
        rows.notifyDataSetChanged()
        if (anew) list.scrollToPosition(0)
        val error = found?.error?.takeIf { looking }
        val text = when {
            error != null -> getString(R.string.sk_fd_search_regex_error, error)
            looking -> if (here.isEmpty() && found?.done == true) getString(R.string.sk_fd_none) else null
            lying == null || here.isNotEmpty() -> null
            unreadable -> getString(R.string.sk_fd_unreadable)
            empty -> getString(R.string.sk_fd_empty)
            else -> getString(R.string.sk_fd_none)
        }
        says.text = text
        says.setTextColor(skColor(if (error != null || !looking && unreadable) SkRole.DANGER else SkRole.TEXT_SECONDARY))
        says.visibility = if (text != null) View.VISIBLE else View.GONE
        count.text = when {
            looking -> getString(if (found?.done == false) R.string.sk_fd_search_running else R.string.sk_fd_search_results)
            lying == null -> getString(R.string.sk_fd_reading)
            unreadable -> ""
            else -> getString(R.string.sk_fd_count, here.count { it.directory }, here.count { !it.directory })
        }
        drawMarks(here)
    }

    private fun drawMarks(here: List<SkDisk.Entry> = shown) {
        markAll?.apply {
            val can = here.filter { takes(it) }
            visibility = if (can.isEmpty()) View.GONE else View.VISIBLE
            setText(if (can.isNotEmpty() && can.all { it.path in marked }) R.string.sk_fd_mark_none else R.string.sk_fd_mark_all)
        }
        drawPill()
    }

    /** What is out of sight is not taken along. */
    private fun taken(): List<String> = if (marked.isEmpty()) emptyList() else shown.map { it.path }.filter { it in marked }

    private fun drawPill() {
        val n = if (mode == SkFiles.Mode.OPEN) taken().size else 0
        doIt.text = when (mode) {
            SkFiles.Mode.SAVE -> getString(R.string.sk_fd_save)
            SkFiles.Mode.OPEN -> if (several && n > 0) getString(R.string.sk_fd_open_several, n) else getString(R.string.sk_fd_open)
            SkFiles.Mode.DIRECTORY -> getString(R.string.sk_fd_use)
        }
        // nothing is saved into, or chosen as, a directory that cannot be read
        val on = lying != null && !unreadable && when (mode) { SkFiles.Mode.SAVE -> written().let { it.isNotEmpty() && '/' !in it && it != "." && it != ".." }; SkFiles.Mode.OPEN -> n > 0; SkFiles.Mode.DIRECTORY -> true }
        doIt.isEnabled = on
        doIt.alpha = if (on) 1f else 0.38f
    }

    private fun written(): String = name?.text?.toString().orEmpty().replace('\n', ' ').trim()

    private fun takes(e: SkDisk.Entry): Boolean {
        if (mode != SkFiles.Mode.OPEN || e.directory) return false
        val ending = SkDisk.ending(e.name)
        endings?.let { return ending in it }
        if (types.isEmpty() || types.any { it == "*/*" }) return true
        val type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ending)
        val kind = SkFoundKind.of(e.name, false)
        return types.any { t ->
            t == type || t.endsWith("/*") && type?.startsWith(t.removeSuffix("*")) == true ||
                t == "image/*" && kind == SkFoundKind.PICTURES || t == "video/*" && kind == SkFoundKind.VIDEOS || t == "audio/*" && kind == SkFoundKind.AUDIO
        }
    }

    @SuppressLint("NotifyDataSetChanged")
    private fun mark(to: Set<String>) { marked = to; rows.notifyDataSetChanged(); drawMarks() }

    private fun markAll() {
        val can = shown.filter { takes(it) }.map { it.path }
        mark(if (marked.containsAll(can)) emptySet() else marked + can)
    }

    private fun stand(e: SkDisk.Entry): SkStand = when {
        e.directory -> SkStand({ enter(File(at, e.path)) }, marked = false, bright = true)
        takes(e) -> SkStand({ mark(if (!several) setOf(e.path) else if (e.path in marked) marked - e.path else marked + e.path) }, e.path in marked, bright = true)
        // when saving, a file that is there lends its name
        mode == SkFiles.Mode.SAVE -> SkStand({ name?.setText(e.name); name?.let { it.setSelection(it.length()) } }, marked = false, bright = false)
        else -> SkStand(null, marked = false, bright = false)
    }

    // ---- the path and the storage

    private val volume: SkDisk.Volume? get() = volumes.filter { it.holds(at) }.maxByOrNull { it.root.path.length }

    /** The storage, which opens the places, and every directory down to the open one, each a way there. A long press asks for a path. */
    private fun drawPath() {
        val c: Context = this
        val held = View.OnLongClickListener { typePath(); true }
        val volume = volume
        val parts = generateSequence(at) { if (it == volume?.root) null else it.parentFile }.toList().reversed()
        val dim = skColor(SkRole.TEXT_SECONDARY); val ink = skColor(SkRole.DIALOG_TEXT)
        pathBox.removeAllViews()
        pathBox.addView(LinearLayout(c).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(skDp(12f), 0, 0, 0)
            background = skRipple(c, 14f)
            contentDescription = getString(R.string.sk_fd_places)
            setOnClickListener { placesMenu() }
            setOnLongClickListener(held)
            val alone = parts.size == 1
            addView(skIconView(c, R.drawable.sk_ic_directory, skColor(SkRole.FILE_DIRECTORY)), LinearLayout.LayoutParams(skDp(22f), skDp(22f)))
            addView(skText(c, volume?.label ?: "/", 15f, if (alone) ink else dim, alone, lines = 1).apply { maxWidth = skDp(180f); setPadding(0, skDp(10f), 0, skDp(10f)) }, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = skDp(8f) })
            addView(skIconView(c, R.drawable.sk_ic_drop_down, dim), LinearLayout.LayoutParams(skDp(20f), skDp(20f)))
        })
        val steps = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, 0, skDp(8f), 0); setOnLongClickListener(held) }
        parts.drop(1).forEach { dir ->
            val last = dir == at
            steps.addView(skIconView(c, R.drawable.sk_ic_chevron, dim), LinearLayout.LayoutParams(skDp(18f), skDp(18f)))
            steps.addView(skText(c, dir.name, 15f, if (last) ink else dim, last, lines = 1).apply {
                setPadding(skDp(8f), skDp(10f), skDp(8f), skDp(10f))
                background = skRipple(c, 14f)
                setOnClickListener { if (!last) enter(dir) }
                setOnLongClickListener(held)
            })
        }
        // the open directory is the end of the path, and the end is what is in sight
        pathBox.addView(HorizontalScrollView(c).apply {
            isHorizontalScrollBarEnabled = false
            isFillViewport = true
            addView(steps, FrameLayout.LayoutParams(WRAP, WRAP))
            addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> scrollTo(steps.width, 0) }
        }, LinearLayout.LayoutParams(0, WRAP, 1f))
    }

    /** How full the storage is, in words and as a bar; in the warning's colour where less than a tenth is free. */
    private class Room(c: Context) : LinearLayout(c) {
        private val used = skText(c, " ", 12f, skColor(SkRole.TEXT_SECONDARY), lines = 1)
        private val spare = skText(c, " ", 12f, skColor(SkRole.TEXT_SECONDARY), lines = 1)
        private var part = 0f
        private var ink = skColor(SkRole.PROGRESS)
        private val bar = object : View(c) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            override fun onDraw(canvas: Canvas) {
                val h = height.toFloat()
                paint.color = skColor(SkRole.PROGRESS_TRACK); canvas.drawRoundRect(0f, 0f, width.toFloat(), h, h / 2, h / 2, paint)
                paint.color = ink; canvas.drawRoundRect(0f, 0f, width * part, h, h / 2, h / 2, paint)
            }
        }
        init {
            orientation = VERTICAL
            addView(LinearLayout(c).apply { addView(used, LayoutParams(0, WRAP, 1f)); addView(spare) })
            addView(bar, LayoutParams(FILL, skDp(4f)).apply { topMargin = skDp(2f) })
        }
        fun show(all: Long, free: Long) {
            if (all <= 0) return
            val low = free < all / 10
            ink = skColor(if (low) SkRole.DANGER else SkRole.PROGRESS)
            part = ((all - free).toFloat() / all).coerceIn(0f, 1f)
            used.text = context.getString(R.string.sk_fd_used, SkDisk.size(all - free), SkDisk.size(all))
            spare.text = context.getString(R.string.sk_fd_free, SkDisk.size(free))
            spare.setTextColor(if (low) ink else skColor(SkRole.TEXT_SECONDARY))
            bar.invalidate()
        }
    }

    // ---- the search

    private fun beginSearch() {
        closeMenu()
        val s = SkFileSearchUi(this, { look() }, { fit() }, { endSearch() })
        search = s
        searchBox.addView(s)
        helpList.addView(s.help, FrameLayout.LayoutParams(FILL, FILL))
        // walked from the opening of the search on, so that the names are there when something is typed
        walk()
        drawTools(); fit()
        s.begin()
    }

    private fun endSearch() {
        search?.letKeyboardGo()
        search = null; tree = null; found = null
        walking++; finding++
        searchBox.removeAllViews(); helpList.removeAllViews()
        drawTools(); fit()
        drawList(true)
    }

    private fun walk() {
        val mine = ++walking
        val t = SkFileTree(at, hidden)
        tree = t
        workers.execute { runCatching { t.walk { mine == walking } } }
        look()
    }

    private fun tellTags() { search?.know(found?.all ?: SkCounted(), tagList) }

    /** Looks for what the field and the filters ask for, again and again while the walk brings names. */
    private fun look() {
        val mine = ++finding
        val s = search ?: return
        val t = tree ?: return
        val spec = s.spec
        if (spec == null) { found = null; fit(); drawList(true); tellTags(); return }
        val finder = t.Finder(spec, tagList, order)
        var first = true
        workers.execute {
            var wait = 100L
            while (mine == finding) {
                val f = finder.more { mine == finding } ?: break
                main.post {
                    if (mine != finding) return@post
                    found = f
                    if (f.error == null) filters.setModel(SkSearchFilters.model(this, f, spec))
                    fit(); drawList(first); tellTags()
                    first = false
                }
                if (f.done) break
                try { Thread.sleep(wait) } catch (e: InterruptedException) { break }
                wait = (wait * 2).coerceAtMost(1000)
            }
        }
    }

    // ---- the menus, drawn inside the panel so that they stay within it in every size

    private fun closeMenu() { menu?.let { panel.removeView(it) }; menu = null }

    private fun openMenu(under: View, most: Float, atEnd: Boolean, fill: LinearLayout.() -> Unit) {
        closeMenu()
        letKeyboardGo()
        val c: Context = this
        val inside = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
            dividerDrawable = android.graphics.drawable.GradientDrawable().apply { setSize(0, skDp(8f)); setColor(Color.TRANSPARENT) }
            fill()
        }
        val side = skDp(14f)
        val box = ScrollView(c).apply {
            background = skBox(c, skColor(SkRole.MENU_FRAME), 1.5f, 18f, skColor(SkRole.MENU_GROUND))
            clipToOutline = true
            skDp(10f).let { setPadding(it, it, it, it) }
            addView(inside)
        }
        val back = FrameLayout(c).apply {
            setOnClickListener { closeMenu() }
            val wide = minOf(skDp(most), panel.width - 2 * skDp(3f) - 2 * side)
            addView(box, FrameLayout.LayoutParams(wide, WRAP, if (atEnd) Gravity.TOP or Gravity.RIGHT else Gravity.TOP or Gravity.LEFT).apply { setMargins(side, under.bottom, side, side) })
        }
        panel.addView(back, FrameLayout.LayoutParams(FILL, FILL))
        menu = back
    }

    private fun LinearLayout.word(text: Int) = addView(skText(context, getString(text), 13f, skColor(SkRole.TEXT_SECONDARY)).apply { setPadding(skDp(6f), skDp(2f), 0, 0) })

    /** A pill as wide as the menu; the one in use has the thick frame, bold words and a tick. */
    private fun LinearLayout.row(icon: Int, tint: Int, label: String, chosen: Boolean = false, below: String = "", onClick: () -> Unit) {
        val c = context
        val ink = skColor(SkRole.MENU_LABEL)
        addView(LinearLayout(c).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = skDp(42f)
            setPadding(skDp(14f), skDp(6f), skDp(14f), skDp(6f))
            background = skPillBackground(resources.displayMetrics.density, skColor(SkRole.MENU_ROW_FRAME), Color.TRANSPARENT, chosen)
            isSelected = chosen
            addView(skIconView(c, icon, tint), LinearLayout.LayoutParams(skDp(22f), skDp(22f)))
            addView(LinearLayout(c).apply {
                orientation = LinearLayout.VERTICAL
                addView(skText(c, label, 16f, ink, chosen, line = 20f).apply { isSingleLine = true; ellipsize = TextUtils.TruncateAt.MIDDLE })
                if (below.isNotEmpty()) addView(skText(c, below, 12f, skColor(SkRole.TEXT_SECONDARY), line = 15f).apply { isSingleLine = true; ellipsize = TextUtils.TruncateAt.START })
            }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = skDp(12f) })
            if (chosen) addView(ImageView(c).apply { setImageDrawable(SkGlyphDrawable(SkGlyph.CHECK, ink, skDp(20f))) }, LinearLayout.LayoutParams(skDp(20f), skDp(20f)).apply { marginStart = skDp(8f) })
            setOnClickListener { onClick() }
        }, LinearLayout.LayoutParams(FILL, WRAP))
    }

    private fun orderMenu() = openMenu(tools, 250f, true) {
        for (o in SkDisk.Order.entries) row(o.icon, skColor(SkRole.FILE_TOOL), getString(o.label), o == order) {
            closeMenu(); order = o
            SkFiles.prefs(context).edit().putString(ORDER, o.name).apply()
            drawTools(); read(); if (search != null) look()
        }
    }

    private fun lookMenu() = openMenu(tools, 250f, true) {
        for (l in SkDisk.Look.entries) row(l.icon, skColor(SkRole.FILE_TOOL), getString(l.label), l == rows.look) {
            closeMenu(); rows.look = l
            SkFiles.prefs(context).edit().putString(lookKey, l.name).apply()
            list.recycledViewPool.clear()
            drawTools(); span(); drawList(true)
        }
    }

    private fun placesMenu() = openMenu(pathBox, 360f, false) {
        val blue = skColor(SkRole.FILE_DIRECTORY)
        val inUse = volume
        word(R.string.sk_fd_storages)
        volumes.forEach { v -> row(R.drawable.sk_ic_f_sd_card, blue, v.label, v === inUse) { enter(v.root) } }
        val lately = used.map { File(it) }.filter { it != at && it.isDirectory }.take(6)
        if (lately.isNotEmpty()) word(R.string.sk_fd_used_last)
        lately.forEach { dir -> row(R.drawable.sk_ic_order_newest, blue, volumes.firstOrNull { it.root == dir }?.label ?: dir.name, below = dir.path) { enter(dir) } }
        row(R.drawable.sk_ic_keyboard, skColor(SkRole.FILE_TOOL), getString(R.string.sk_fd_type_path)) { typePath() }
    }

    // ---- the small questions

    /** Asks for one line; [take] says what is wrong with it, or null where it is done. */
    private fun askLine(title: Int, hint: Int, text: String, yes: Int, take: (String) -> Int?) {
        closeMenu()
        val field = EditText(this).apply { this.hint = getString(hint); isSingleLine = true; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS; setText(text); setSelection(length()); setTextColor(skColor(SkRole.FIELD_TEXT)) }
        val wrong = skText(this, "", 14f, skColor(SkRole.DANGER)).apply { visibility = View.GONE }
        val dialog = DialogTheme.builder(this).setTitle(title)
            .setView(LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(skDp(24f), skDp(8f), skDp(24f), 0); addView(field, LinearLayout.LayoutParams(FILL, WRAP)); addView(wrong) })
            .setPositiveButton(yes, null).setNegativeButton(android.R.string.cancel, null).show()
        DialogTheme.theme(dialog)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val error = take(field.text.toString().trim())
            if (error == null) dialog.dismiss() else { wrong.setText(error); wrong.visibility = View.VISIBLE }
        }
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        field.requestFocus()
    }

    private fun newDirectory() = askLine(R.string.sk_fd_new_directory, R.string.sk_fd_directory_name, "", R.string.sk_fd_make) { clean ->
        val dir = File(at, clean)
        if (clean.isNotEmpty() && clean != "." && clean != ".." && '/' !in clean && runCatching { dir.mkdir() }.getOrDefault(false)) { enter(dir); null } else R.string.sk_fd_make_failed
    }

    private fun typePath() = askLine(R.string.sk_fd_go_path, R.string.sk_fd_path, at.path, R.string.sk_fd_go) { text ->
        val there = SkDisk.typed(text)
        val dir = there?.takeIf { it.isDirectory } ?: there?.takeIf { it.isFile }?.parentFile
        if (dir != null) { enter(dir); null } else R.string.sk_fd_no_path
    }

    // ---- the end

    private fun finishUp() {
        when (mode) {
            SkFiles.Mode.DIRECTORY -> answer(at, listOf(at))
            SkFiles.Mode.OPEN -> taken().map { File(at, it) }.let { answer(it.singleOrNull()?.parentFile ?: at, it) }
            SkFiles.Mode.SAVE -> {
                val file = File(at, written())
                when {
                    file.isDirectory -> Flash.show(this, R.string.sk_fd_name_taken)
                    // a file that is there is replaced only on a second word
                    file.exists() -> DialogTheme.builder(this).setTitle(R.string.sk_fd_replace_title).setMessage(getString(R.string.sk_fd_replace_one, file.name))
                        .setPositiveButton(R.string.sk_fd_replace) { _, _ -> answer(at, listOf(file)) }.setNegativeButton(android.R.string.cancel, null).showDestructive()
                    // like Android's picker, the file is there when the answer is given
                    runCatching { file.createNewFile() }.getOrDefault(false) -> answer(at, listOf(file))
                    else -> Flash.show(this, R.string.sk_fd_save_failed)
                }
            }
        }
    }

    private fun answer(dir: File, files: List<File>) {
        if (files.isEmpty()) return
        SkFiles.prefs(this).edit().putString(SkFiles.KEY_USED, (listOf(dir.path) + used.filter { it != dir.path }).take(12).joinToString("\n")).apply()
        val uris = files.map { Uri.fromFile(it) }
        // Named as our own, the answer does not leave the app: else "file://" addresses in it would throw.
        val data = Intent().setClass(this, SkFileActivity::class.java).setData(uris.first())
        if (uris.size > 1) data.clipData = ClipData.newRawUri(null, uris.first()).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
        setResult(Activity.RESULT_OK, data)
        finish()
    }
}
