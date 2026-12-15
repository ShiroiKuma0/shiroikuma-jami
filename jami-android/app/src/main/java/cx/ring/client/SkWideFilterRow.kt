/*
 *  shiroikuma.jami fork — the conversation filter pills across the whole screen (SK-WIDEFILTERS).
 *
 *  白い熊, 2026-12-15: “make the pill row span the full width of screen, extending into the conversation
 *  part on the right” (variant 3.1 of that day's picture). When both panes are shown, the pill row of the
 *  conversation list is lifted out of the list's pane into a host that spans the window, at the same height
 *  it had in the pane. The list keeps an empty view of the row's height in its place; the conversation
 *  leaves a gap of the same band under its header (`sk_filter_spacer` in frag_conversation.xml), so that
 *  no message lies under the pills. With one pane, or when the right pane shows anything but a
 *  conversation, the row goes back where it came from.
 *
 *  The row is the same view object throughout, so ConversationFilterChips and every binding reference
 *  keep working. While it is lifted, the list's header no longer scrolls away: a row that stays at the top
 *  over the conversation cannot follow a header that leaves.
 *
 *  Later the same day (build +013): the row is lifted on the welcome screen too; the conversation's search
 *  bar (SkConvSearch) takes the free width right of the pills; and the conversation's header grows down to
 *  the band, so that its avatar can take the full height.
 */
package cx.ring.client

import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.LinearLayout
import androidx.core.view.isVisible
import androidx.fragment.app.FragmentActivity
import com.google.android.material.appbar.AppBarLayout
import cx.ring.R
import cx.ring.fragments.ConversationFragment
import cx.ring.fragments.SkConvSearch
import cx.ring.fragments.WelcomeJamiFragment
import cx.ring.views.twopane.TwoPaneLayout

