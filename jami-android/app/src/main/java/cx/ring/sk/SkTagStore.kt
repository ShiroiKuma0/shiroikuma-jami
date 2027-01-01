/*
 * 白い熊 fork (sk): the tag list — an Org file that all of 白い熊's apps share (SkTagList reads it); its
 * path is a setting of the UI page. This app only reads it. Without it the search of the file dialog
 * works, but other words do not find a tag.
 */
package cx.ring.sk

import android.content.Context
import java.io.File

object SkTagStore {
    private const val PATH = "tag_list_path"
    private var kept: List<SkTag> = emptyList()
    private var keptOf = ""

    fun path(c: Context): String = SkFiles.prefs(c).getString(PATH, "").orEmpty()

    fun store(c: Context, to: String) { SkFiles.prefs(c).edit().putString(PATH, to).apply() }

    /** The tags of the list, read again when the file has changed; empty without one. Not for the main thread. */
    @Synchronized
    fun tags(c: Context): List<SkTag> {
        val path = path(c).ifEmpty { return emptyList() }
        val file = File(path)
        val state = "$path|${file.length()}|${file.lastModified()}"
        if (state != keptOf) {
            kept = runCatching { SkTagList.parse(file.readText()) }.getOrDefault(emptyList())
            keptOf = state
        }
        return kept
    }
}
