// ANZ -->
package anizen.core.downloader.policy

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import anizen.core.downloader.model.ChunkManifest
import anizen.core.downloader.model.ChunkState

/**
 * SQLite persistence for download chunk offsets (1DM C0547Mc / ThreadInfo equivalent).
 * Provides crash-resilient transactional updates for per-part byte progress.
 */
class DownloadDatabase(context: Context) : SQLiteOpenHelper(
    context.applicationContext,
    DB_NAME,
    null,
    DB_VERSION,
) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS downloads (
                id TEXT PRIMARY KEY,
                url TEXT NOT NULL,
                total_bytes INTEGER NOT NULL,
                e_tag TEXT,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS chunks (
                download_id TEXT NOT NULL,
                chunk_index INTEGER NOT NULL,
                start_byte INTEGER NOT NULL,
                end_byte INTEGER NOT NULL,
                finished_bytes INTEGER NOT NULL,
                PRIMARY KEY (download_id, chunk_index)
            )
            """.trimIndent(),
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS chunks")
        db.execSQL("DROP TABLE IF EXISTS downloads")
        onCreate(db)
    }

    fun loadManifest(downloadId: String, url: String, totalBytes: Long, eTag: String?): ChunkManifest? {
        val db = readableDatabase
        val cursor = db.query(
            "downloads",
            arrayOf("url", "total_bytes", "e_tag"),
            "id = ?",
            arrayOf(downloadId),
            null,
            null,
            null,
        )
        var matched = false
        var savedETag: String? = null
        cursor.use {
            if (it.moveToFirst()) {
                val savedUrl = it.getString(0)
                val savedTotal = it.getLong(1)
                savedETag = it.getString(2)
                val sameETag = eTag == null || savedETag == null || savedETag == eTag
                matched = savedUrl == url && savedTotal == totalBytes && sameETag
            }
        }
        if (!matched) return null

        val chunks = mutableListOf<ChunkState>()
        db.query(
            "chunks",
            arrayOf("chunk_index", "start_byte", "end_byte", "finished_bytes"),
            "download_id = ?",
            arrayOf(downloadId),
            null,
            null,
            "chunk_index ASC",
        ).use { c ->
            while (c.moveToNext()) {
                chunks.add(
                    ChunkState(
                        index = c.getInt(0),
                        start = c.getLong(1),
                        end = c.getLong(2),
                        finished = c.getLong(3),
                    ),
                )
            }
        }
        return if (chunks.isNotEmpty()) {
            ChunkManifest(url = url, totalBytes = totalBytes, eTag = savedETag, chunks = chunks)
        } else {
            null
        }
    }

    fun saveManifest(downloadId: String, manifest: ChunkManifest) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val dlValues = ContentValues().apply {
                put("id", downloadId)
                put("url", manifest.url)
                put("total_bytes", manifest.totalBytes)
                put("e_tag", manifest.eTag)
                put("updated_at", System.currentTimeMillis())
            }
            db.insertWithOnConflict("downloads", null, dlValues, SQLiteDatabase.CONFLICT_REPLACE)

            db.delete("chunks", "download_id = ?", arrayOf(downloadId))
            for (chunk in manifest.chunks) {
                val cv = ContentValues().apply {
                    put("download_id", downloadId)
                    put("chunk_index", chunk.index)
                    put("start_byte", chunk.start)
                    put("end_byte", chunk.end)
                    put("finished_bytes", chunk.finished)
                }
                db.insert("chunks", null, cv)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun clearManifest(downloadId: String) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("chunks", "download_id = ?", arrayOf(downloadId))
            db.delete("downloads", "id = ?", arrayOf(downloadId))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    companion object {
        private const val DB_NAME = "anizen_downloader_chunks.db"
        private const val DB_VERSION = 1
    }
}
// ANZ <--
