package com.hisab.server.features.ledger

import com.hisab.server.plugins.RequestFailure
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.math.BigDecimal

class FinancialCommandTest {
    @Test
    fun exactLedgerAmountNormalizesValidValuesAndRejectsMalformedOnes() {
        assertEquals(BigDecimal("0.001"), exactLedgerAmount(JsonPrimitive("0.001")))
        assertEquals(BigDecimal("12.300"), exactLedgerAmount(JsonPrimitive(12.3)))
        assertEquals(BigDecimal("1000000000.000"), exactLedgerAmount(JsonPrimitive("1000000000")))

        for (invalid in listOf(
            JsonPrimitive("0"),
            JsonPrimitive("-5"),
            JsonPrimitive("1000000000.001"),
            JsonPrimitive("1.2345"),
            JsonPrimitive("NaN"),
            JsonPrimitive("not-a-number"),
            JsonPrimitive("1".repeat(65))
        )) {
            assertThrows(RequestFailure::class.java) { exactLedgerAmount(invalid) }
        }
    }

    @Test
    fun ledgerFingerprintChangesWhenInputsChange() {
        val base = ledgerFingerprint(listOf("group-1", "creditor-1", "Dinner", "debtor-1", "10.000"))
        assertEquals(base, ledgerFingerprint(listOf("group-1", "creditor-1", "Dinner", "debtor-1", "10.000")))
        assertNotEquals(base, ledgerFingerprint(listOf("group-1", "creditor-1", "Dinner", "debtor-1", "10.001")))
        assertNotEquals(base, ledgerFingerprint(listOf("group-1", "creditor-1", "Lunch", "debtor-1", "10.000")))
    }
}
