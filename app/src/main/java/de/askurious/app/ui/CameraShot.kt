package de.askurious.app.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File
import java.security.SecureRandom

/**
 * A photo taken with the camera for an `<input type=file>` of the page (the element "Datei hochladen" of a diary
 * study, accepting images; with `capture` only the camera). The camera app writes into a file of this app's cache
 * (folder shots, provider "<package>.shots", res/xml/shots_paths.xml) and only that file goes to the page, not
 * through [PickedFiles], which refuses this app's own providers for what other apps hand back. The WebView reads it
 * itself; the pages still reach no files (allowFileAccess, allowContentAccess stay off). A shot lies there as the
 * camera wrote it (not sealed, with the camera's own details), so it stays only as long as the page needs it: all
 * shots go when the entry ends ([clear] in EntryActivity.onDestroy) and when the app starts (an entry whose process
 * ended has lost its page and with it the chosen files); [newFile] still removes what is older than a day.
 */
object CameraShot {
    enum class Mode { PICK, PICK_OR_CAMERA, CAMERA }

    private const val FOLDER = "shots"
    private const val KEEP_MS = 24L * 60 * 60 * 1000

    /** Whether the input accepts images: an accept type image/... or an image extension; no accept at all counts too. */
    fun acceptsImages(accept: List<String>): Boolean {
        val types = accept.map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        return types.isEmpty() || types.any { it.startsWith("image/") || it in setOf(".jpg", ".jpeg", ".png", ".webp", ".heic") }
    }

    /** What the phone offers: the picker, the picker with the camera beside it, or the camera alone (capture). */
    fun mode(accept: List<String>, capture: Boolean): Mode = when {
        !acceptsImages(accept) -> Mode.PICK
        capture -> Mode.CAMERA
        else -> Mode.PICK_OR_CAMERA
    }

    /** A new empty file for the camera to write into; older shots are removed first. */
    fun newFile(context: Context): File {
        val dir = File(context.cacheDir, FOLDER).apply { mkdirs() }
        val now = System.currentTimeMillis()
        dir.listFiles()?.filter { now - it.lastModified() > KEEP_MS }?.forEach { it.delete() }
        val name = ByteArray(12).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        return File(dir, "shot-$name.jpg")
    }

    /** Removes every shot in [cacheDir]'s folder; returns how many went. Never throws. */
    fun clear(cacheDir: File): Int = runCatching {
        File(cacheDir, FOLDER).listFiles()?.count { it.isFile && it.delete() } ?: 0
    }.getOrDefault(0)

    fun uri(context: Context, file: File): Uri = FileProvider.getUriForFile(context, "${context.packageName}.shots", file)

    /** The camera's intent, allowed to write into [uri] and nothing else. */
    fun intent(uri: Uri): Intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE)
        .putExtra(MediaStore.EXTRA_OUTPUT, uri)
        .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        .also { it.clipData = ClipData.newRawUri("", uri) }

    /** The shot if the camera wrote one (a file that is not empty), else null; an empty file is removed. */
    fun taken(file: File?): File? {
        if (file == null || !file.exists()) return null
        if (file.length() > 0) return file
        file.delete()
        return null
    }
}
