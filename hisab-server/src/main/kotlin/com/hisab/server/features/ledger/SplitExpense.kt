package com.hisab.server.features.ledger

import com.hisab.server.plugins.RequestFailure
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive
import java.math.BigDecimal
import java.util.UUID

@Serializable
data class SplitExpenseRequest(val groupId: String, val amount: JsonPrimitive, val description: String,
    val clientOperationId: String, val membershipHash: String)

internal fun membershipHash(members: List<String>): String = ledgerFingerprint(members.distinct().sorted())

internal fun splitUnits(total: BigDecimal, memberCount: Int, index: Int): Long {
    if (total.signum() <= 0 || total > BigDecimal("1000000000") || total.stripTrailingZeros().scale() > 3 ||
        memberCount < 2 || index !in 0 until memberCount) {
        throw RequestFailure(HttpStatusCode.BadRequest, "Invalid split expense")
    }
    val units = total.movePointRight(3).longValueExact()
    if (units < memberCount) throw RequestFailure(HttpStatusCode.BadRequest, "The amount is too small to split among all members")
    return units / memberCount + if (index < units % memberCount) 1 else 0
}

internal suspend fun splitExpense(request: SplitExpenseRequest, actor: String): FinancialCommandResult {
    val amount = exactLedgerAmount(request.amount)
    if (request.description.length > 500 || !Regex("[a-f0-9]{64}").matches(request.membershipHash)) {
        throw RequestFailure(HttpStatusCode.BadRequest, "Invalid split expense")
    }
    val fingerprint = ledgerFingerprint(listOf(request.groupId, amount.toPlainString(), request.description, request.membershipHash))
    return financialCommand("split", actor, request.groupId, request.clientOperationId, fingerprint) { session, group, operation ->
        val members = group.members.distinct()
        val active = members.toSet()
        val former = group.exMembers.toSet()
        if (membershipHash(members) != request.membershipHash) throw RequestFailure(HttpStatusCode.Conflict, "Membership changed. Reload this Hisab before splitting")
        splitUnits(amount, members.size, 0)
        // Bounded writes share this one transaction and group lock. No partial split can commit.
        for (start in members.indices step 500) {
            val inputs = (start until minOf(start + 500, members.size)).filter { members[it] != actor }.map { index ->
                val id = UUID.nameUUIDFromBytes("$operation:${members[index]}".toByteArray(Charsets.UTF_8)).toString()
                CreateEntryRequest(group.id, members[index], actor,
                    JsonPrimitive(BigDecimal.valueOf(splitUnits(amount, members.size, index), 3)), request.description, id)
            }
            if (inputs.isNotEmpty()) persistEntriesLocked(inputs, actor, group, session, active, former)
        }
        members.size - 1
    }
}
