package com.hisab.server.features.ledger

import com.hisab.server.plugins.RequestFailure
import org.junit.Assert.assertEquals
import org.junit.Test
import java.math.BigDecimal

class SplitExpenseTest {
    @Test fun splitPreservesEveryThousandthIncludingThePayersOwnShare() {
        val shares = (0 until 1002).map { splitUnits(BigDecimal("1002.001"), 1002, it) }
        assertEquals(1_002_001L, shares.sum())
        assertEquals(1001L, shares.first())
        assertEquals(1000L, shares.last())
        assertEquals(1_001_000L, shares.drop(1).sum())
    }
    @Test(expected = RequestFailure::class)
    fun rejectsATotalThatCannotGiveEachMemberOneThousandth() {
        splitUnits(BigDecimal("0.001"), 2, 0)
    }
    @Test fun membershipFingerprintIsOrderIndependentAndSharedWithAndroid() {
        assertEquals("0473ef2dc0d324ab659d3580c1134e9d812035905c4781fdd6d529b0c6860e13", membershipHash(listOf("b", "a", "b")))
    }
}
