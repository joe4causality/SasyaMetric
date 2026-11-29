package com.sasyaarmetric.quest

import android.content.Context
import android.net.Uri
import java.io.File

/**
 * A model the Quest app can show.
 *
 * @param splatUri what the Spatial SDK splat loader opens: `apk://<asset>` for the bundled demo, `file://<path>` for
 *   models copied to the headset.
 * @param boundsFile a local copy of the PLY, read with [com.plantsplat.app.core.SplatBounds] to stand the model on
 *   its stand (null for .spz files, which the shared code cannot read yet).
 */
data class ModelEntry(
    val id: String,
    val title: String,
    val detail: String,
    val splatUri: Uri,
    val boundsFile: File?,
    val bytes: Long,
    val bundled: Boolean,
)

/**
 * Lists the models: the demo plant bundled in the APK, then every .ply / .spz in the app's model folder on the
 * headset, newest first. Copy models there with tools/quest_push_model.sh (adb, no permission needed):
 * /sdcard/Android/data/com.sasyaarmetric.quest/files/models/  (from step 2 the phone sends them over Wi-Fi).
 */
object ModelLibrary {
    /** In src/main/assets (root: the splat loader's apk:// URIs name a file at the root of the assets). */
    const val DEMO_ASSET = "plant_demo.ply"
    const val DEMO_ID = "demo"

    fun modelDir(context: Context): File? =
        context.getExternalFilesDir("models")?.also { it.mkdirs() }

    fun list(context: Context): List<ModelEntry> {
        val out = ArrayList<ModelEntry>()
        demo(context)?.let { out += it }
        val files = modelDir(context)?.listFiles { f ->
            f.isFile && (f.name.endsWith(".ply", ignoreCase = true) || f.name.endsWith(".spz", ignoreCase = true))
        }.orEmpty().sortedByDescending { it.lastModified() }
        for (f in files) {
            val ply = f.name.endsWith(".ply", ignoreCase = true)
            out += ModelEntry(
                id = "file:" + f.name,
                title = f.nameWithoutExtension,
                detail = "${mb(f.length())} · on the headset" + if (ply) "" else " · .spz (no auto-stand)",
                // not Uri.fromFile: it percent-encodes, and the loader is given plain paths in Meta's samples
                splatUri = Uri.parse("file://" + f.absolutePath),
                boundsFile = if (ply) f else null,
                bytes = f.length(),
                bundled = false,
            )
        }
        return out
    }

    /** The demo plant: copied once from the APK to app storage so its bounds can be read from a file. */
    private fun demo(context: Context): ModelEntry? {
        val copy = File(context.filesDir, "bundled/$DEMO_ASSET")
        try {
            val size = context.assets.openFd(DEMO_ASSET).use { it.length }
            if (!copy.isFile || copy.length() != size) {
                copy.parentFile?.mkdirs()
                val tmp = File(copy.parentFile, copy.name + ".part")
                context.assets.open(DEMO_ASSET).use { input -> tmp.outputStream().use { input.copyTo(it) } }
                if (!tmp.renameTo(copy)) { copy.delete(); tmp.renameTo(copy) }
            }
        } catch (e: Exception) {
            // assets that are compressed in the APK can't be opened with openFd: copy without the size check
            if (!copy.isFile) runCatching {
                copy.parentFile?.mkdirs()
                context.assets.open(DEMO_ASSET).use { input -> copy.outputStream().use { input.copyTo(it) } }
            }
        }
        if (!copy.isFile) return null
        return ModelEntry(
            id = DEMO_ID,
            title = "Demo plant (scan 23 Nov 2026)",
            detail = "${mb(copy.length())} · bundled · cropped and scaled to true size",
            splatUri = Uri.parse("apk://$DEMO_ASSET"),
            boundsFile = copy,
            bytes = copy.length(),
            bundled = true,
        )
    }

    private fun mb(bytes: Long) = String.format(java.util.Locale.US, "%.1f MB", bytes / 1e6)
}
