package dev.miyabisun.homebutler

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

class IngestQueueDbHelper(
    context: Context,
    dbName: String = DEFAULT_DB_NAME,
) : SQLiteOpenHelper(context.applicationContext, dbName, null, DB_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE $TABLE_QUEUE (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                display_name TEXT NOT NULL,
                mime_type TEXT NOT NULL,
                local_path TEXT NOT NULL,
                byte_size INTEGER NOT NULL,
                status TEXT NOT NULL,
                attempt_count INTEGER NOT NULL DEFAULT 0,
                last_error TEXT,
                summary TEXT,
                detected_kind TEXT,
                has_shortfall INTEGER NOT NULL DEFAULT 0,
                created_at_ms INTEGER NOT NULL,
                updated_at_ms INTEGER NOT NULL,
                parts_json TEXT
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX idx_ingest_queue_status ON $TABLE_QUEUE(status, created_at_ms)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE $TABLE_QUEUE ADD COLUMN parts_json TEXT")
        }
    }

    fun insertPending(
        displayName: String,
        mimeType: String,
        localPath: String,
        byteSize: Long,
        parts: List<QueueFilePart> = emptyList(),
        nowMs: Long = System.currentTimeMillis(),
    ): Long {
        val values = ContentValues().apply {
            put("display_name", displayName)
            put("mime_type", mimeType)
            put("local_path", localPath)
            put("byte_size", byteSize)
            put("status", QueueStatus.PENDING.wireValue)
            put("attempt_count", 0)
            put("has_shortfall", 0)
            put("created_at_ms", nowMs)
            put("updated_at_ms", nowMs)
            put("parts_json", QueueFilePartCodec.encode(parts))
        }
        return writableDatabase.insertOrThrow(TABLE_QUEUE, null, values)
    }

    fun getById(id: Long): IngestQueueItem? {
        readableDatabase.query(
            TABLE_QUEUE,
            null,
            "id = ?",
            arrayOf(id.toString()),
            null,
            null,
            null,
        ).use { cursor ->
            return if (cursor.moveToFirst()) readRow(cursor) else null
        }
    }

    fun listAll(limit: Int = 100): List<IngestQueueItem> {
        val items = mutableListOf<IngestQueueItem>()
        readableDatabase.query(
            TABLE_QUEUE,
            null,
            null,
            null,
            null,
            null,
            "created_at_ms DESC, id DESC",
            limit.toString(),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                items += readRow(cursor)
            }
        }
        return items
    }

    fun listPending(): List<IngestQueueItem> {
        val items = mutableListOf<IngestQueueItem>()
        readableDatabase.query(
            TABLE_QUEUE,
            null,
            "status IN (?, ?)",
            arrayOf(QueueStatus.PENDING.wireValue, QueueStatus.UPLOADING.wireValue),
            null,
            null,
            "created_at_ms ASC, id ASC",
        ).use { cursor ->
            while (cursor.moveToNext()) {
                items += readRow(cursor)
            }
        }
        return items
    }

    fun markUploading(id: Long, nowMs: Long = System.currentTimeMillis()) {
        val values = ContentValues().apply {
            put("status", QueueStatus.UPLOADING.wireValue)
            put("updated_at_ms", nowMs)
        }
        writableDatabase.update(TABLE_QUEUE, values, "id = ?", arrayOf(id.toString()))
    }

    fun markSucceeded(
        id: Long,
        summary: String,
        detectedKind: String,
        hasShortfall: Boolean,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        val values = ContentValues().apply {
            put("status", QueueStatus.SUCCEEDED.wireValue)
            put("local_path", "")
            put("parts_json", null as String?)
            put("last_error", null as String?)
            put("summary", summary)
            put("detected_kind", detectedKind)
            put("has_shortfall", if (hasShortfall) 1 else 0)
            put("updated_at_ms", nowMs)
        }
        writableDatabase.update(TABLE_QUEUE, values, "id = ?", arrayOf(id.toString()))
    }

    fun markRetryableFailure(
        id: Long,
        errorMessage: String,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        val currentAttempts = getById(id)?.attemptCount ?: 0
        val values = ContentValues().apply {
            put("status", QueueStatus.PENDING.wireValue)
            put("attempt_count", currentAttempts + 1)
            put("last_error", errorMessage)
            put("updated_at_ms", nowMs)
        }
        writableDatabase.update(TABLE_QUEUE, values, "id = ?", arrayOf(id.toString()))
    }

    fun markPermanentFailure(
        id: Long,
        errorMessage: String,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        val currentAttempts = getById(id)?.attemptCount ?: 0
        val values = ContentValues().apply {
            put("status", QueueStatus.FAILED_PERMANENT.wireValue)
            put("local_path", "")
            put("parts_json", null as String?)
            put("attempt_count", currentAttempts + 1)
            put("last_error", errorMessage)
            put("updated_at_ms", nowMs)
        }
        writableDatabase.update(TABLE_QUEUE, values, "id = ?", arrayOf(id.toString()))
    }

    fun deleteById(id: Long) {
        writableDatabase.delete(TABLE_QUEUE, "id = ?", arrayOf(id.toString()))
    }

    fun clearCompleted() {
        writableDatabase.delete(
            TABLE_QUEUE,
            "status IN (?, ?)",
            arrayOf(QueueStatus.SUCCEEDED.wireValue, QueueStatus.FAILED_PERMANENT.wireValue),
        )
    }

    private fun readRow(cursor: Cursor): IngestQueueItem = IngestQueueItem(
        id = cursor.getLong(cursor.getColumnIndexOrThrow("id")),
        displayName = cursor.getString(cursor.getColumnIndexOrThrow("display_name")),
        mimeType = cursor.getString(cursor.getColumnIndexOrThrow("mime_type")),
        localPath = cursor.getString(cursor.getColumnIndexOrThrow("local_path")),
        byteSize = cursor.getLong(cursor.getColumnIndexOrThrow("byte_size")),
        status = QueueStatus.fromWire(cursor.getString(cursor.getColumnIndexOrThrow("status"))),
        attemptCount = cursor.getInt(cursor.getColumnIndexOrThrow("attempt_count")),
        lastError = cursor.getStringOrNull("last_error"),
        summary = cursor.getStringOrNull("summary"),
        detectedKind = cursor.getStringOrNull("detected_kind"),
        hasShortfall = cursor.getInt(cursor.getColumnIndexOrThrow("has_shortfall")) != 0,
        createdAtMs = cursor.getLong(cursor.getColumnIndexOrThrow("created_at_ms")),
        updatedAtMs = cursor.getLong(cursor.getColumnIndexOrThrow("updated_at_ms")),
        parts = QueueFilePartCodec.decode(cursor.getStringOrNull("parts_json")),
    )

    private fun Cursor.getStringOrNull(column: String): String? {
        val idx = getColumnIndexOrThrow(column)
        return if (isNull(idx)) null else getString(idx)
    }

    companion object {
        const val DEFAULT_DB_NAME = "home_butler_queue.db"
        private const val DB_VERSION = 2
        private const val TABLE_QUEUE = "ingest_queue"
    }
}
