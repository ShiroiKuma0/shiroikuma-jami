/*
 * 白い熊 fork (sk): how the app asks for a file or a directory — the way to the house's one file dialog
 * (SkFileActivity; the black-yellow skill, "File dialog — one for every disk operation").
 *
 * A place that used to open Android's picker keeps its intent and its result handling: [SkFiles.own]
 * turns ACTION_OPEN_DOCUMENT, ACTION_GET_CONTENT, ACTION_CREATE_DOCUMENT or ACTION_OPEN_DOCUMENT_TREE
 * into the same question put to our dialog, which answers in the same form, but with "file://"
 * addresses. Without the access to all files the intent comes back as it was, so Android's picker
 * answers and the action never fails. The contracts below do the same for upstream's launchers.
 */
package cx.ring.sk

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import cx.ring.client.HomeActivity
import cx.ring.utils.SettingsExport
import java.io.File

object SkFiles {
    /** What the dialogs for files and for sharing remember; exported with the app's settings, without [LOCAL_KEYS]. */
    const val PREFS = "shiroikuma_files"
    const val KEY_USED = "files_used"
    /** Only true of this phone. */
    val LOCAL_KEYS = setOf(KEY_USED)

    internal const val EXTRA_MODE = "sk.mode"
    internal const val EXTRA_WHAT = "sk.what"
    internal const val EXTRA_START = "sk.start"
    internal const val EXTRA_ENDINGS = "sk.endings"

    enum class Mode { SAVE, OPEN, DIRECTORY }

    fun prefs(c: Context): SharedPreferences = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Whether the app's own dialog can be shown: it needs the access to all files. */
    fun available(): Boolean = SettingsExport.hasAllFilesAccess()

    /**
     * [asked], put to our own dialog. [what] stands under its title: what is saved, or which files are
     * asked for. [endings] narrow the files that can be taken; without them the types of [asked] do.
     */
    fun own(c: Context, asked: Intent, @StringRes what: Int, endings: List<String>? = null, start: File? = null): Intent {
        if (!available()) return asked
        val mode = when (asked.action) {
            Intent.ACTION_CREATE_DOCUMENT -> Mode.SAVE
            Intent.ACTION_OPEN_DOCUMENT_TREE -> Mode.DIRECTORY
            else -> Mode.OPEN
        }
        val types = asked.getStringArrayExtra(Intent.EXTRA_MIME_TYPES) ?: asked.type?.let { arrayOf(it) }
        @Suppress("DEPRECATION")
        val at = start ?: SkDisk.path(asked.getParcelableExtra(DocumentsContract.EXTRA_INITIAL_URI))
        return Intent(c, SkFileActivity::class.java)
            .putExtra(EXTRA_MODE, mode.name)
            .putExtra(EXTRA_WHAT, what)
            .putExtra(EXTRA_START, at?.path)
            .putExtra(EXTRA_ENDINGS, endings?.toTypedArray())
            .putExtra(Intent.EXTRA_MIME_TYPES, types)
            .putExtra(Intent.EXTRA_TITLE, asked.getStringExtra(Intent.EXTRA_TITLE))
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, asked.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false))
    }

    /** Asks from a place that has no launcher of its own, such as a panel; only where [available]. */
    fun ask(c: Context, asked: Intent, @StringRes what: Int, endings: List<String>? = null, start: File? = null, got: (File) -> Unit) {
        val host = activityOf(c) as? ComponentActivity ?: return
        var launcher: ActivityResultLauncher<Intent>? = null
        launcher = host.activityResultRegistry.register("sk_files_" + System.nanoTime(), ActivityResultContracts.StartActivityForResult()) { result ->
            launcher?.unregister()
            val file = result.data?.data?.takeIf { result.resultCode == Activity.RESULT_OK }?.let { SkDisk.path(it) }
            if (file != null) got(file)
        }
        launcher.launch(own(c, asked, what, endings, start))
    }

    fun activityOf(c: Context?): Activity? {
        var at = c
        while (at is ContextWrapper) {
            if (at is Activity) return at
            at = at.baseContext
        }
        return null
    }

    fun openUiPage(c: Context) {
        c.startActivity(Intent(HomeActivity.ACTION_SHOW_UI_SETTINGS).setClass(c, HomeActivity::class.java))
    }
}

private val IMAGES = arrayOf("image/*")
private val IMAGES_AND_VIDEOS = arrayOf("image/*", "video/*")

private fun media(c: Context, theirs: Intent, input: PickVisualMediaRequest, @StringRes what: Int, several: Boolean): Intent {
    if (!SkFiles.available()) return theirs
    val types = if (input.mediaType == ActivityResultContracts.PickVisualMedia.ImageOnly) IMAGES else IMAGES_AND_VIDEOS
    return SkFiles.own(c, Intent(Intent.ACTION_OPEN_DOCUMENT).putExtra(Intent.EXTRA_MIME_TYPES, types).putExtra(Intent.EXTRA_ALLOW_MULTIPLE, several), what)
}

/** One picture. */
class SkPickMedia(@param:StringRes private val what: Int) : ActivityResultContracts.PickVisualMedia() {
    override fun createIntent(context: Context, input: PickVisualMediaRequest): Intent =
        media(context, super.createIntent(context, input), input, what, false)
}

/** Several pictures and videos; [most] binds Android's picker only. */
class SkPickManyMedia(most: Int, @param:StringRes private val what: Int) : ActivityResultContracts.PickMultipleVisualMedia(most) {
    override fun createIntent(context: Context, input: PickVisualMediaRequest): Intent =
        media(context, super.createIntent(context, input), input, what, true)
}

class SkOpenFile(@param:StringRes private val what: Int, private val endings: List<String>? = null) : ActivityResultContracts.OpenDocument() {
    override fun createIntent(context: Context, input: Array<String>): Intent =
        SkFiles.own(context, super.createIntent(context, input), what, endings)
}

class SkSaveFile(type: String, @param:StringRes private val what: Int) : ActivityResultContracts.CreateDocument(type) {
    override fun createIntent(context: Context, input: String): Intent =
        SkFiles.own(context, super.createIntent(context, input), what)
}

class SkPickDirectory(@param:StringRes private val what: Int, private val start: () -> File? = { null }) : ActivityResultContracts.OpenDocumentTree() {
    override fun createIntent(context: Context, input: Uri?): Intent =
        SkFiles.own(context, super.createIntent(context, input), what, start = start())
}
