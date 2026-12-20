package com.gauthierhien.split.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/*
 * Sync clocks are epoch milliseconds from a hybrid clock (the one of Shopping List): each change
 * gets max(now, highest clock seen + 1), so an edit made after seeing the other phone's change
 * always wins, even when the two clocks disagree. 0 means "never changed".
 */

/** The two people of the group. Each phone knows which one it is (`me`, kept in its DataStore). */
@Serializable
enum class Person {
    @SerialName("a") A,
    @SerialName("b") B;

    val other: Person get() = if (this == A) B else A
}

@Serializable
enum class Kind {
    @SerialName("expense") EXPENSE,
    /** A repayment from [Entry.payer] to the other person. */
    @SerialName("transfer") TRANSFER,
}

@Serializable
enum class Split {
    /** Shared half and half. */
    @SerialName("half") HALF,
    /** Paid entirely for the other person ("For the other"). Always the case for a transfer. */
    @SerialName("full") FULL,
}

@Serializable
data class PersonInfo(
    val id: Person,
    val name: String,
    /** Sync: when [name] last changed. */
    val nameAt: Long = 0,
)

/** One expense or repayment, as stored in data.json (spec section 4). */
@Serializable
data class Entry(
    val id: String,
    val kind: Kind = Kind.EXPENSE,
    /** Optional; blank shows as "Expense" or "Repayment". */
    val label: String = "",
    /** Hundredths of the currency, 1..[MAX_AMOUNT]. */
    val amountCents: Long,
    val payer: Person,
    val split: Split = Split.HALF,
    /** Local date, `YYYY-MM-DD`. */
    val date: String,
    /** Sync: when the entry last changed. */
    val updatedAt: Long = 0,
) {
    companion object {
        const val MAX_AMOUNT = 99_999_999L
        const val MAX_LABEL = 60
    }
}

/** A deleted entry, kept 30 days so the other phone learns about it, then purged. */
@Serializable
data class Tombstone(val id: String, val deletedAt: Long)

/** Everything the group shares, in one file. */
@Serializable
data class SplitData(
    val version: Int = VERSION,
    val people: List<PersonInfo> = DEFAULT_PEOPLE,
    /** ISO 4217 code of a currency with two decimals. */
    val currency: String = DEFAULT_CURRENCY,
    val currencyAt: Long = 0,
    val entries: List<Entry> = emptyList(),
    val deleted: List<Tombstone> = emptyList(),
    /** Sync: the highest clock this phone has seen. */
    val clock: Long = 0,
) {
    fun name(person: Person): String =
        people.firstOrNull { it.id == person }?.name ?: DEFAULT_PEOPLE.first { it.id == person }.name

    /**
     * The name to show on the phone of [me]. A name nobody set (date 0) reads from that phone's
     * side: "Me" for its own person, "Other" for the other one. Otherwise the phone that scanned
     * a code would read "You owe Me" until someone sets the names.
     */
    fun nameFor(person: Person, me: Person): String {
        val info = people.firstOrNull { it.id == person }
        if (info != null && info.nameAt > 0) return info.name
        return if (person == me) "Me" else "Other"
    }

    companion object {
        const val VERSION = 1
        const val DEFAULT_CURRENCY = "EUR"
        const val MAX_NAME = 20
        val DEFAULT_PEOPLE = listOf(PersonInfo(Person.A, "Me"), PersonInfo(Person.B, "Other"))
    }
}

/**
 * Entry ids: 96 random bits in base64url (16 characters). Short, because they are most of what
 * the relay stores, and still far from any collision between two phones. Older ids of any form
 * stay valid.
 */
object Ids {
    private val random = java.security.SecureRandom()

    fun random(): String {
        val bytes = ByteArray(12).also(random::nextBytes)
        return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }
}
