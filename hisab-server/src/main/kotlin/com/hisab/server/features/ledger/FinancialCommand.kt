package com.hisab.server.features.ledger

import com.hisab.server.database.MongoClientProvider as DB
import com.hisab.server.features.groups.lockGroupForMember
import com.hisab.server.models.HisabGroupDocument
import com.hisab.server.plugins.RequestFailure
import com.mongodb.client.model.Filters.eq
import com.mongodb.reactivestreams.client.ClientSession
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import org.bson.Document
import java.math.BigDecimal
import java.security.MessageDigest
import java.util.UUID

@Serializable data class FinancialCommandResult(val operationId: String, val entryCount: Int)

internal fun ledgerFingerprint(fields: List<String>): String = MessageDigest.getInstance("SHA-256")
    .digest(Json.encodeToString(fields).toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 255) }

internal fun exactLedgerAmount(input: JsonPrimitive): BigDecimal {
    val value = input.content.takeIf { it.length <= 64 }?.toBigDecimalOrNull()
    if (value == null || value.signum() <= 0 || value > BigDecimal("1000000000") || value.stripTrailingZeros().scale() > 3) {
        throw RequestFailure(HttpStatusCode.BadRequest, "Invalid ledger amount")
    }
    return value.setScale(3)
}

internal suspend fun financialCommand(kind: String, actor: String, groupId: String, operationId: String, fingerprint: String,
    apply: suspend (ClientSession, HisabGroupDocument, UUID) -> Int): FinancialCommandResult {
    val operation = runCatching { UUID.fromString(operationId) }.getOrNull()?.takeIf { it.toString().equals(operationId, true) }
        ?: throw RequestFailure(HttpStatusCode.BadRequest, "Invalid operation ID")
    val key = "$kind:$actor:$operation"
    return DB.transaction { session ->
        val group = lockGroupForMember(session, groupId, actor)
        val receipt = DB.ledgerCommands.findOne(session, eq("_id", key))
        if (receipt != null) {
            if (receipt.getString("fingerprint") != fingerprint) throw RequestFailure(HttpStatusCode.Conflict, "This operation ID was already used")
            return@transaction FinancialCommandResult(operation.toString(), (receipt["entryCount"] as Number).toInt())
        }
        val count = apply(session, group, operation)
        DB.ledgerCommands.insertOne(session, Document("_id", key).append("ownerId", actor).append("groupId", group.id)
            .append("fingerprint", fingerprint).append("entryCount", count))
        FinancialCommandResult(operation.toString(), count)
    }
}
