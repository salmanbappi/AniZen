// ANZ -->
package anizen.core.downloader.policy

import anizen.core.downloader.model.ChunkManifest
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Persists per-part [anizen.core.downloader.model.ChunkState] byte offsets using
 * [DownloadDatabase] (SQLite) on Android, with a JSON sidecar fallback when no database
 * is attached (e.g., headless JVM tests).
 */
class ChunkStore(
    private val database: DownloadDatabase? = null,
    private val json: Json = Json { ignoreUnknownKeys = true },
) {
    fun manifestFileFor(partFile: File): File = File(partFile.parentFile, "${partFile.name}.chunks.json")

    fun load(partFile: File, url: String, totalBytes: Long, eTag: String?): ChunkManifest? {
        if (!partFile.exists()) return null
        if (database != null) {
            return database.loadManifest(partFile.absolutePath, url, totalBytes, eTag)
        }
        val file = manifestFileFor(partFile)
        if (!file.exists()) return null
        val manifest = runCatching {
            json.decodeFromString(ChunkManifest.serializer(), file.readText())
        }.getOrNull() ?: return null

        val sameTarget = manifest.url == url && manifest.totalBytes == totalBytes
        val sameETag = eTag == null || manifest.eTag == null || manifest.eTag == eTag
        return if (sameTarget && sameETag && manifest.chunks.isNotEmpty()) manifest else null
    }

    fun save(partFile: File, manifest: ChunkManifest) {
        if (database != null) {
            database.saveManifest(partFile.absolutePath, manifest)
            return
        }
        val file = manifestFileFor(partFile)
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeText(json.encodeToString(ChunkManifest.serializer(), manifest))
        if (!tmp.renameTo(file)) {
            tmp.copyTo(file, overwrite = true)
            tmp.delete()
        }
    }

    fun clear(partFile: File) {
        database?.clearManifest(partFile.absolutePath)
        manifestFileFor(partFile).delete()
        File(partFile.parentFile, "${partFile.name}.chunks.json.tmp").delete()
    }
}
// ANZ <--
