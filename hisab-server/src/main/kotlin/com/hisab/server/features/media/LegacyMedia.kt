package com.hisab.server.features.media

import com.hisab.server.database.MongoClientProvider as DB
import com.hisab.server.features.privacy.legacyFileName
import com.hisab.server.features.privacy.lockAccount
import com.hisab.server.plugins.RequestFailure
import com.mongodb.client.model.Filters.*
import com.mongodb.client.model.Sorts
import com.mongodb.client.model.Updates
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.bson.Document
import org.bson.types.Binary
import java.io.File
import java.util.Date
import java.util.UUID
import java.util.regex.Pattern

private val migrations = Semaphore(2)
private fun missingLegacy(): Nothing = throw RequestFailure(HttpStatusCode.NotFound, "Picture unavailable")

/** Promote only verifiably owned server uploads; never reconstruct lost bytes or trust a URL as ownership. */
internal suspend fun legacyMediaPath(actor: String, name: String, directory: File): String = migrations.withPermit {
    if (!legacyFileName.matches(name)) missingLegacy()
    val source = DB.personalFiles.findOne(eq("fileName", name)) ?: missingLegacy()
    val owner = source.getString("ownerId") ?: missingLegacy()
    val path = "/static/uploads/$name"
    val picture = regex("profilePicUrl", Pattern.quote(path) + "$")
    val privateRows = and(eq("ownerId", actor), eq("kind", "member"), eq("originalId", owner), picture)
    val key = "$owner:$name"
    val existing = DB.mediaAssets.findOne(eq("legacyKey", key))
    val visible = if (existing != null) existing.getString("_id") in allowedMedia(actor, listOf(existing.getString("_id")))
        else owner in visibleProfileOwners(actor, setOf(owner)) ||
        DB.archiveRecords.countDocuments(and(privateRows, gt("expiresAt", Date()))) > 0 ||
        DB.recoveredRecords.countDocuments(privateRows) > 0
    if (!visible) missingLegacy()
    val id = existing?.getString("_id") ?: UUID.randomUUID().toString()
    var resolved = id
    if (existing == null) {
        val bytes = withContext(Dispatchers.IO) {
            val file = File(directory, name).canonicalFile
            if (file.parentFile != directory.canonicalFile || !file.isFile) missingLegacy()
            val raw = file.inputStream().use { it.readNBytes(MAX_IMAGE_INPUT + 1) }
            normalizedImage(raw)
        }
        DB.transaction { session ->
            lockAccount(session, actor)
            val profile = DB.accountDirectory.findOneAndUpdate(session, and(eq("_id", owner), ne("accountStatus", "deleted")),
                Updates.inc("privacyMutation", 1L)) ?: missingLegacy()
            // Concurrent promotions share one immutable asset and retry through MongoDB's transaction conflict handling.
            DB.mediaAssets.findOne(session, eq("legacyKey", key))?.let {
                resolved = it.getString("_id")
                return@transaction
            }
            DB.mediaAssets.insertOne(session, Document("_id", id).append("bytes", Binary(bytes)).append("kind", "profile")
                .append("subjectId", owner).append("legacyKey", key).append("createdAt", System.currentTimeMillis()))
            if (ProfileImages.storedPath(profile.getString("profilePicUrl").orEmpty()) == path) {
                DB.users.updateOne(session, eq("_id", owner), Updates.combine(Updates.set("profilePicUrl", mediaPath(id)),
                    Updates.set("updatedAt", System.currentTimeMillis())))
                setMediaReference(session, "profile", owner, mediaPath(id))
            }
            for ((records, archived) in listOf(DB.archiveRecords to true, DB.recoveredRecords to false)) {
                var last: String? = null
                while (true) {
                    val rows = records.find(session, and(eq("kind", "member"), eq("originalId", owner), picture,
                        if (archived) gt("expiresAt", Date()) else Document(), last?.let { gt("_id", it) } ?: Document()))
                        .sort(Sorts.ascending("_id")).limit(128).toList()
                    if (rows.isEmpty()) break
                    for (row in rows) {
                        val changed = records.updateOne(session, eq("_id", row.getString("_id")), Updates.set("profilePicUrl", mediaPath(id)))
                        if (changed.matchedCount == 1L) snapshotMediaReference(session, row.getString("snapshotId"),
                            row.getString("ownerId"), mediaPath(id), if (archived) row.getDate("expiresAt") else null)
                    }
                    last = rows.last().getString("_id")
                }
            }
        }
    }
    if (resolved !in allowedMedia(actor, listOf(resolved))) missingLegacy()
    mediaPath(resolved)
}
