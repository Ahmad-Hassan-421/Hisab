package com.hisab.server.features.ledger

import com.hisab.server.plugins.RequestFailure
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive
import java.util.UUID

@Serializable data class RepaymentCommand(val groupId: String, val creditorId: String, val amounts: Map<String, JsonPrimitive>,
    val description: String, val clientOperationId: String)

internal suspend fun recordRepayments(request: RepaymentCommand, actor: String): FinancialCommandResult {
    if (request.amounts.isEmpty() || request.description.length > 500) throw RequestFailure(HttpStatusCode.BadRequest, "Invalid repayments")
    val amounts = request.amounts.toSortedMap().mapValues { exactLedgerAmount(it.value) }
    val fingerprint = ledgerFingerprint(listOf(request.groupId, request.creditorId, request.description) +
        amounts.flatMap { listOf(it.key, it.value.toPlainString()) })
    return financialCommand("repayment", actor, request.groupId, request.clientOperationId, fingerprint) { session, group, operation ->
        val active = group.members.toSet()
        val former = group.exMembers.toSet()
        for (batch in amounts.entries.chunked(500)) {
            val inputs = batch.map { (payer, amount) ->
                val id = UUID.nameUUIDFromBytes("repayment:$operation:$payer".toByteArray(Charsets.UTF_8)).toString()
                CreateEntryRequest(group.id, request.creditorId, payer, JsonPrimitive(amount), request.description, id, "REPAYMENT")
            }
            persistEntriesLocked(inputs, actor, group, session, active, former)
        }
        amounts.size
    }
}
