package com.gauthierhien.split

import com.gauthierhien.split.logic.Balance
import com.gauthierhien.split.model.Entry
import com.gauthierhien.split.model.Kind
import com.gauthierhien.split.model.Person
import com.gauthierhien.split.model.PersonInfo
import com.gauthierhien.split.model.Split
import com.gauthierhien.split.model.SplitData
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BalanceTest {
    private var n = 0
    private fun e(cents: Long, payer: Person, split: Split = Split.HALF, kind: Kind = Kind.EXPENSE) =
        Entry("e${++n}", kind, "", cents, payer, if (kind == Kind.TRANSFER) Split.FULL else split, "2026-12-20")

    private fun data(vararg entries: Entry) = SplitData(
        people = listOf(PersonInfo(Person.A, "Alex", 1), PersonInfo(Person.B, "Sam", 1)),
        entries = entries.toList(),
    )

    @Test
    fun aHalfExpenseIsOwedByHalf() {
        val d = data(e(4000, Person.A))
        assertEquals(Balance.State(Person.B, 2000), Balance.of(d.entries))
        assertEquals("Sam owes you €20.00", Balance.sentence(d, Person.A))
        assertEquals("You owe Alex €20.00", Balance.sentence(d, Person.B))
    }

    @Test
    fun anExpenseForTheOtherIsOwedInFull() {
        val d = data(e(1500, Person.B, Split.FULL))
        assertEquals("You owe Sam €15.00", Balance.sentence(d, Person.A))
        assertEquals("Alex owes you €15.00", Balance.sentence(d, Person.B))
    }

    @Test
    fun aRepaymentLowersTheDebtAndCanReverseIt() {
        val d = data(e(4000, Person.A), e(2000, Person.B, kind = Kind.TRANSFER))
        assertTrue(Balance.of(d.entries).even)
        assertEquals("You're even.", Balance.sentence(d, Person.A))
        val over = data(e(4000, Person.A), e(2500, Person.B, kind = Kind.TRANSFER))
        assertEquals(Balance.State(Person.A, 500), Balance.of(over.entries))
    }

    @Test
    fun halfCentsAreTruncatedAndRepayingWhatShowsSettles() {
        val d = data(e(3, Person.A))
        assertEquals("Sam owes you €0.01", Balance.sentence(d, Person.A))
        val repaid = data(e(3, Person.A), e(1, Person.B, kind = Kind.TRANSFER))
        assertEquals("You're even.", Balance.sentence(repaid, Person.A))
        assertTrue(Balance.of(data(e(1, Person.B)).entries).even)
    }

    @Test
    fun settlementProposesTheDebtorAndTheAmountShown() {
        val d = data(e(4000, Person.A), e(1001, Person.B))
        val s = Balance.settlement(d.entries)!!
        assertEquals(Person.B, s.debtor)
        assertEquals(1499, s.cents)
        assertNull(Balance.settlement(data().entries))
    }

    @Test
    fun theCurrencyOnlyChangesTheSymbol() {
        val d = data(e(123456, Person.A, Split.FULL)).copy(currency = "USD")
        assertEquals("Sam owes you $1,234.56", Balance.sentence(d, Person.A))
    }
}
