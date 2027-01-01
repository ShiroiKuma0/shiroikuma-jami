/*
 * 白い熊 fork (sk): how a pill of the share dialog looks — what it is by itself and what was changed on it in
 * its editor (SkShareLinks.Edit), put together. The dialog, its menus and the editor's preview all draw
 * from here. A port of 白い熊 書類管理's skui/SkSharePill.kt.
 *
 * A colour changes the glyph only, unless the frame and the text were switched on too. An app's own icon
 * and the picture that a destination came with are never tinted. The small icon of the app at the lower
 * right says where the item goes, wherever the pill shows something else than the app's own icon.
 */
package cx.ring.sk

import android.content.ComponentName
import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import cx.ring.R

/** An app, by its [component], or a direct target, by its [link]; [name] is the original one. */
internal class SkSharePill(val name: String, val app: Drawable?, val component: ComponentName? = null, val link: SkShareLinks.Link? = null) {
    val key: String get() = link?.key ?: component!!.flattenToString()

    fun shownName(edit: SkShareLinks.Edit?): String = edit?.name ?: name

    /** A drawable has one set of bounds, and the same icon stands in several places. */
    fun appIcon(): Drawable? = app?.let { it.constantState?.newDrawable()?.mutate() ?: it }

    /** The icon without any change: the picture of the destination, else the app's icon. */
    fun ownIcon(c: Context): Drawable = link?.let { SkShareLinks.picture(c, it) } ?: appIcon() ?: glyph(c, "send", null)

    fun icon(c: Context, edit: SkShareLinks.Edit?): Drawable {
        val taken = edit?.png?.let { SkShareLinks.decoded(c, it) }
        // the icon of an app or a picture that cannot be read any more counts as none
        val key = edit?.icon?.takeIf { taken != null || edit.png == null }
        val base = taken ?: if (key != null) glyph(c, key, edit.color) else ownIcon(c)
        val badge = appIcon()
        // Nothing to add where the icon is the app's own already.
        return if (badge != null && (key != null || link?.let { SkShareLinks.picture(c, it) } != null)) SkBadgedIcon(base, badge, skColor(SkRole.DIALOG_GROUND)) else base
    }

    fun frameColor(edit: SkShareLinks.Edit?): Int = edit?.color?.takeIf { edit.colorsFrame } ?: skColor(SkRole.MENU_ROW_FRAME)
    fun textColor(edit: SkShareLinks.Edit?): Int = edit?.color?.takeIf { edit.colorsText } ?: skColor(SkRole.MENU_LABEL)

    companion object {
        /** The glyphs to choose from; the keys are the same in every 白い熊 app and stay as they are. */
        val GLYPHS: List<Pair<String, Int>> = listOf(
            "folder" to R.drawable.sk_ic_q_directory,
            "move" to R.drawable.sk_ic_q_move,
            "send" to R.drawable.sk_ic_q_send,
            "terminal" to R.drawable.sk_ic_q_terminal,
            "movie" to R.drawable.sk_ic_q_movie,
            "video" to R.drawable.sk_ic_q_video,
            "image" to R.drawable.sk_ic_q_image,
            "camera" to R.drawable.sk_ic_q_camera,
            "audio" to R.drawable.sk_ic_q_audio,
            "book" to R.drawable.sk_ic_q_book,
            "document" to R.drawable.sk_ic_q_document,
            "archive" to R.drawable.sk_ic_archive,
            "android" to R.drawable.sk_ic_q_android,
            "download" to R.drawable.sk_ic_q_download,
            "cloud" to R.drawable.sk_ic_q_cloud,
            "computer" to R.drawable.sk_ic_q_computer,
            "sd" to R.drawable.sk_ic_q_sd,
            "lock" to R.drawable.sk_ic_q_lock,
            "home" to R.drawable.sk_ic_q_home,
            "work" to R.drawable.sk_ic_q_work,
            "star" to R.drawable.sk_ic_q_star,
            "heart" to R.drawable.sk_ic_q_heart,
            "bookmark" to R.drawable.sk_ic_bookmark,
            "person" to R.drawable.sk_ic_q_person,
            "bolt" to R.drawable.sk_ic_q_bolt,
        )

        /** The colour of a glyph with "Own colours". */
        val glyphColor: Int get() = skColor(SkRole.MENU_LABEL)

        fun glyph(c: Context, key: String, color: Int?): Drawable = skIcon(c, GLYPHS.firstOrNull { it.first == key }?.second ?: R.drawable.sk_ic_q_send, color ?: glyphColor)
    }
}

/** An icon with the small icon of an app at its lower right, on a disc of the [ground]. */
private class SkBadgedIcon(private val base: Drawable, private val app: Drawable, ground: Int) : Drawable() {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ground }

    override fun draw(canvas: Canvas) {
        val b = bounds
        val size = minOf(b.width(), b.height())
        if (size <= 0) return
        // The icon a little smaller than the bounds, so that the small one can stand out of it.
        val icon = Math.round(size * 0.86f)
        base.setBounds(b.left, b.top, b.left + icon, b.top + icon)
        base.draw(canvas)
        val disc = size * 0.54f
        val left = b.left + size - disc
        val top = b.top + size - disc
        canvas.drawCircle(left + disc / 2, top + disc / 2, disc / 2, fill)
        val inset = disc * 0.08f
        app.setBounds(Math.round(left + inset), Math.round(top + inset), Math.round(left + disc - inset), Math.round(top + disc - inset))
        app.draw(canvas)
    }

    override fun setAlpha(alpha: Int) { base.alpha = alpha; app.alpha = alpha; fill.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
