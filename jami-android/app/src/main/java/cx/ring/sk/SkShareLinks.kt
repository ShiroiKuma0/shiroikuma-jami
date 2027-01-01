/*
 * 白い熊 fork (sk): the direct targets of the share dialog — a place inside another app, such as one paired
 * device of 白い熊 魔法絨毯 — and the apps hidden from it. A port of 白い熊 記事's sk/SkShareLinks.java. The contract
 * between the 白い熊 apps is written down in 白い熊 書類管理's skui/SkShareDestination.kt: an app that answers
 * ACTION_PICK lets one of its destinations be chosen and gives back an opaque text, which goes with
 * every later share.
 */
package cx.ring.sk

import android.app.Activity
import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.text.TextUtils
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.edit
import cx.ring.R
import cx.ring.utils.ContentUri
import cx.ring.utils.Flash
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File

internal object SkShareLinks {
    // Both named in the manifest's queries.
    const val ACTION_PICK = "shiroikuma.action.PICK_SHARE_DESTINATION"
    const val ACTION_SEND_TO = "shiroikuma.action.SEND_TO_DESTINATION"
    const val EXTRA_DESTINATION = "shiroikuma.extra.SHARE_DESTINATION"
    const val EXTRA_LABEL = "shiroikuma.extra.SHARE_DESTINATION_LABEL"

    const val EXTRA_ICON = "shiroikuma.extra.SHARE_DESTINATION_ICON"
    const val EXTRA_PROTECTED = "shiroikuma.extra.SHARE_DESTINATION_PROTECTED"
    /** On the activity for ACTION_SEND_TO: it takes a text or a link as it is, without a file. */
    private const val TAKES_TEXT = "shiroikuma.share.TEXT"

    // In the preferences of SkFiles, which travel in the export.
    private const val LINKS = "share_links"
    private const val HIDDEN = "share_hidden"
    private const val ORDER = "share_order"
    private const val EDITS = "share_edits"

    /** [icon]: the picture that the destination came with, a PNG in Base64; empty without one. */
    class Link(val app: String, val destination: String, val name: String, val icon: String = "") { val key: String get() = "link:$app:$destination" }

    fun all(c: Context): List<Link> = runCatching {
        val a = JSONArray(SkFiles.prefs(c).getString(LINKS, "[]"))
        (0 until a.length()).map { a.getJSONObject(it) }.map { Link(it.getString("app"), it.getString("destination"), it.optString("name"), it.optString("icon")) }
    }.getOrDefault(emptyList())

    private fun SharedPreferences.Editor.putLinks(links: List<Link>) {
        putString(LINKS, JSONArray(links.map { JSONObject().put("app", it.app).put("destination", it.destination).put("name", it.name).put("icon", it.icon) }).toString())
    }

    /**
     * What was changed on a pill in its editor, of an app or a direct target alike: only what differs from the pill as it
     * is by itself. [icon] is a key of SkSharePill.GLYPHS, or ICON_APP or ICON_PICTURE with its [png] in Base64, which stays
     * when the app is removed or the picture deleted; the switches mean nothing without a [color].
     */
    class Edit(val name: String?, val icon: String?, val png: String?, val color: Int?, val colorsFrame: Boolean, val colorsText: Boolean) {
        val isChanged: Boolean get() = name != null || icon != null || color != null
    }

    const val ICON_APP = "app"
    const val ICON_PICTURE = "picture"

    /** The edits by the key of their pill. That of an app that is gone stays: it may come back. */
    fun edits(c: Context): Map<String, Edit> = runCatching {
        val all = JSONObject(SkFiles.prefs(c).getString(EDITS, "{}")!!)
        all.keys().asSequence().mapNotNull { key ->
            val e = all.optJSONObject(key) ?: return@mapNotNull null
            key to Edit(e.optString("name").ifEmpty { null }, e.optString("icon").ifEmpty { null }, e.optString("png").ifEmpty { null }, if (e.has("color")) e.optInt("color") else null, e.optBoolean("frame"), e.optBoolean("text"))
        }.toMap()
    }.getOrDefault(emptyMap())

    private fun SharedPreferences.Editor.putEdits(edits: Map<String, Edit>) {
        val all = JSONObject()
        for ((key, e) in edits) all.put(key, JSONObject().apply {
            e.name?.let { put("name", it) }
            e.icon?.let { put("icon", it) }
            e.png?.let { put("png", it) }
            e.color?.let { put("color", it) }
            if (e.colorsFrame) put("frame", true)
            if (e.colorsText) put("text", true)
        })
        putString(EDITS, all.toString())
    }

