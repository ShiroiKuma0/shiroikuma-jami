/*
 * 白い熊 fork (sk): the disk side of the file dialog — what lies in a directory, in which order, the
 * storages of the phone, a path as it was typed. Taken over from 白い熊 走査 (sk/SkFiles.kt).
 */
package cx.ring.sk

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import cx.ring.R
import java.io.File
import java.text.Collator
import java.util.Locale

object SkDisk {
    private const val PROVIDER = "com.android.externalstorage.documents"

    private fun primary(): String = Environment.getExternalStorageDirectory().path

    /** The path behind a document's id — "primary:tmp", "1A2B-3C4D:Books" —; null where the id is of another kind. */
    private fun pathOf(id: String): String? {
        val volume = id.substringBefore(':', "")
        val rest = id.substringAfter(':', "").trim('/')
        if (rest.split('/').any { it == ".." }) return null
        val root = when {
            volume == "primary" -> primary()
            Regex("[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}").matches(volume) -> "/storage/$volume"
            else -> return null
        }
        return if (rest.isEmpty()) root else "$root/$rest"
    }

    /** The path of an address, "file://…" or one that Android's picker gave; null where it has none. */
    fun path(at: Uri?): File? = runCatching {
        when {
            at == null -> null
            at.scheme == "file" -> at.path?.let { File(it) }
            at.authority != PROVIDER -> null
            else -> pathOf(if (DocumentsContract.isTreeUri(at)) DocumentsContract.getTreeDocumentId(at) else DocumentsContract.getDocumentId(at))?.let { File(it) }
        }
    }.getOrNull()

    /** What lies in a directory; [path] leads to it from the open one, where a search found it further down. */
    class Entry(val name: String, val directory: Boolean, val path: String, read: () -> Pair<Long, Long>) {
        constructor(name: String, directory: Boolean, size: Long, changed: Long) : this(name, directory, name, { size to changed })
        // asked of the disk only when it is needed: a search may find a hundred thousand names
        private val facts by lazy(read)
        val size: Long get() = facts.first
        val changed: Long get() = facts.second
    }

    enum class Order(val label: Int, val icon: Int) {
        NAME(R.string.sk_fd_sort_name, R.drawable.sk_ic_order_name),
        DATE(R.string.sk_fd_sort_date, R.drawable.sk_ic_order_newest),
        SIZE(R.string.sk_fd_sort_size, R.drawable.sk_ic_order_size),
        KIND(R.string.sk_fd_sort_kind, R.drawable.sk_ic_order_kind),
    }

    /** How the list looks. The names are stored: never rename. */
    enum class Look(val label: Int, val icon: Int) {
        COLUMNS(R.string.sk_fd_look_columns, R.drawable.sk_ic_look_columns),
        LIST(R.string.sk_fd_look_list, R.drawable.sk_ic_look_list),
        COMPACT(R.string.sk_fd_look_compact, R.drawable.sk_ic_look_compact),
        TILES(R.string.sk_fd_look_tiles, R.drawable.sk_ic_look_tiles),
        LARGE(R.string.sk_fd_look_large, R.drawable.sk_ic_look_large_tiles),
    }

    /** What a name ends in, in small letters: "jpg"; empty where it ends in nothing. */
    fun ending(name: String): String = name.substringAfterLast('.', "").lowercase(Locale.ROOT)

    /** A size in the unit that keeps it short: "1.15 MB". */
    fun size(bytes: Long): String {
        if (bytes < 1024) return "${bytes.coerceAtLeast(0)} B"
        var value = bytes / 1024.0
        var unit = 0
        while (value >= 1024 && unit < 3) { value /= 1024; unit++ }
        return String.format(Locale.ROOT, "%.2f %s", value, arrayOf("KB", "MB", "GB", "TB")[unit])
    }

    /** A path as it was typed or pasted, made plain; null where it is none. "/sdcard" is the phone's own storage. */
    fun typed(text: String): File? {
        val path = text.trim().removePrefix("file://")
        if (!path.startsWith("/")) return null
        val plain = File(path).normalize().path
        val own = listOf("/sdcard", "/storage/self/primary").firstOrNull { plain == it || plain.startsWith("$it/") } ?: return File(plain)
        return File(primary() + plain.removePrefix(own))
    }

    /** What lies in [dir]; null where it cannot be read. */
    fun list(dir: File): List<Entry>? = dir.listFiles()?.map { f ->
        val d = f.isDirectory
        Entry(f.name, d, if (d) 0 else f.length(), f.lastModified())
    }

    /** The directories first; by name from A on, by date and size from the newest and the largest on. */
    fun sorted(all: List<Entry>, order: Order): List<Entry> {
        val names = Collator.getInstance()
        val keys = all.associateWith { names.getCollationKey(it.name) }
        val byName = Comparator<Entry> { a, b -> keys.getValue(a).compareTo(keys.getValue(b)).let { if (it != 0) it else a.name.compareTo(b.name) } }
        val within = when (order) {
            Order.NAME -> byName
            Order.DATE -> compareByDescending<Entry> { it.changed }.then(byName)
            Order.SIZE -> compareByDescending<Entry> { it.size }.then(byName)
            Order.KIND -> compareBy<Entry> { if (it.directory) "" else ending(it.name) }.then(byName)
        }
        return all.sortedWith(compareByDescending<Entry> { it.directory }.then(within))
    }

    /** One storage of the phone: its own, a card, a stick. */
    class Volume(val root: File, val label: String) {
        fun holds(f: File) = f == root || f.path.startsWith(root.path + "/")
    }

    fun volumes(context: Context): List<Volume> {
        val own = Environment.getExternalStorageDirectory()
        val name = context.getString(R.string.sk_fd_internal)
        if (Build.VERSION.SDK_INT < 30) return listOf(Volume(own, name))
        val found = context.getSystemService(StorageManager::class.java)?.storageVolumes.orEmpty()
            .filter { it.state == Environment.MEDIA_MOUNTED || it.state == Environment.MEDIA_MOUNTED_READ_ONLY }
            .mapNotNull { v -> v.directory?.let { Volume(it, if (v.isPrimary) name else v.getDescription(context) ?: it.name) } }
        return found.ifEmpty { listOf(Volume(own, name)) }
    }

    /** The nearest directory from [at] upwards that is there, within the [volumes]; the phone's own storage otherwise. */
    fun nearest(at: File?, volumes: List<Volume>): File {
        var d = at
        while (d != null) {
            val here: File = d
            if (volumes.none { it.holds(here) }) break
            if (here.isDirectory) return here
            d = here.parentFile
        }
        return volumes.first().root
    }
}
