package com.gauthierhien.split.logic

import com.gauthierhien.split.model.Entry
import com.gauthierhien.split.model.Person
import com.gauthierhien.split.model.PersonInfo
import com.gauthierhien.split.model.SplitData
import com.gauthierhien.split.model.Tombstone

/**
 * The merge of two phones' data (spec 7.1). Pure and symmetric: merge(a, b) == merge(b, a), so
 * both phones converge on the same state whatever the order of the syncs.
 */
object Sync {
    fun merge(local: SplitData, remote: SplitData): SplitData {
        val deleted = (local.deleted + remote.deleted)
            .groupBy { it.id }
            .map { (_, ts) -> ts.maxBy { it.deletedAt } }
            .sortedBy { it.id }
        val deletedAt = deleted.associate { it.id to it.deletedAt }
        val entries = (local.entries + remote.entries)
            .groupBy { it.id }
            .map { (_, es) -> es.reduce(::newer) }
            // A deletion wins over the edits made before it, loses to the ones made after it.
            .filter { e -> deletedAt[e.id]?.let { it < e.updatedAt } ?: true }
            .sortedBy { it.id }
        // An entry edited after its deletion comes back: its tombstone goes.
        val live = entries.map { it.id }.toSet()
        val people = Person.entries.map { p -> newerName(info(local, p), info(remote, p)) }
        val (currency, currencyAt) = when {
            local.currencyAt != remote.currencyAt ->
                if (local.currencyAt > remote.currencyAt) local.currency to local.currencyAt else remote.currency to remote.currencyAt
            else -> maxOf(local.currency, remote.currency) to local.currencyAt
        }
        return SplitData(
            people = people,
            currency = currency,
            currencyAt = currencyAt,
            entries = entries,
            deleted = deleted.filter { it.id !in live },
            clock = maxOf(local.clock, remote.clock),
        )
    }

    /** What both phones must agree on: everything but this phone's clock and the order of rows. */
    fun shared(data: SplitData): SplitData =
        data.copy(
            version = SplitData.VERSION,
            people = Person.entries.map { info(data, it) },
            entries = data.entries.sortedBy { it.id },
            deleted = data.deleted.sortedBy { it.id },
            clock = 0,
        )

    /** Drops tombstones older than [days] days. */
    fun purge(data: SplitData, now: Long, days: Long = 30): SplitData {
        val cutoff = now - days * DAY_MS
        val kept = data.deleted.filter { it.deletedAt >= cutoff }
        return if (kept.size == data.deleted.size) data else data.copy(deleted = kept)
    }

    /**
     * The phone that scans a code becomes the other person of the one that showed it (spec 7.3).
     * When it was that same person, its own entries change sides first, so "I paid" stays true.
     */
    fun swapPeople(data: SplitData): SplitData =
        data.copy(
            people = data.people.map { it.copy(id = it.id.other) },
            entries = data.entries.map { it.copy(payer = it.payer.other) },
        )

    /** The latest version of an entry; equal dates are settled on the content, the same on both phones. */
    private fun newer(a: Entry, b: Entry): Entry = when {
        a.updatedAt != b.updatedAt -> if (a.updatedAt > b.updatedAt) a else b
        else -> if (key(a) >= key(b)) a else b
    }

    private fun newerName(a: PersonInfo, b: PersonInfo): PersonInfo = when {
        a.nameAt != b.nameAt -> if (a.nameAt > b.nameAt) a else b
        else -> if (a.name >= b.name) a else b
    }

    private fun info(data: SplitData, p: Person): PersonInfo =
        data.people.firstOrNull { it.id == p } ?: SplitData.DEFAULT_PEOPLE.first { it.id == p }

    private fun key(e: Entry) = listOf(e.kind, e.label, e.amountCents, e.payer, e.split, e.date).joinToString("\u0000")

    private const val DAY_MS = 86_400_000L
}