    fun setEdit(c: Context, key: String, edit: Edit?) = SkFiles.prefs(c).edit { putEdits(if (edit == null) edits(c) - key else edits(c) + (key to edit)) }

    /**
     * Adds a direct target in the first place, or, with [oldKey], puts it where that one stood. With another destination the
     * key is another one: its place and its edits go along, all in one write. False, and nothing written, when another
     * pill has the destination already.
     */
    fun save(c: Context, oldKey: String?, link: Link, edit: Edit?): Boolean {
        val key = link.key
        val links = all(c).toMutableList()
        if (key != oldKey && links.any { it.key == key }) return false
        val at = links.indexOfFirst { it.key == oldKey }
        if (at >= 0) links[at] = link else links += link
        val order = order(c)
        val newOrder = when (oldKey) { null -> listOf(key) + (order - key); key -> order; else -> (order - key).map { if (it == oldKey) key else it } }
        var edits = edits(c) - key
        if (oldKey != null) edits = edits - oldKey
        if (edit != null) edits = edits + (key to edit)
        SkFiles.prefs(c).edit { putLinks(links); putString(ORDER, JSONArray(newOrder).toString()); putEdits(edits) }
        return true
    }

    fun remove(c: Context, link: Link) = SkFiles.prefs(c).edit { putLinks(all(c).filter { it.key != link.key }); putEdits(edits(c) - link.key) }

    /** A direct target out of the answer of an app's own chooser; null when nothing was chosen. */
    fun picked(c: Context, app: String, data: Intent?): Link? {
        val destination = data?.getStringExtra(EXTRA_DESTINATION)?.ifEmpty { null } ?: return null
        return Link(app, destination, data.getStringExtra(EXTRA_LABEL)?.takeIf { it.isNotBlank() } ?: c.getString(R.string.sk_share_direct), icon(data.getByteArrayExtra(EXTRA_ICON)))
    }

    /** Opens the chooser of [app], with the [present] destination marked; [answer] gets its result when something was chosen. */
    fun pick(activity: Activity, app: String, present: String?, answer: (Link, Boolean) -> Unit) {
        val host = activity as? ComponentActivity ?: return
        var launcher: ActivityResultLauncher<Intent>? = null
        launcher = host.activityResultRegistry.register("sk_share_pick_" + System.nanoTime(), ActivityResultContracts.StartActivityForResult()) { result ->
            launcher?.unregister()
            val data = result.data
            if (result.resultCode == Activity.RESULT_OK) picked(activity, app, data)?.let { answer(it, data!!.getBooleanExtra(EXTRA_PROTECTED, false)) }
        }
        try {
            launcher.launch(Intent(ACTION_PICK).setPackage(app).apply {
                present?.let { putExtra(EXTRA_DESTINATION, it) }
                // our own picker is meant, not the test twin's or another's
                if (app == activity.packageName) setClass(activity, cx.ring.client.ShortcutPickerActivity::class.java)
            })
        } catch (e: RuntimeException) {
            launcher.unregister()
            Flash.show(activity, R.string.sk_share_gone)
        }
    }

    /** The picture of an answer, checked and encoded anew; empty where it is none or too large. */
    fun icon(png: ByteArray?): String {
        if (png == null || png.size > 128 * 1024) return ""
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(png, 0, png.size, size)
        if (size.outMimeType != "image/png" || size.outWidth !in 1..96 || size.outHeight !in 1..96) return ""
        val bitmap = BitmapFactory.decodeByteArray(png, 0, png.size) ?: return ""
        return encoded(bitmap)
    }

    fun encoded(bitmap: Bitmap): String = Base64.encodeToString(ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray(), Base64.NO_WRAP)

    fun picture(c: Context, link: Link): Drawable? = decoded(c, link.icon)

    fun decoded(c: Context, png: String?): Drawable? = if (png.isNullOrEmpty()) null else runCatching {
        Base64.decode(png, Base64.NO_WRAP).let { BitmapFactory.decodeByteArray(it, 0, it.size) }?.let { BitmapDrawable(c.resources, it) }
    }.getOrNull()