class SkWideFilterRow(
    private val activity: FragmentActivity,
    private val root: ViewGroup,
    private val panel: TwoPaneLayout,
    private val host: LinearLayout,
) : ViewTreeObserver.OnGlobalLayoutListener {

    private var row: View? = null
    private var placeholder: View? = null
    private var barContainer: View? = null
    private var savedScrollFlags = 0
    private var spacer: View? = null
    private var search: SkConvSearch? = null
    private var searchParent: ViewGroup? = null
    private var searchIndex = 0
    private var searchLp: ViewGroup.LayoutParams? = null
    private var toolbar: View? = null
    private var savedToolbarMin = 0
    private val tmp = IntArray(2)
    private val tmpRoot = IntArray(2)
    private val dp = root.resources.displayMetrics.density
    private var lastError: String? = null

    fun attach() = root.viewTreeObserver.addOnGlobalLayoutListener(this)

    fun detach() {
        root.viewTreeObserver.removeOnGlobalLayoutListener(this)
        putBack()
    }

    override fun onGlobalLayout() {
        try {
            update()
        } catch (e: Exception) {
            // ERROR level: EMUI keeps no lower level of an app's own lines. Once per kind of failure.
            val what = e.javaClass.name + e.message
            if (what != lastError) { lastError = what; android.util.Log.e("SkWideFilterRow", "update", e) }
        }
    }

    private fun homeView(): View? = activity.supportFragmentManager.findFragmentById(R.id.home_fragment)?.view

    private fun conversation(): ConversationFragment? =
        (activity.supportFragmentManager.findFragmentById(R.id.conversation) as? ConversationFragment)
            ?.takeIf { it.view?.findViewById<View>(R.id.sk_filter_spacer) != null }

    private fun welcomeShown(): Boolean =
        activity.supportFragmentManager.findFragmentById(R.id.conversation).let { it is WelcomeJamiFragment && it.view != null }

    private fun update() {
        val home = homeView()
        // A recreated list (new view) brings a new row: the lifted one belongs to a view that is gone.
        if (row != null && (home == null || placeholder?.let { home.findViewById<View>(it.id) } == null)) dropLifted()
        val searchOpen = (home?.findViewById<View>(R.id.search_view) as? com.google.android.material.search.SearchView)?.isShowing == true
        val conv = conversation()
        val wanted = home != null && !panel.isSlideable && !searchOpen && (conv != null || welcomeShown())
        if (wanted && row == null) lift(home!!)
        if (!wanted && row != null) putBack()
        val wantedSearch = if (row != null) conv?.skSearchBar() else null
        if (wantedSearch !== search) {
            putBackSearch()
            wantedSearch?.let { liftSearch(it) }
        }
        val tb = if (row != null) conv?.view?.findViewById<View>(R.id.toolbar) else null
        if (tb !== toolbar) {
            restoreToolbar()
            tb?.let { toolbar = it; savedToolbarMin = it.minimumHeight }
        }
        if (row != null) position()
        else setSpacer(conv?.view?.findViewById(R.id.sk_filter_spacer), 0)
    }

    private fun lift(home: View) {
        val r = home.findViewById<View>(R.id.conversation_filter_bar) ?: return
        val parent = r.parent as? LinearLayout ?: return
        val index = parent.indexOfChild(r)
        val lp = r.layoutParams as LinearLayout.LayoutParams
        val ph = View(activity).apply { id = R.id.sk_filter_placeholder }
        parent.removeViewAt(index)
        parent.addView(ph, index, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, r.height).apply {
            topMargin = lp.topMargin; bottomMargin = lp.bottomMargin
        })
        host.addView(r, 0, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        host.isVisible = true
        barContainer = home.findViewById<View>(R.id.app_bar_container)?.also { c ->
            (c.layoutParams as? AppBarLayout.LayoutParams)?.let { p -> savedScrollFlags = p.scrollFlags; p.scrollFlags = 0; c.layoutParams = p }
        }
        home.findViewById<AppBarLayout>(R.id.app_bar)?.setExpanded(true, false)
        row = r; placeholder = ph
    }

    private fun putBack() {
        putBackSearch()
        restoreToolbar()
        val r = row ?: return
        val ph = placeholder
        host.removeView(r)
        host.isVisible = false
        val parent = ph?.parent as? LinearLayout
        if (ph != null && parent != null) {
            val index = parent.indexOfChild(ph)
            parent.removeViewAt(index)
            parent.addView(r, index)
        }
        restoreScrollFlags()
        setSpacer(spacer, 0)
        row = null; placeholder = null; spacer = null
    }

    /** The list's view went away with the row in our host: forget it, nothing to put back. */
    private fun dropLifted() {
        putBackSearch()
        restoreToolbar()
        row?.let { host.removeView(it) }
        host.isVisible = false
        setSpacer(spacer, 0)
        row = null; placeholder = null; barContainer = null; spacer = null
    }

    /** The conversation's search bar goes right of the pills and stays visible there. */
    private fun liftSearch(s: SkConvSearch) {
        val bar = s.bar
        (bar.parent as? ViewGroup)?.let { parent ->
            searchParent = parent; searchIndex = parent.indexOfChild(bar); searchLp = bar.layoutParams
            parent.removeView(bar)
            // The conversation's app bar animates its layout changes: a removed child stays its parent's
            // “disappearing” child until the animation ends, and adding it elsewhere throws (cost +013).
            parent.endViewTransition(bar)
        }
        if (bar.parent != null) { android.util.Log.e("SkWideFilterRow", "search bar still has a parent"); return }
        val old = searchLp as? ViewGroup.MarginLayoutParams
        host.addView(bar, LinearLayout.LayoutParams(0, (40 * dp).toInt(), 1f).apply {
            marginStart = (4 * dp).toInt(); marginEnd = (12 * dp).toInt()
            topMargin = old?.topMargin ?: 0; bottomMargin = old?.bottomMargin ?: 0
        })
        search = s
        s.inBand = true
        row?.let { r -> r.layoutParams = (r.layoutParams as LinearLayout.LayoutParams).apply { width = LinearLayout.LayoutParams.WRAP_CONTENT } }
    }

    private fun putBackSearch() {
        val s = search ?: return
        val bar = s.bar
        if (bar.parent === host) host.removeView(bar)
        searchParent?.let { p ->
            if (bar.parent == null) p.addView(bar, searchIndex.coerceIn(0, p.childCount), searchLp ?: bar.layoutParams)
        }
        s.inBand = false
        search = null; searchParent = null; searchLp = null
        row?.let { r -> r.layoutParams = (r.layoutParams as LinearLayout.LayoutParams).apply { width = LinearLayout.LayoutParams.MATCH_PARENT } }
    }

    private fun restoreToolbar() {
        toolbar?.let { if (it.minimumHeight != savedToolbarMin) it.minimumHeight = savedToolbarMin }
        toolbar = null
    }

    private fun restoreScrollFlags() {
        barContainer?.let { c ->
            (c.layoutParams as? AppBarLayout.LayoutParams)?.let { p -> p.scrollFlags = savedScrollFlags; c.layoutParams = p }
        }
        barContainer = null
    }

    private fun position() {
        val r = row ?: return
        val ph = placeholder ?: return
        root.getLocationInWindow(tmpRoot)
        // The placeholder follows the row's own visibility (HomeFragment hides and shows the row).
        val h = if (r.visibility == View.GONE) 0 else r.height
        if (ph.layoutParams.height != h) ph.layoutParams = ph.layoutParams.apply { height = h }
        ph.getLocationInWindow(tmp)
        val top = (tmp[1] - tmpRoot[1]).toFloat()
        if (host.translationY != top) host.translationY = top
        // Beside the search bar the pills take their natural width, leaving the bar at least 280 dp.
        if (search != null && host.width > 0) {
            val natural = ((r as? ViewGroup)?.getChildAt(0)?.measuredWidth ?: 0) + r.paddingLeft + r.paddingRight
            val w = natural.coerceAtMost(host.width - (300 * dp).toInt()).coerceAtLeast(0)
            val lp = r.layoutParams as LinearLayout.LayoutParams
            if (natural > 0 && lp.width != w) r.layoutParams = lp.apply { width = w }
        }
        // The conversation's header reaches down to the band.
        toolbar?.let { tb ->
            tb.getLocationInWindow(tmp)
            val want = (top.toInt() - (tmp[1] - tmpRoot[1])).coerceAtLeast(savedToolbarMin)
            if (tb.minimumHeight != want) tb.minimumHeight = want
        }
        val sp = conversation()?.view?.findViewById<View>(R.id.sk_filter_spacer)
        if (sp !== spacer) { setSpacer(spacer, 0); spacer = sp }
        sp ?: return
        sp.getLocationInWindow(tmp)
        val spacerTop = tmp[1] - tmpRoot[1]
        val bandBottom = top.toInt() + h
        setSpacer(sp, (bandBottom - spacerTop).coerceAtLeast(0))
    }

    private fun setSpacer(sp: View?, h: Int) {
        sp ?: return
        if (sp.layoutParams.height != h) sp.layoutParams = sp.layoutParams.apply { height = h }
    }
}
