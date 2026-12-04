package androidx.core.content

import android.content.Context
import android.net.Uri
import com.gaurishankar.pantheon.SecureExportProvider
import java.io.File
import java.io.FileNotFoundException

/**
 * Minimal, app-local FileProvider compatibility surface.
 *
 * The project only exports sanitized ZIP files from cache/pantheon_exports. Keeping this class
 * local avoids pulling the full AndroidX Core runtime into the browser process while retaining
 * the standard FileProvider contract expected by existing fixtures and share-sheet code.
 */
class FileProvider : SecureExportProvider() {
    companion object {
        @JvmStatic
        fun getUriForFile(context: Context, authority: String, file: File): Uri {
            require(authority == "${context.packageName}.files") { "unexpected provider authority" }
            val root = File(context.cacheDir, "pantheon_exports").canonicalFile
            val candidate = file.canonicalFile
            if (candidate.parentFile != root || !candidate.isFile || !candidate.name.endsWith(".zip")) {
                throw FileNotFoundException("export outside scoped cache path")
            }
            return Uri.Builder()
                .scheme("content")
                .authority(authority)
                .appendPath(candidate.name)
                .build()
        }
    }
}