    private fun strings(c: Context, key: String): List<String> = runCatching { JSONArray(SkFiles.prefs(c).getString(key, "[]")).let { a -> (0 until a.length()).map { a.getString(it) } } }.getOrDefault(emptyList())

    fun hidden(c: Context): List<String> = strings(c, HIDDEN)
    fun hide(c: Context, component: String, on: Boolean) = SkFiles.prefs(c).edit { putString(HIDDEN, JSONArray(hidden(c) - component + if (on) listOf(component) else emptyList()).toString()) }

    fun order(c: Context): List<String> = strings(c, ORDER)
    fun storeOrder(c: Context, order: List<String>) = SkFiles.prefs(c).edit { if (order.isEmpty()) remove(ORDER) else putString(ORDER, JSONArray(order).toString()) }

    /** The apps that have places of their own to offer: package and name. */
    fun offering(c: Context): Map<String, String> = c.packageManager.let { pm ->
        pm.queryIntentActivities(Intent(ACTION_PICK), PackageManager.MATCH_DEFAULT_ONLY)
            .filter { it.activityInfo.exported && it.activityInfo.packageName != c.packageName }
            .associate { it.activityInfo.packageName to it.activityInfo.applicationInfo.loadLabel(pm).toString() }
    }

    /** The intent that sends files to the target at once; null when the app is gone. */
    fun sending(c: Context, link: Link, files: List<Uri>, type: String): Intent? {
        // First the app's own small dialog over our screen, else its ordinary share.
        for (action in listOf(ACTION_SEND_TO, if (files.size > 1) Intent.ACTION_SEND_MULTIPLE else Intent.ACTION_SEND)) {
            val intent = Intent(action).setPackage(link.app).setType(type)
            val to = c.packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY).firstOrNull { it.activityInfo.exported } ?: continue
            intent.component = ComponentName(to.activityInfo.packageName, to.activityInfo.name)
            intent.putExtra(EXTRA_DESTINATION, link.destination)
            if (files.size > 1) intent.putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(files)) else intent.putExtra(Intent.EXTRA_STREAM, files[0])
            // The system fills the clip data for its own send actions only, and the right to read goes by the clip data.
            intent.clipData = ClipData.newRawUri("", files[0]).apply { files.drop(1).forEach { addItem(ClipData.Item(it)) } }
            return intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return null
    }

    /** The intent that sends a text or link as it is; null where the target takes files only. */
    fun saying(c: Context, link: Link, text: String, title: String?): Intent? {
        val intent = Intent(ACTION_SEND_TO).setPackage(link.app).setType("text/plain")
        val to = c.packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY or PackageManager.GET_META_DATA)
            .firstOrNull { it.activityInfo.exported && it.activityInfo.metaData?.getBoolean(TAKES_TEXT) == true } ?: return null
        return intent.setComponent(ComponentName(to.activityInfo.packageName, to.activityInfo.name))
            .putExtra(EXTRA_DESTINATION, link.destination).putExtra(Intent.EXTRA_TEXT, text).putExtra(Intent.EXTRA_SUBJECT, title)
    }

    /** Such a target takes files: an address becomes a small page that leads to it, other text a text file. */
    fun textFile(c: Context, title: String?, text: String): Uri {
        val t = text.trim()
        val address = Regex("(?i)https?://\\S+").matches(t)
        val name = (title?.trim()?.ifEmpty { null } ?: if (address) Uri.parse(t).host ?: "link" else c.getString(R.string.sk_share_text_name))
            .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), " ").trim().trimStart('.').take(60).ifEmpty { "text" }
        val content = if (!address) text else {
            val url = TextUtils.htmlEncode(t); val head = TextUtils.htmlEncode(title ?: t)
            "<!DOCTYPE html>\n<html><head><meta charset=\"utf-8\"><title>$head</title><meta http-equiv=\"refresh\" content=\"0;url=$url\"></head>\n" +
                "<body><p>$head</p><p><a href=\"$url\">$url</a></p></body></html>\n"
        }
        // in the part of the cache that the file provider serves; what was sent on earlier days is cleared away
        val root = File(c.cacheDir, "tmp/share")
        root.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 24 * 3600 * 1000L }?.forEach { it.deleteRecursively() }
        val dir = File(root, System.currentTimeMillis().toString()).apply { mkdirs() }
        val file = File(dir, name + if (address) ".html" else ".txt")
        file.writeText(content)
        return ContentUri.getUriForFile(c, file)
    }
}
