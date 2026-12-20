package com.gauthierhien.split.logic

import com.gauthierhien.split.model.Entry
import com.gauthierhien.split.model.Kind
import com.gauthierhien.split.model.Person
import com.gauthierhien.split.model.Split
import com.gauthierhien.split.model.SplitData
import java.time.LocalDate

/** What the add, edit and settle screens hand to the repository. */
data class Draft(
    val kind: Kind = Kind.EXPENSE,
    val label: String = "",
    val amountCents: Long,
    val payer: Person,
    val split: Split = Split.HALF,
    /** `YYYY-MM-DD`. */
    val date: String,
)

object Entries {
    /** Newest date first, then the latest change first (rule 10). */
    fun feed(data: SplitData): List<Entry> =
        data.entries.sortedWith(compareByDescending<Entry> { it.date }.thenByDescending { it.updatedAt }.thenBy { it.id })

    /** "Expense" or "Repayment" for a blank label. */
    fun title(entry: Entry): String =
        entry.label.ifBlank { if (entry.kind == Kind.TRANSFER) "Repayment" else "Expense" }

    /** "You paid, 50/50", "Sam paid, for you", "You repaid Sam" (spec 6.1). */
    fun detail(data: SplitData, entry: Entry, me: Person): String {
        val payer = if (entry.payer == me) "You" else data.nameFor(entry.payer, me)
        if (entry.kind == Kind.TRANSFER) {
            val to = if (entry.payer == me) data.nameFor(me.other, me) else "you"
            return "$payer repaid $to"
        }
        val split = when {
            entry.split == Split.HALF -> "50/50"
            entry.payer == me -> "for ${data.nameFor(me.other, me)}"
            else -> "for you"
        }
        return "$payer paid, $split"
    }

    /** One line, single spaces, at most [max] characters; null when blank. */
    fun clean(text: String, max: Int): String? =
        text.trim().replace(Regex("\\s+"), " ").take(max).trim().ifEmpty { null }

    /** A draft the rules accept (rule 9), cleaned; null when its amount or date is invalid. */
    fun validate(draft: Draft): Draft? {
        if (draft.amountCents !in 1..Entry.MAX_AMOUNT) return null
        if (!DATE.matches(draft.date) || runCatching { LocalDate.parse(draft.date) }.isFailure) return null
        val split = if (draft.kind == Kind.TRANSFER) Split.FULL else draft.split
        return draft.copy(label = clean(draft.label, Entry.MAX_LABEL).orEmpty(), split = split)
    }

    private val DATE = Regex("^\\d{4}-\\d{2}-\\d{2}$")
}
