package com.gauthierhien.split

import com.gauthierhien.split.logic.Sync
import com.gauthierhien.split.model.Entry
import com.gauthierhien.split.model.Person
import com.gauthierhien.split.model.PersonInfo
import com.gauthierhien.split.model.Split
import com.gauthierhien.split.model.SplitData
import com.gauthierhien.split.model.Tombstone
import kotlin.test.Test
import kotlin.test.assertEquals

class SyncTest {
    private fun e(id: String, at: Long, cents: Long = 100, payer: Person = Person.A) =
        Entry(id, amountCents = cents, payer = payer, date = "2026-12-20", updatedAt = at)

    private fun both(a: SplitData, b: SplitData): SplitData {
        val ab = Sync.merge(a, b)
        assertEquals(ab, Sync.merge(b, a), "the merge is symmetric")
        return ab
    }

    @Test
    fun entriesFromBothSidesAreKeptAndTheLatestVersionWins() {
        val a = SplitData(entries = listOf(e("1", 10, 100), e("2", 5)), clock = 10)
        val b = SplitData(entries = listOf(e("1", 20, 900), e("3", 7)), clock = 20)
        val m = both(a, b)
        assertEquals(listOf("1", "2", "3"), m.entries.map { it.id })
        assertEquals(900, m.entries[0].amountCents)
        assertEquals(20, m.clock)
    }

    @Test
    fun equalDatesAreSettledTheSameWayOnBothSides() {
        val m = both(SplitData(entries = listOf(e("1", 10, 100))), SplitData(entries = listOf(e("1", 10, 200))))
        assertEquals(200, m.entries.single().amountCents)
    }

    @Test
    fun aDeletionWinsOverEarlierEditsAndLosesToLaterOnes() {
        val edited = SplitData(entries = listOf(e("1", 10), e("2", 30)))
        val deleted = SplitData(deleted = listOf(Tombstone("1", 20), Tombstone("2", 20)))
        val m = both(edited, deleted)
        // 1 was deleted after its last edit: gone. 2 was edited after its deletion: back.
        assertEquals(listOf("2"), m.entries.map { it.id })
        assertEquals(listOf("1"), m.deleted.map { it.id })
    }

    @Test
    fun namesAndCurrencyFollowTheLatestChange() {
        val a = SplitData(people = listOf(PersonInfo(Person.A, "Alex", 5), PersonInfo(Person.B, "Other", 0)), currency = "USD", currencyAt = 9)
        val b = SplitData(people = listOf(PersonInfo(Person.A, "Al", 3), PersonInfo(Person.B, "Sam", 4)), currency = "GBP", currencyAt = 2)
        val m = both(a, b)
        assertEquals("Alex", m.name(Person.A))
        assertEquals("Sam", m.name(Person.B))
        assertEquals("USD", m.currency)
    }

    @Test
    fun swappingPeopleKeepsWhoPaidWhat() {
        val d = SplitData(
            people = listOf(PersonInfo(Person.A, "Sam", 3), PersonInfo(Person.B, "Other", 0)),
            entries = listOf(e("1", 1, payer = Person.A).copy(split = Split.FULL)),
        )
        val s = Sync.swapPeople(d)
        assertEquals("Sam", s.name(Person.B))
        assertEquals(Person.B, s.entries.single().payer)
        assertEquals(d, Sync.swapPeople(s))
    }

    @Test
    fun oldTombstonesArePurged() {
        val now = 100L * 86_400_000L
        val d = SplitData(deleted = listOf(Tombstone("old", now - 31L * 86_400_000L), Tombstone("new", now - 86_400_000L)))
        assertEquals(listOf("new"), Sync.purge(d, now).deleted.map { it.id })
    }
}

class BlobSizeTest {
    @Test
    fun twoThousandEntriesFitTheRelayLimit() {
        val labels = listOf("Groceries", "Dinner", "Rent", "Taxi", "Cinema", "Pharmacy", "Coffee", "Train tickets")
        val entries = (1..2000).map { i ->
            Entry(
                id = com.gauthierhien.split.model.Ids.random(),
                label = labels[i % labels.size],
                amountCents = 100L + (i * 7919L) % 20000,
                payer = if (i % 3 == 0) Person.B else Person.A,
                split = if (i % 5 == 0) Split.FULL else Split.HALF,
                date = "2026-%02d-%02d".format(1 + i % 12, 1 + i % 28),
                updatedAt = 1_766_000_000_000L + i * 60_000L,
            )
        }
        val data = SplitData(entries = entries, clock = 1_767_000_000_000L)
        val size = com.gauthierhien.split.share.Sharing.seal(com.gauthierhien.split.share.ShareLink.create(Person.A), data).size
        println("2000 entries sealed: $size bytes")
        kotlin.test.assertTrue(size < 64 * 1024, "sealed size $size")
    }
}
