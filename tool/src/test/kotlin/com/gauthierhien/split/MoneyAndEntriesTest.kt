package com.gauthierhien.split

import com.gauthierhien.split.logic.Draft
import com.gauthierhien.split.logic.Entries
import com.gauthierhien.split.logic.Money
import com.gauthierhien.split.model.Entry
import com.gauthierhien.split.model.Kind
import com.gauthierhien.split.model.Person
import com.gauthierhien.split.model.PersonInfo
import com.gauthierhien.split.model.Split
import com.gauthierhien.split.model.SplitData
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MoneyAndEntriesTest {
    @Test
    fun parsesWhatTheKeypadTypes() {
        assertEquals(1200, Money.parse("12"))
        assertEquals(1250, Money.parse("12.5"))
        assertEquals(7, Money.parse("0.07"))
        assertEquals(1200, Money.parse("12."))
        assertEquals(99_999_999, Money.parse("999999.99"))
        for (bad in listOf("", "0", "0.00", ".5", "1.234", "1000000", "-3", "1,5", "abc")) assertNull(Money.parse(bad), bad)
        assertEquals("12.50", Money.toInput(1250))
    }

    @Test
    fun formatsInTheUsLocale() {
        assertEquals("€1,234.56", Money.format(123456, "EUR"))
        assertEquals("£0.07", Money.format(7, "GBP"))
        assertTrue(Money.isSupported("CHF"))
        assertFalse(Money.isSupported("JPY"))
        assertFalse(Money.isSupported("XXX1"))
        assertEquals(Money.COMMON, Money.currencies().take(6))
        assertFalse("JPY" in Money.currencies())
    }

    @Test
    fun theFeedIsNewestFirst() {
        val d = SplitData(
            entries = listOf(
                Entry("1", amountCents = 1, payer = Person.A, date = "2026-12-18", updatedAt = 5),
                Entry("2", amountCents = 1, payer = Person.A, date = "2026-12-20", updatedAt = 1),
                Entry("3", amountCents = 1, payer = Person.A, date = "2026-12-20", updatedAt = 9),
            ),
        )
        assertEquals(listOf("3", "2", "1"), Entries.feed(d).map { it.id })
    }

    @Test
    fun describesEachEntry() {
        val d = SplitData(people = listOf(PersonInfo(Person.A, "Alex", 1), PersonInfo(Person.B, "Sam", 1)))
        fun entry(payer: Person, split: Split = Split.HALF, kind: Kind = Kind.EXPENSE, label: String = "") =
            Entry("x", kind, label, 100, payer, split, "2026-12-20")
        assertEquals("Expense", Entries.title(entry(Person.A)))
        assertEquals("Repayment", Entries.title(entry(Person.A, kind = Kind.TRANSFER)))
        assertEquals("Dinner", Entries.title(entry(Person.A, label = "Dinner")))
        assertEquals("You paid, 50/50", Entries.detail(d, entry(Person.A), Person.A))
        assertEquals("Sam paid, for you", Entries.detail(d, entry(Person.B, Split.FULL), Person.A))
        assertEquals("You paid, for Sam", Entries.detail(d, entry(Person.A, Split.FULL), Person.A))
        assertEquals("You repaid Sam", Entries.detail(d, entry(Person.A, kind = Kind.TRANSFER), Person.A))
        assertEquals("Alex repaid you", Entries.detail(d, entry(Person.A, kind = Kind.TRANSFER), Person.B))
    }

    @Test
    fun validatesDrafts() {
        val ok = Draft(label = "  Dinner   out ", amountCents = 100, payer = Person.A, date = "2026-12-20")
        assertEquals("Dinner out", Entries.validate(ok)!!.label)
        assertNull(Entries.validate(ok.copy(amountCents = 0)))
        assertNull(Entries.validate(ok.copy(amountCents = Entry.MAX_AMOUNT + 1)))
        assertNull(Entries.validate(ok.copy(date = "2026-02-30")))
        assertEquals(Split.FULL, Entries.validate(ok.copy(kind = Kind.TRANSFER))!!.split)
        assertEquals(Entry.MAX_LABEL, Entries.validate(ok.copy(label = "x".repeat(100)))!!.label.length)
    }
}

class AmountEntryTest {
    private fun typed(keys: String) = keys.fold(com.gauthierhien.split.logic.AmountEntry()) { e, k -> if (k == '<') e.erase() else e.type(k) }

    @Test
    fun typesLikeTheSubscriptionsKeypad() {
        assertEquals("12.5", typed("12.5").text)
        assertEquals("0.07", typed(".07").text)
        assertEquals("12.34", typed("12.345").text)
        assertEquals("123456", typed("1234567").text)
        assertEquals("7", typed("07").text)
        assertEquals("1.", typed("1..").text)
        assertEquals("1", typed("12<").text)
        assertEquals(1250L, typed("12.5").cents)
        assertNull(typed("0.0").cents)
        assertNull(typed("").cents)
        assertEquals(99_999_999L, typed("999999.99").cents)
    }
}
