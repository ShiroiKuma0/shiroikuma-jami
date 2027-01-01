/*
 * 白い熊 fork (sk): the filters of the file dialog's search, for the filter head (SkFilterHead) — what was
 * found, counted: the kinds of file as the exclusive states (the bar and the first line), then one
 * line each for codes, years and tags. A port of 白い熊 書類管理's skui/SkSearchFilters.kt.
 *
 * A chip that is on or pinned is always there, also when nothing carries it now — else it could not
 * be switched off.
 */
package cx.ring.sk

import android.content.Context
import cx.ring.R

object SkSearchFilters {
    /** The key in SkFilterPrefs. Stored: never rename. */
    const val SCREEN = "files"
    const val UNTAGGED = "untagged"
    private const val TAG = "tag:"
    private const val CHIPS_MOST = 80

    fun tagOf(chip: String): String = chip.removePrefix(TAG)

    fun model(c: Context, found: SkFound, spec: SkSearchSpec): SkFilterModel {
        val model = SkFilterModel()
        val pins = SkFilterPrefs.pins(SCREEN)
        fun pinned(group: String): List<String> = (group + SkFilterPrefs.PIN_SEPARATOR).let { p -> pins.filter { it.startsWith(p) }.map { it.removePrefix(p) } }
        model.found = found.count
        model.total = found.total
        model.isCounting = !found.done
        model.stateLabel = c.getString(R.string.sk_fd_search_group_kind)
        model.stateIcon = R.drawable.sk_ic_layers
        model.allColor = skColor(SkRole.FOUND_KINDS)
        model.chosenState = spec.kind?.name
        val pinnedKinds = pinned(SkFilterHead.GROUP_STATE)
        for (kind in SkFoundKind.entries) {
            val count = found.kinds[kind] ?: 0
            if (count > 0 || kind == spec.kind || kind.name in pinnedKinds) look(kind).let { (label, icon, role) -> model.states += SkFilterModel.State(kind.name, c.getString(label), icon, skColor(role), count) }
        }
        fun group(id: String, label: Int, icon: Int, role: SkRole, counted: List<Pair<String, Int>>, untagged: Boolean = false, mine: (String) -> Boolean) {
            val ink = skColor(role)
            val group = SkFilterModel.Group(id, c.getString(label), icon, ink)
            val here = pinned(id)
            if (untagged && (found.tags.untagged > 0 || spec.untagged || UNTAGGED in here)) group.chips += SkFilterModel.Chip(UNTAGGED, c.getString(R.string.sk_fd_search_untagged), icon, ink).apply {
                count = found.tags.untagged; on = spec.untagged; movable = false; help = c.getString(R.string.sk_filter_untagged_help)
            }
            val counts = counted.toMap()
            val tags = LinkedHashSet<String>()
            tags += counted.take(CHIPS_MOST).map { it.first }
            tags += spec.tags.filter(mine)
            tags += here.filter { it.startsWith(TAG) }.map { tagOf(it) }
            // what was found, the most used first: the order is not 白い熊's to set
            for (tag in tags) group.chips += SkFilterModel.Chip(TAG + tag, tag, icon, ink).apply {
                count = counts[tag] ?: 0; on = tag in spec.tags; movable = false; help = c.getString(R.string.sk_filter_tag_help, tag)
            }
            if (group.chips.isNotEmpty()) model.groups += group
        }
        group("codes", R.string.sk_fd_search_group_codes, R.drawable.sk_ic_bookmark, SkRole.FOUND_CODES, found.tags.codes) { SkTags.isCode(it) }
        group("years", R.string.sk_fd_search_group_years, R.drawable.sk_ic_search_year, SkRole.FOUND_YEARS, found.tags.years) { !SkTags.isCode(it) && SkTags.isYear(it) }
        group("tags", R.string.sk_fd_search_group_tags, R.drawable.sk_ic_search_tag, SkRole.SEARCH_TAGS, found.tags.words, true) { !SkTags.isCode(it) && !SkTags.isYear(it) }
        return model
    }

    private fun look(kind: SkFoundKind): Triple<Int, Int, SkRole> = when (kind) {
        SkFoundKind.DIRECTORIES -> Triple(R.string.sk_fd_search_kind_directories, R.drawable.sk_ic_directory, SkRole.FOUND_DIRECTORIES)
        SkFoundKind.PICTURES -> Triple(R.string.sk_fd_search_kind_pictures, R.drawable.sk_ic_f_image, SkRole.FOUND_PICTURES)
        SkFoundKind.VIDEOS -> Triple(R.string.sk_fd_search_kind_videos, R.drawable.sk_ic_f_video, SkRole.FOUND_VIDEOS)
        SkFoundKind.AUDIO -> Triple(R.string.sk_fd_search_kind_audio, R.drawable.sk_ic_f_audio, SkRole.FOUND_AUDIO)
        SkFoundKind.DOCUMENTS -> Triple(R.string.sk_fd_search_kind_documents, R.drawable.sk_ic_f_document, SkRole.FOUND_DOCUMENTS)
        SkFoundKind.ARCHIVES -> Triple(R.string.sk_fd_search_kind_archives, R.drawable.sk_ic_archive, SkRole.FOUND_ARCHIVES)
        SkFoundKind.APPS -> Triple(R.string.sk_fd_search_kind_apps, R.drawable.sk_ic_q_android, SkRole.FOUND_APPS)
        SkFoundKind.OTHER -> Triple(R.string.sk_fd_search_kind_other, R.drawable.sk_ic_f_file, SkRole.FOUND_OTHER)
    }
}
