package com.gauthierhien.split.store

import com.gauthierhien.split.logic.Draft
import com.gauthierhien.split.logic.Entries
import com.gauthierhien.split.logic.Money
import com.gauthierhien.split.logic.Sync
import com.gauthierhien.split.model.Entry
import com.gauthierhien.split.model.Ids
import com.gauthierhien.split.model.Person
import com.gauthierhien.split.model.PersonInfo
import com.gauthierhien.split.model.SplitData
import com.gauthierhien.split.model.Tombstone
import java.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json

/** The few file operations the repository needs; LightFileShare on the phone, a map in tests. */
interface FileIo {
    fun read(path: String): String?
    /** Replaces the file atomically (temporary file, then rename). */
    fun write(path: String, text: String)
    fun delete(path: String)
}

/**
 * data.json under `files/shared/split/`, visible and backed up by the Tool Manager. A file that
 * can't be read is renamed `.bad` and the tool starts empty, like To-do and Shopping List.
 * Every local edit is dated with the hybrid clock, for the merge with the other phone (S3).
 */
class Repository(
    private val io: FileIo,
    private val clock: () -> Instant = Instant::now,
    private val newId: () -> String = Ids::random,
) {
    private val _data = MutableStateFlow(load())

    /** Called after each local edit (not after a merge): sharing sends it to the other phone. */
    @Volatile var onLocalChange: (() -> Unit)? = null
    val data: StateFlow<SplitData> = _data.asStateFlow()

    fun find(id: String): Entry? = _data.value.entries.firstOrNull { it.id == id }

    /** The new entry, or null when the draft breaks a rule (rule 9). */
    @Synchronized
    fun add(draft: Draft): Entry? {
        val valid = Entries.validate(draft) ?: return null
        val data = _data.value
        val at = tick(data)
        val entry = Entry(
            id = newId(), kind = valid.kind, label = valid.label, amountCents = valid.amountCents,
            payer = valid.payer, split = valid.split, date = valid.date, updatedAt = at,
        )
        commit(data.copy(entries = data.entries + entry, clock = at))
        return entry
    }

    /** False when the entry is gone or the draft breaks a rule. Its kind never changes. */
    @Synchronized
    fun update(id: String, draft: Draft): Boolean {
        val data = _data.value
        val old = data.entries.firstOrNull { it.id == id } ?: return false
        val valid = Entries.validate(draft.copy(kind = old.kind)) ?: return false
        val next = old.copy(
            label = valid.label, amountCents = valid.amountCents, payer = valid.payer,
            split = valid.split, date = valid.date,
        )
        if (next == old) return true
        val at = tick(data)
        commit(data.copy(entries = data.entries.map { if (it.id == id) next.copy(updatedAt = at) else it }, clock = at))
        return true
    }

    @Synchronized
    fun delete(id: String) {
        val data = _data.value
        if (data.entries.none { it.id == id }) return
        val at = tick(data)
        commit(
            data.copy(
                entries = data.entries.filterNot { it.id == id },
                deleted = data.deleted.filterNot { it.id == id } + Tombstone(id, at),
                clock = at,
            ),
        )
    }

    /** False when [name] is blank (the old name is kept); longer names are cut (rule 13). */
    @Synchronized
    fun rename(person: Person, name: String): Boolean {
        val clean = Entries.clean(name, SplitData.MAX_NAME) ?: return false
        val data = _data.value
        val current = data.people.firstOrNull { it.id == person }
        if (current != null && current.nameAt > 0 && current.name == clean) return true
        val at = tick(data)
        val people = Person.entries.map { p ->
            if (p == person) PersonInfo(p, clean, at)
            else data.people.firstOrNull { it.id == p } ?: PersonInfo(p, data.name(p))
        }
        commit(data.copy(people = people, clock = at))
        return true
    }

    /** False for a code that isn't a two-decimal currency. Nothing is converted (rule 12). */
    @Synchronized
    fun setCurrency(code: String): Boolean {
        if (!Money.isSupported(code)) return false
        val data = _data.value
        if (data.currency == code) return true
        val at = tick(data)
        commit(data.copy(currency = code, currencyAt = at, clock = at))
        return true
    }

    /**
     * Folds the other phone's state into this one (spec 7.1), without dating anything: the merged
     * state is what both phones converge to. Returns the merged state.
     */
    @Synchronized
    fun mergeRemote(remote: SplitData): SplitData {
        val merged = Sync.purge(Sync.merge(_data.value, remote), clock().toEpochMilli())
        if (merged != _data.value) save(merged)
        return merged
    }

    /**
     * Before joining a group (spec 7.3): [swap] moves this phone's own entries to the other side
     * when it was the person the code belongs to, and its names and currency give way to the
     * group's: the names go back to the defaults, the same on both phones, and the currency's date
     * is reset, so the group's always win the merge. (Swapped names kept at date 0 would tie with
     * the group's defaults and could end up as "Other" twice.)
     */
    @Synchronized
    fun prepareJoin(swap: Boolean) {
        val data = _data.value.let { if (swap) Sync.swapPeople(it) else it }
        val next = data.copy(people = SplitData.DEFAULT_PEOPLE, currencyAt = 0)
        if (next != _data.value) save(next)
    }

    /** Rereads the file, e.g. after the Tool Manager restored a backup. */
    @Synchronized
    fun reload() {
        _data.value = load()
    }

    /** max(now, highest clock seen + 1). */
    private fun tick(data: SplitData): Long = maxOf(clock().toEpochMilli(), data.clock + 1)

    private fun commit(next: SplitData) {
        if (next != _data.value) {
            save(next)
            onLocalChange?.invoke()
        }
    }

    private fun save(next: SplitData) {
        io.write(FILE, json.encodeToString(SplitData.serializer(), next))
        _data.value = next
    }

    private fun load(): SplitData {
        val text = io.read(FILE) ?: return SplitData()
        return runCatching { repair(json.decodeFromString(SplitData.serializer(), text)) }.getOrElse {
            // Keep the bytes for a human to look at, and start afresh.
            io.write("$FILE.bad", text)
            io.delete(FILE)
            SplitData()
        }
    }

    /** A hand-edited file may hold invalid or duplicated rows: keep the valid first of each id. */
    private fun repair(data: SplitData): SplitData {
        val entries = data.entries.mapNotNull { e ->
            val valid = Entries.validate(Draft(e.kind, e.label, e.amountCents, e.payer, e.split, e.date)) ?: return@mapNotNull null
            e.copy(label = valid.label, split = valid.split)
        }.distinctBy { it.id }
        val people = Person.entries.map { p ->
            val info = data.people.firstOrNull { it.id == p }
            val name = info?.let { Entries.clean(it.name, SplitData.MAX_NAME) }
            if (info != null && name != null) info.copy(name = name) else SplitData.DEFAULT_PEOPLE.first { it.id == p }
        }
        val currency = data.currency.takeIf(Money::isSupported) ?: SplitData.DEFAULT_CURRENCY
        val highest = (entries.map { it.updatedAt } + data.deleted.map { it.deletedAt } + people.map { it.nameAt } + data.currencyAt + data.clock).max()
        val repaired = data.copy(
            people = people, currency = currency, entries = entries,
            deleted = data.deleted.distinctBy { it.id }, clock = highest,
        )
        return Sync.purge(repaired, clock().toEpochMilli(), TOMBSTONE_DAYS)
    }

    companion object {
        const val DIR = "split"
        const val FILE = "$DIR/data.json"
        const val TOMBSTONE_DAYS = 30L

        val json = Json {
            ignoreUnknownKeys = true
            prettyPrint = true
            explicitNulls = false
            encodeDefaults = true
        }

        /**
         * What goes to the relay: one line, and without the fields left at their default (a 50/50
         * expense with no label), which both phones read back the same. 2,000 entries fit the
         * relay's 64 KiB this way.
         */
        val compactJson = Json(json) { prettyPrint = false; encodeDefaults = false }
    }
}
