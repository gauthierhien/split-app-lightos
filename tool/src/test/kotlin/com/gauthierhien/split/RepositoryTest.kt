package com.gauthierhien.split

import com.gauthierhien.split.logic.Draft
import com.gauthierhien.split.model.Kind
import com.gauthierhien.split.model.Person
import com.gauthierhien.split.model.Split
import com.gauthierhien.split.store.FileIo
import com.gauthierhien.split.store.Repository
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class MapIo(val files: MutableMap<String, String> = mutableMapOf()) : FileIo {
    override fun read(path: String) = files[path]
    override fun write(path: String, text: String) {
        files[path] = text
    }
    override fun delete(path: String) {
        files.remove(path)
    }
}

class RepositoryTest {
    private var now = Instant.parse("2026-12-20T10:00:00Z")
    private fun repo(io: MapIo): Repository {
        var n = 0
        return Repository(io, clock = { now }, newId = { "id${++n}" })
    }

    private val dinner = Draft(label = "Dinner", amountCents = 4000, payer = Person.A, date = "2026-12-20")

    @Test
    fun roundTripsThroughTheFile() {
        val io = MapIo()
        val repo = repo(io)
        repo.add(dinner)
        repo.add(dinner.copy(kind = Kind.TRANSFER, label = "", amountCents = 2000, payer = Person.B))
        assertTrue(repo.rename(Person.A, "Alex"))
        assertTrue(repo.setCurrency("USD"))
        val text = io.files.getValue(Repository.FILE)
        assertTrue(text.contains("\"version\": 1"))
        assertTrue(text.contains("\"payer\": \"b\""))

        val reopened = repo(io).data.value
        assertEquals(2, reopened.entries.size)
        assertEquals(Split.FULL, reopened.entries[1].split)
        assertEquals("Alex", reopened.name(Person.A))
        assertEquals("Other", reopened.name(Person.B))
        assertEquals("USD", reopened.currency)
    }

    @Test
    fun refusesWhatTheRulesRefuse() {
        val repo = repo(MapIo())
        assertNull(repo.add(dinner.copy(amountCents = 0)))
        assertFalse(repo.rename(Person.B, "   "))
        assertEquals("Other", repo.data.value.name(Person.B))
        assertFalse(repo.setCurrency("JPY"))
        assertTrue(repo.rename(Person.B, "Samantha-Alexandra Smith"))
        assertEquals("Samantha-Alexandra S", repo.data.value.name(Person.B))
    }

    @Test
    fun everyEditIsDatedWithAHybridClock() {
        val io = MapIo()
        val repo = repo(io)
        val e = repo.add(dinner)!!
        val first = e.updatedAt
        assertEquals(now.toEpochMilli(), first)
        // The clock stands still (or goes back): the next edit still gets a later date.
        now = now.minusSeconds(60)
        assertTrue(repo.update(e.id, dinner.copy(payer = Person.B)))
        val second = repo.find(e.id)!!.updatedAt
        assertEquals(first + 1, second)
        repo.delete(e.id)
        assertNull(repo.find(e.id))
        assertEquals(second + 1, repo.data.value.deleted.single().deletedAt)
        assertEquals(second + 1, repo.data.value.clock)
    }

    @Test
    fun anUnchangedUpdateDoesNothing() {
        val repo = repo(MapIo())
        val e = repo.add(dinner)!!
        var changes = 0
        repo.onLocalChange = { changes++ }
        assertTrue(repo.update(e.id, dinner))
        assertEquals(0, changes)
        assertFalse(repo.update("missing", dinner))
        assertFalse(repo.update(e.id, dinner.copy(amountCents = -1)))
    }

    @Test
    fun anUnreadableFileIsSetAsideAndTheToolStartsEmpty() {
        val io = MapIo(mutableMapOf(Repository.FILE to "{ not json"))
        val repo = repo(io)
        assertTrue(repo.data.value.entries.isEmpty())
        assertEquals("{ not json", io.files["${Repository.FILE}.bad"])
        assertNull(io.files[Repository.FILE])
    }

    @Test
    fun aHandEditedFileIsCleanedUpAndOldTombstonesGo() {
        val io = MapIo(
            mutableMapOf(
                Repository.FILE to """
                {"version":1,"currency":"JPY","people":[{"id":"a","name":"  "}],
                 "entries":[
                   {"id":"1","amountCents":100,"payer":"a","date":"2026-12-20","updatedAt":7},
                   {"id":"1","amountCents":200,"payer":"a","date":"2026-12-20"},
                   {"id":"2","amountCents":0,"payer":"b","date":"2026-12-20"},
                   {"id":"3","kind":"transfer","split":"half","amountCents":5,"payer":"b","date":"2026-12-19"}],
                 "deleted":[{"id":"old","deletedAt":1},{"id":"new","deletedAt":${now.toEpochMilli()}}]}
                """.trimIndent(),
            ),
        )
        val data = repo(io).data.value
        assertEquals(listOf("1", "3"), data.entries.map { it.id })
        assertEquals(100, data.entries[0].amountCents)
        assertEquals(Split.FULL, data.entries[1].split)
        assertEquals("EUR", data.currency)
        assertEquals("Me", data.name(Person.A))
        assertEquals(listOf("new"), data.deleted.map { it.id })
        assertEquals(now.toEpochMilli(), data.clock)
    }

    @Test
    fun reloadPicksUpARestoredBackup() {
        val io = MapIo()
        val repo = repo(io)
        val backup = run { repo.add(dinner); io.files.getValue(Repository.FILE) }
        repo.add(dinner.copy(label = "Taxi"))
        io.files[Repository.FILE] = backup
        repo.reload()
        assertEquals(listOf("Dinner"), repo.data.value.entries.map { it.label })
    }
}
