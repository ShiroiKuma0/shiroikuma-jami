/*
 * 白い熊 fork (sk): the small pictures of the file dialog's tiles — a picture or a video as it looks, a
 * package by its icon. Made off the main thread, only for the tiles on the screen, and kept in memory
 * while the app runs.
 */
package cx.ring.sk

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ThumbnailUtils
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.util.Size
import android.widget.ImageView
import androidx.core.graphics.drawable.toBitmap
import java.io.File
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

object SkFilePictures {
    private const val EDGE = 360
    /** Counted in kilobytes: a large tile's picture takes about half a megabyte. */
    private val kept = object : LruCache<String, Bitmap>(32 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount / 1024
    }
    private val main = Handler(Looper.getMainLooper())
    private val workers = ThreadPoolExecutor(3, 3, 20, TimeUnit.SECONDS, LinkedBlockingDeque<Runnable>()).apply { allowCoreThreadTimeOut(true) }

    fun has(e: SkDisk.Entry): Boolean =
        !e.directory && (SkFoundKind.of(e.name, false).let { it == SkFoundKind.PICTURES || it == SkFoundKind.VIDEOS } || SkDisk.ending(e.name) == "apk")

    /** Calls [show] with the picture of [file]: at once where it is kept, else when it is made, if [view] still waits for it. */
    fun into(view: ImageView, file: File, e: SkDisk.Entry, show: (Bitmap) -> Unit) {
        val key = file.path
        view.tag = key
        kept[key + "|" + e.changed + "|" + e.size]?.let { show(it); return }
        val context = view.context.applicationContext
        workers.execute {
            if (view.tag != key) return@execute
            val made = make(context, file, e) ?: return@execute
            kept.put(key + "|" + e.changed + "|" + e.size, made)
            main.post { if (view.tag == key) show(made) }
        }
    }

    private fun make(context: Context, file: File, e: SkDisk.Entry): Bitmap? = try {
        when (SkFoundKind.of(e.name, false)) {
            SkFoundKind.PICTURES -> image(file)
            SkFoundKind.VIDEOS -> if (Build.VERSION.SDK_INT >= 29) ThumbnailUtils.createVideoThumbnail(file, Size(EDGE, EDGE), null) else null
            else -> context.packageManager.getPackageArchiveInfo(file.path, 0)?.applicationInfo
                ?.apply { sourceDir = file.path; publicSourceDir = file.path }?.loadIcon(context.packageManager)?.toBitmap(192, 192)
        }
    } catch (t: Throwable) {
        null   // no picture: the icon of the kind stays
    }

    private fun image(file: File): Bitmap? {
        if (Build.VERSION.SDK_INT >= 29) runCatching { ThumbnailUtils.createImageThumbnail(file, Size(EDGE, EDGE), null) }.getOrNull()?.let { return it }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        var by = 1
        while (bounds.outWidth / (by * 2) >= EDGE && bounds.outHeight / (by * 2) >= EDGE) by *= 2
        return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = by })
    }
}
