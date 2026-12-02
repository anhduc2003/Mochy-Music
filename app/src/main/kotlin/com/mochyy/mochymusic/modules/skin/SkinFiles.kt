// a zip module's pictures and fonts, unpacked into the app's own files so its look works offline

package com.mochyy.mochymusic.modules.skin

import android.content.Context
import android.net.Uri
import com.mochyy.mochymusic.modules.security.ModuleSanitizer
import java.io.File
import java.io.IOException
import java.util.zip.ZipInputStream

internal object SkinFiles {

    fun folderFor(context: Context, moduleId: String): File =
        File(context.filesDir, "module_files/" + ModuleSanitizer.safeSegment(moduleId))

    /**
     * Unpacks the pictures and fonts under [root], the manifest's folder in the zip; null when the zip simply had
     * nothing to keep. A zip that can't be read throws instead, so the caller can refuse the install rather than
     * taking in a look whose font and shader are missing.
     */
    fun unpack(context: Context, uri: Uri, moduleId: String, root: String): File? {
        val target = folderFor(context, moduleId)
        // the new files land beside the old folder and only replace it once every one of them is in, so a zip that
        // fails halfway (a link that went away, a truncated download) leaves the look already installed working.
        // The name comes from the file system, not from the module id: a module called "foo.incoming" would otherwise
        // find its own live folder picked as staging and deleted.
        val stagingRoot = File(context.filesDir, "module_files_staging").apply { mkdirs() }
        val staging = File.createTempFile("unpack-", "", stagingRoot).let { placeholder ->
            placeholder.delete()
            placeholder.mkdirs()
            placeholder
        }
        val stagingPath = staging.canonicalPath + File.separator
        var total = 0L
        var count = 0
        try {
            context.contentResolver.openInputStream(uri)?.use { raw ->
                ZipInputStream(raw.buffered()).use { zip ->
                    while (count < MaxFiles && total < MaxTotalBytes) {
                        val entry = zip.nextEntry ?: break
                        val relative = entry.name.trimStart('/').takeIf { !entry.isDirectory && it.startsWith(root) }?.removePrefix(root) ?: continue
                        if (!keeps(relative)) continue
                        val file = File(staging, relative)
                        if (!file.canonicalPath.startsWith(stagingPath)) continue
                        file.parentFile?.mkdirs()
                        val written = copyCapped(zip, file, minOf(MaxFileBytes, MaxTotalBytes - total), entry.compressedSize)
                        if (written < 0) file.delete() else {
                            total += written
                            count++
                        }
                    }
                }
            }
        } catch (error: Exception) {
            // nothing was taken from the old folder yet, so it stays exactly as it was
            staging.deleteRecursively()
            throw IOException("couldn't unpack the module's files", error)
        }
        if (count == 0) {
            staging.deleteRecursively()
            return null
        }
        target.deleteRecursively()
        if (!staging.renameTo(target)) {
            staging.copyRecursively(target, overwrite = true)
            staging.deleteRecursively()
        }
        return target.takeIf { it.isDirectory }
    }

    fun delete(context: Context, moduleId: String) {
        folderFor(context, moduleId).deleteRecursively()
    }

    // pictures, fonts, shaders and safe surface data files only, blocking traversal, backslashes and hidden macos copies
    private fun keeps(path: String): Boolean {
        if ('\\' in path || '\u0000' in path) return false
        val parts = path.split('/')
        if (parts.any { it.isEmpty() || it == "." || it == ".." || it == "__MACOSX" || it.startsWith(".") }) return false
        return path.substringAfterLast('.', "").lowercase() in Kinds
    }

    // the entry's bytes into [file], or -1 once it passes [limit] or looks like a zip bomb so a huge or lying entry can't fill the phone
    private fun copyCapped(zip: ZipInputStream, file: File, limit: Long, compressedSize: Long): Long {
        var written = 0L
        val buffer = ByteArray(16 * 1024)
        file.outputStream().use { out ->
            while (true) {
                val read = zip.read(buffer)
                if (read < 0) break
                written += read
                if (written > limit) return -1
                if (exceedsCompressionRatio(written, compressedSize)) return -1
                out.write(buffer, 0, read)
            }
        }
        return written
    }

    internal fun exceedsCompressionRatio(written: Long, compressedSize: Long): Boolean =
        compressedSize > 0L && written > ZipBombCheckThreshold && written > compressedSize * MaxCompressionRatio

    internal val SurfaceAssetKinds = setOf("wad", "pk3", "wl6", "wl1", "pak", "rom", "gb", "gbc", "gba", "nes", "sfc", "smc", "ch8", "dat", "bin")
    // eel is an audio module's liveprog scripts; the mixer runs them sandboxed, away from files
    private val Kinds = setOf("png", "jpg", "jpeg", "webp", "gif", "ttf", "otf", "agsl", "sksl", "eel") + SurfaceAssetKinds
    private const val MaxFiles = 200
    private const val MaxFileBytes = 24L * 1024 * 1024
    private const val MaxTotalBytes = 48L * 1024 * 1024
    private const val ZipBombCheckThreshold = 1024L * 1024L
    private const val MaxCompressionRatio = 100L
}
