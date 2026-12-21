package com.gauthierhien.split.logic

import com.gauthierhien.split.model.Entry
import com.gauthierhien.split.model.Person
import com.gauthierhien.split.model.Split
import com.gauthierhien.split.model.SplitData
import kotlin.math.absoluteValue

/** Who owes whom (spec section 5). */
object Balance {
    /** [debtor] owes [creditor] [cents]; null for both when even. */
    data class State(val debtor: Person?, val cents: Long) {
        val creditor: Person? get() = debtor?.other
        val even: Boolean get() = debtor == null
    }

    /**
     * The balance from A's side, in half-cents: positive, B owes A; negative, A owes B (rules 1 to
     * 4). A transfer counts as an expense paid entirely for the other person.
     */
    fun halfCents(entries: List<Entry>): Long = entries.sumOf { e ->
        val owed = if (e.split == Split.HALF) e.amountCents else 2 * e.amountCents
        if (e.payer == Person.A) owed else -owed
    }

    /** Truncated to the cent (rule 5): under a cent shows as even, and repaying what shows settles it. */
    fun of(entries: List<Entry>): State {
        val half = halfCents(entries)
        val cents = half.absoluteValue / 2
        if (cents == 0L) return State(null, 0)
        return State(if (half > 0) Person.B else Person.A, cents)
    }

    /** "Sam owes you €20.00", "You owe Sam €15.00", "You're even." (rule 6). */
    fun sentence(data: SplitData, me: Person): String {
        val state = of(data.entries)
        val debtor = state.debtor ?: return "You're even."
        val amount = Money.format(state.cents, data.currency)
        return if (debtor == me) "You owe ${data.nameFor(me.other, me)} $amount" else "${data.nameFor(debtor, me)} owes you $amount"
    }

    /** What SETTLE proposes (rule 7): the debtor repays the amount shown, or null when even. */
    fun settlement(entries: List<Entry>): State? = of(entries).takeUnless { it.even }
}
