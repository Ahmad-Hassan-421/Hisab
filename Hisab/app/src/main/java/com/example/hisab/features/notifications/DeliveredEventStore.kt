package com.example.hisab.features.notifications

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.File

/** Indexed, account-scoped IDs survive bursts without discarding still-valid deliveries. No payloads or tokens. */
internal class DeliveredEventStore(context: Context) : AutoCloseable {
    private val helper = object : SQLiteOpenHelper(context.applicationContext,
        File(context.noBackupFilesDir, "push_delivery_ids.db").absolutePath, null, 1) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE delivered (owner_id TEXT NOT NULL, event_id TEXT NOT NULL, expires_at INTEGER NOT NULL, PRIMARY KEY(owner_id,event_id))")
            db.execSQL("CREATE INDEX delivery_expiry ON delivered(expires_at)")
        }
        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = error("Unsupported notification storage version")
    }.apply { setWriteAheadLoggingEnabled(true) }
    private var nextCleanup = 0L

    @Synchronized fun contains(owner: String, event: String, now: Long = System.currentTimeMillis()): Boolean =
        helper.readableDatabase.rawQuery("SELECT 1 FROM delivered WHERE owner_id=? AND event_id=? AND expires_at>? LIMIT 1",
            arrayOf(owner, event, now.toString())).use { it.moveToFirst() }

    @Synchronized fun remember(owner: String, event: String, expiresAt: Long, now: Long = System.currentTimeMillis()) {
        val db = helper.writableDatabase
        if (now >= nextCleanup) { db.delete("delivered", "expires_at<=?", arrayOf(now.toString())); nextCleanup = now + 60_000 }
        if (expiresAt > now) insert(db, owner, event, expiresAt)
    }

    @Synchronized fun importLegacy(owner: String, events: Set<String>, expiresAt: Long) {
        val db = helper.writableDatabase
        db.beginTransaction()
        try { events.forEach { insert(db, owner, it, expiresAt) }; db.setTransactionSuccessful() }
        finally { db.endTransaction() }
    }
    private fun insert(db: SQLiteDatabase, owner: String, event: String, expiresAt: Long) {
        val row = db.insertWithOnConflict("delivered", null, ContentValues().apply {
            put("owner_id", owner); put("event_id", event); put("expires_at", expiresAt)
        }, SQLiteDatabase.CONFLICT_REPLACE)
        if (row == -1L) throw android.database.sqlite.SQLiteException("Notification ID could not be saved")
    }
    @Synchronized fun erase(owner: String) { helper.writableDatabase.delete("delivered", "owner_id=?", arrayOf(owner)) }
    override fun close() = helper.close()
}
