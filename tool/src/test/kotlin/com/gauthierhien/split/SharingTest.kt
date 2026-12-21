package com.gauthierhien.split

import com.gauthierhien.split.logic.Balance
import com.gauthierhien.split.logic.Draft
import com.gauthierhien.split.logic.Sync
import com.gauthierhien.split.model.Person
import com.gauthierhien.split.share.Me
import com.gauthierhien.split.share.PutResult
import com.gauthierhien.split.share.Relay
import com.gauthierhien.split.share.RelayException
import com.gauthierhien.split.share.Remote
import com.gauthierhien.split.share.ShareCrypto
import com.gauthierhien.split.share.ShareLink
import com.gauthierhien.split.share.ShareState
import com.gauthierhien.split.share.ShareStatus
import com.gauthierhien.split.share.ShareStore
import com.gauthierhien.split.share.Sharing
import com.gauthierhien.split.share.SyncScheduler
import com.gauthierhien.split.store.FileIo
import com.gauthierhien.split.store.Repository
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking

/** The relay of relay/src/index.ts, in memory: revisions, 409 with the current copy, token check. */
class FakeRelay : Relay {
    class Stored(var rev: Int, var blob: ByteArray, val token: String)
    val lists = mutableMapOf<String, Stored>()
    /** Deleted groups: the relay answers 410 for them (relay/src/index.ts). */
    val deleted = mutableSetOf<String>()
    var requests = 0
    var offline = false

    private fun check(link: ShareLink): Stored? {
        requests++
        if (offline) throw RelayException.Offline()
        if (link.listId in deleted) throw RelayException.Stopped()
        val stored = lists[link.listId] ?: return null
        if (stored.token != link.token()) throw RelayException.Gone(403)
        return stored
    }

    override suspend fun get(link: ShareLink): Remote? = check(link)?.let { Remote(it.rev, it.blob) }

    override suspend fun put(link: ShareLink, blob: ByteArray, ifMatch: Int?): PutResult {
        val stored = check(link)
        if (ifMatch == null) {
            if (stored != null) return PutResult.Conflict(Remote(stored.rev, stored.blob))
            lists[link.listId] = Stored(1, blob, link.token())
            return PutResult.Saved(1)
        }
        stored ?: throw RelayException.Gone(404)
        if (stored.rev != ifMatch) return PutResult.Conflict(Remote(stored.rev, stored.blob))
        stored.rev++
        stored.blob = blob
        return PutResult.Saved(stored.rev)
    }

    override suspend fun delete(link: ShareLink) {
        val stored = runCatching { check(link) }.getOrElse { if (it is RelayException.Stopped) return else throw it }
        if (stored != null) {
            lists.remove(link.listId)
            deleted += link.listId
        }
    }
}

private class MemoryStore : ShareStore {
    var state: ShareState? = null
    override suspend fun load() = state
    override suspend fun save(state: ShareState) {
        this.state = state
    }
    override suspend fun clear() {
        state = null
    }
}

private class SharingPhone(name: String, relay: Relay) {
    val io = object : FileIo {
        val files = mutableMapOf<String, String>()
        override fun read(path: String) = files[path]
        override fun write(path: String, text: String) {
            files[path] = text
        }
        override fun delete(path: String) {
            files.remove(path)
        }
    }
    var now: Instant = Instant.parse("2026-12-20T10:00:00Z")
    private var n = 0
    val repo = Repository(io, clock = { now }, newId = { "$name-${++n}" })
    val store = MemoryStore()
    val me = MemoryMe()
    val sharing = Sharing(repo, relay, store, me, clock = { now })

    init {
        repo.onLocalChange = { runBlocking { sharing.markPending() } }
    }

    fun later() {
        now = now.plusSeconds(1)
    }

    /** The labels, sorted (the feed's order depends on dates, not what these tests check). */
    fun names() = repo.data.value.entries.map { it.label }.sorted()
    fun entry(label: String) = repo.data.value.entries.first { it.label == label }
    fun balance() = Balance.sentence(repo.data.value, me.get())
}

class MemoryMe(var person: Person = Person.A) : Me {
    override fun get() = person
    override suspend fun set(person: Person) {
        this.person = person
    }
}

/** A 10.00 expense shared 50/50, paid by [payer]. */
fun expense(label: String, payer: Person = Person.A, cents: Long = 1000) =
    Draft(label = label, amountCents = cents, payer = payer, date = "2026-12-20")

class ShareCryptoTest {
    @Test
    fun theLinkRoundTripsThroughTheQrTextWithItsOwner() {
        val link = ShareLink.create(Person.B)
        val uri = link.toUri()
        assertTrue(uri.startsWith("split://v1?id="))
        assertTrue(uri.endsWith("&p=b"))
        val parsed = ShareLink.parse(uri)!!
        assertEquals(link, parsed)
        assertEquals(Person.B, parsed.owner)
        assertEquals(22, link.listId.length)
        // A code without its owner reads as A.
        assertEquals(Person.A, ShareLink.parse(uri.removeSuffix("&p=b"))!!.owner)
        assertNull(ShareLink.parse("https://example.com"))
        assertNull(ShareLink.parse("split://v1?id=short&k=abc"))
        assertNull(ShareLink.parse(uri.replace("split://", "shoppinglist://")))
        assertNull(ShareLink.parse("WIFI:S:home;T:WPA;P:secret;;"))
    }

    @Test
    fun theTokenIsStableAndRevealsNothingOfTheKey() {
        val link = ShareLink.create(Person.A)
        assertEquals(link.token(), ShareLink(link.listId, link.key.copyOf()).token())
        assertFalse(link.token().contains(ShareLink.b64url(link.key)))
        assertTrue(Regex("^[A-Za-z0-9_-]{43}$").matches(link.token()))
    }

    @Test
    fun aSealedGroupOpensOnlyWithItsKeyAndItsId() {
        val link = ShareLink.create(Person.A)
        val plain = "{\"entries\":[{\"label\":\"Dinner\"}]}".toByteArray()
        val sealed = ShareCrypto.seal(link, plain)
        assertEquals(plain.decodeToString(), ShareCrypto.open(link, sealed).decodeToString())
        assertFalse(sealed.decodeToString(throwOnInvalidSequence = false).contains("Dinner"))
        // Another key, another group id, a flipped bit: all refused.
        assertFailsWith<Exception> { ShareCrypto.open(ShareLink.create(Person.A), sealed) }
        assertFailsWith<Exception> { ShareCrypto.open(ShareLink(ShareLink.create(Person.A).listId, link.key), sealed) }
        val tampered = sealed.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }
        assertFailsWith<Exception> { ShareCrypto.open(link, tampered) }
        // Two seals of the same group differ (fresh nonce).
        assertFalse(sealed.contentEquals(ShareCrypto.seal(link, plain)))
    }
}

class SharingTest {
    @Test
    fun twoPhonesPairAndSeeTheSameExpensesAndOppositeBalances() = runBlocking<Unit> {
        val relay = FakeRelay()
        val a = SharingPhone("a", relay)
        val b = SharingPhone("b", relay)
        a.repo.rename(Person.A, "Alex")
        a.repo.rename(Person.B, "Sam")
        a.repo.add(expense("Dinner", Person.A, 4000))
        a.repo.add(expense("Taxi", Person.A, 2000))
        a.repo.add(expense("Cinema", Person.B, 2000))
        // B tracked two expenses on its own, as "me" (A) before pairing.
        b.repo.rename(Person.A, "Samuel")
        b.repo.add(expense("Bread", Person.A, 600))
        b.repo.add(expense("Wine", Person.B, 1600))

        val link = a.sharing.start()
        assertIs<ShareStatus.On>(a.sharing.status.value)
        b.sharing.join(ShareLink.parse(link.toUri())!!)
        a.sharing.sync()

        // B became Sam; its "I paid the bread" stays true after changing sides.
        assertEquals(Person.B, b.me.get())
        assertEquals(Person.A, a.me.get())
        assertEquals(listOf("Bread", "Cinema", "Dinner", "Taxi", "Wine"), a.names())
        assertEquals(Person.B, a.entry("Bread").payer)
        assertEquals(Person.A, a.entry("Wine").payer)
        assertEquals(Sync.shared(a.repo.data.value), Sync.shared(b.repo.data.value))
        // The group's names win over the scanner's own.
        assertEquals("Sam", b.repo.data.value.name(Person.B))
        // 20 + 10 - 10 - 3 + 8 = 25: the same debt, seen from each side.
        assertEquals("Sam owes you €25.00", a.balance())
        assertEquals("You owe Alex €25.00", b.balance())
    }

    @Test
    fun unsetNamesReadFromEachPhonesSide() = runBlocking<Unit> {
        val relay = FakeRelay()
        val a = SharingPhone("a", relay)
        val b = SharingPhone("b", relay)
        a.repo.add(expense("Dinner", Person.A, 4000))
        b.sharing.join(a.sharing.start())
        assertEquals("Other owes you €20.00", a.balance())
        assertEquals("You owe Other €20.00", b.balance())
        // Once B names itself, A reads that name.
        b.later(); b.repo.rename(Person.B, "Sam")
        b.sharing.sync(pull = false)
        a.sharing.sync()
        assertEquals("Sam owes you €20.00", a.balance())
        assertEquals("You owe Other €20.00", b.balance())
    }

    @Test
    fun aScannerThatIsAlreadyTheOtherPersonKeepsItsSide() = runBlocking<Unit> {
        val relay = FakeRelay()
        val a = SharingPhone("a", relay)
        val b = SharingPhone("b", relay)
        b.me.person = Person.B
        b.repo.add(expense("Bread", Person.B, 600))
        b.sharing.join(a.sharing.start())
        assertEquals(Person.B, b.me.get())
        assertEquals(Person.B, b.entry("Bread").payer)
    }

    @Test
    fun theCodeShowsThePhonesOwnIdentity() = runBlocking<Unit> {
        val relay = FakeRelay()
        val a = SharingPhone("a", relay)
        val b = SharingPhone("b", relay)
        b.sharing.join(a.sharing.start())
        // B shows the code to pair again: C, scanning it, becomes A.
        val again = b.sharing.link()!!
        assertEquals(Person.B, again.owner)
        val c = SharingPhone("c", relay)
        c.sharing.join(ShareLink.parse(again.toUri())!!)
        assertEquals(Person.A, c.me.get())
    }

    @Test
    fun theRelayOnlyEverHoldsCiphertext() = runBlocking<Unit> {
        val relay = FakeRelay()
        val a = SharingPhone("a", relay)
        a.repo.add(expense("Secret dinner"))
        val link = a.sharing.start()
        val stored = relay.lists.getValue(link.listId)
        val asText = stored.blob.decodeToString(throwOnInvalidSequence = false)
        assertFalse(asText.contains("Secret"))
        assertFalse(asText.contains("entries"))
        assertFalse(stored.token.contains(ShareLink.b64url(link.key)))
        // Sealed with the key, it holds the expenses.
        assertTrue(Sharing.decode(link, stored.blob).entries.any { it.label == "Secret dinner" })
    }

    @Test
    fun editsAndDeletionsTravelBothWays() = runBlocking<Unit> {
        val relay = FakeRelay()
        val a = SharingPhone("a", relay)
        val b = SharingPhone("b", relay)
        b.sharing.join(a.sharing.start())

        a.later(); a.repo.add(expense("Tea"))
        a.sharing.sync(pull = false)
        b.sharing.sync()
        assertEquals(listOf("Tea"), b.names())

        b.later(); b.repo.update(b.entry("Tea").id, expense("Tea", Person.B, 3000))
        b.sharing.sync(pull = false)
        a.sharing.sync()
        assertEquals(3000, a.entry("Tea").amountCents)
        assertEquals(Person.B, a.entry("Tea").payer)

        a.later(); a.repo.delete(a.entry("Tea").id)
        a.sharing.sync(pull = false)
        b.sharing.sync()
        assertEquals(emptyList(), b.names())
    }

    @Test
    fun aDeletionLaterThanAnEditWinsOnBothPhones() = runBlocking<Unit> {
        val relay = FakeRelay()
        val a = SharingPhone("a", relay)
        val b = SharingPhone("b", relay)
        a.repo.add(expense("Dinner"))
        b.sharing.join(a.sharing.start())
        val id = a.entry("Dinner").id

        // A edits, then B deletes later, both offline from each other.
        a.later(); a.repo.update(id, expense("Dinner", cents = 5000))
        b.later(); b.later(); b.repo.delete(id)
        a.sharing.sync(pull = false)
        b.sharing.sync(pull = false)
        a.sharing.sync()
        assertEquals(emptyList(), a.names())
        assertEquals(emptyList(), b.names())
    }

    @Test
    fun simultaneousEditsAreMergedThroughA409() = runBlocking<Unit> {
        val relay = FakeRelay()
        val a = SharingPhone("a", relay)
        val b = SharingPhone("b", relay)
        a.repo.add(expense("Milk"))
        a.sharing.start()
        b.sharing.join(a.sharing.link()!!)
        a.sharing.sync()

        // Both edit before syncing: b pushes first, a gets a 409 and merges.
        a.later(); a.repo.add(expense("Bread"))
        b.later(); b.repo.update(b.entry("Milk").id, expense("Oat milk"))
        b.sharing.sync(pull = false)
        a.sharing.sync(pull = false)
        b.sharing.sync()
        assertEquals(listOf("Bread", "Oat milk"), a.names())
        assertEquals(Sync.shared(a.repo.data.value), Sync.shared(b.repo.data.value))
        assertFalse(a.store.state!!.pending)
    }

    @Test
    fun nothingIsSentWithoutAShareOrWithoutChanges() = runBlocking<Unit> {
        val relay = FakeRelay()
        val a = SharingPhone("a", relay)
        a.repo.add(expense("Milk"))
        a.sharing.sync()
        a.sharing.sync(pull = false)
        assertEquals(0, relay.requests)
        assertEquals(ShareStatus.Off, a.sharing.status.value)

        a.sharing.start()
        val after = relay.requests
        a.sharing.sync(pull = false)
        assertEquals(after, relay.requests)
        a.sharing.sync()
        assertEquals(after + 1, relay.requests) // a pull that finds nothing new sends nothing back
    }

    @Test
    fun offlineChangesStayPendingAndGoLater() = runBlocking<Unit> {
        val relay = FakeRelay()
        val a = SharingPhone("a", relay)
        val b = SharingPhone("b", relay)
        b.sharing.join(a.sharing.start())

        relay.offline = true
        a.later(); a.repo.add(expense("Rice"))
        a.sharing.sync(pull = false)
        val status = a.sharing.status.value
        assertIs<ShareStatus.On>(status)
        assertEquals(ShareStatus.Problem.Offline, status.problem)
        assertTrue(a.store.state!!.pending)
        assertEquals(listOf("Rice"), a.names())

        relay.offline = false
        a.sharing.sync(pull = false)
        assertFalse(a.store.state!!.pending)
        b.sharing.sync()
        assertEquals(listOf("Rice"), b.names())
    }

    @Test
    fun aWrongOrDeadCodeIsRefusedAndChangesNothing() = runBlocking<Unit> {
        val relay = FakeRelay()
        val b = SharingPhone("b", relay)
        b.repo.add(expense("Eggs"))
        assertFailsWith<RelayException.Gone> { b.sharing.join(ShareLink.create(Person.A)) }
        assertEquals(ShareStatus.Off, b.sharing.status.value)
        assertNull(b.store.state)

        val a = SharingPhone("a", relay)
        val link = a.sharing.start()
        val forged = ShareLink(link.listId, ShareLink.create(Person.A).key)
        assertFailsWith<RelayException.Gone> { b.sharing.join(forged) }
        assertEquals(listOf("Eggs"), b.names())
        // Nothing changed sides either.
        assertEquals(Person.A, b.me.get())
        assertEquals(Person.A, b.entry("Eggs").payer)
    }

    @Test
    fun stopEndsSharingOnBothPhonesAndEachKeepsItsCopy() = runBlocking<Unit> {
        val relay = FakeRelay()
        val a = SharingPhone("a", relay)
        val b = SharingPhone("b", relay)
        a.repo.add(expense("Milk"))
        val link = a.sharing.start()
        b.sharing.join(link)
        b.sharing.stop()
        assertEquals(ShareStatus.Off, b.sharing.status.value)
        assertEquals(listOf("Milk"), b.names())
        assertNull(relay.lists[link.listId])

        // B's new expenses stay on B. A learns that sharing was stopped and turns it off by itself.
        b.later(); b.repo.add(expense("Local only"))
        b.sharing.sync(pull = false)
        a.later(); a.repo.add(expense("Eggs"))
        a.sharing.sync()
        assertEquals(ShareStatus.Off, a.sharing.status.value)
        assertTrue(a.sharing.stoppedElsewhere.value)
        assertNull(a.store.state)
        assertEquals(listOf("Eggs", "Milk"), a.names())
        // A never brings the group back, and goes quiet.
        assertNull(relay.lists[link.listId])
        val before = relay.requests
        a.sharing.sync()
        a.sharing.stop()
        assertEquals(before, relay.requests)
        assertEquals(ShareStatus.Off, Sharing(a.repo, relay, a.store, a.me).also { it.restore() }.status.value)

        // Sharing again clears the note.
        a.sharing.start()
        assertFalse(a.sharing.stoppedElsewhere.value)
    }

    @Test
    fun anOldCodeCanNotJoinAfterStop() = runBlocking<Unit> {
        val relay = FakeRelay()
        val a = SharingPhone("a", relay)
        val c = SharingPhone("c", relay)
        val link = a.sharing.start()
        a.sharing.stop()
        assertFailsWith<RelayException.Stopped> { c.sharing.join(link) }
        assertEquals(ShareStatus.Off, c.sharing.status.value)
    }

    @Test
    fun stopNeedsTheConnectionAndKeepsSharingOtherwise() = runBlocking<Unit> {
        val relay = FakeRelay()
        val a = SharingPhone("a", relay)
        val link = a.sharing.start()
        relay.offline = true
        assertFailsWith<RelayException.Offline> { a.sharing.stop() }
        assertIs<ShareStatus.On>(a.sharing.status.value)
        assertEquals(link, a.sharing.link())
        relay.offline = false
        a.sharing.stop()
        assertEquals(ShareStatus.Off, a.sharing.status.value)
    }

    @Test
    fun aGroupTheRelayForgotIsPutBack() = runBlocking<Unit> {
        val relay = FakeRelay()
        val a = SharingPhone("a", relay)
        a.repo.add(expense("Milk"))
        val link = a.sharing.start()
        relay.lists.clear() // 180 days without a write
        a.sharing.sync()
        assertEquals(listOf("Milk"), Sharing.decode(link, relay.lists.getValue(link.listId).blob).entries.map { it.label })
    }
}

class SyncSchedulerTest {
    private class Scheduled(val phone: SharingPhone, scope: CoroutineScope) {
        var now: Instant = Instant.parse("2026-12-20T10:00:00Z")
        var retries = 0
        val sync = SyncScheduler(
            phone.sharing, scope, retryLater = { retries++ }, clock = { now }, debounceMillis = 50,
        )

        init {
            phone.repo.onLocalChange = null
        }

        fun edit(change: (Repository) -> Unit) = run {
            phone.later()
            change(phone.repo)
            sync.onLocalChange()
        }
    }

    @Test
    fun editsCloseTogetherGoInOneRequest() = runBlocking<Unit> {
        val relay = FakeRelay()
        val a = Scheduled(SharingPhone("a", relay), this)
        val b = Scheduled(SharingPhone("b", relay), this)
        val link = a.phone.sharing.start()
        b.phone.sharing.join(link)
        relay.requests = 0

        a.edit { it.add(expense("Tea")) }
        a.edit { it.add(expense("Rice")) }
        val last = a.edit { it.add(expense("Salt")) }
        last.join()
        assertEquals(1, relay.requests)

        b.sync.onOpen()!!.join()
        assertEquals(setOf("Tea", "Rice", "Salt"), b.phone.names().toSet())
        assertEquals(2, relay.requests)
    }

    @Test
    fun comingBackToTheFeedSoonDoesNotFetchAgain() = runBlocking<Unit> {
        val relay = FakeRelay()
        val a = Scheduled(SharingPhone("a", relay), this)
        a.phone.sharing.start()
        relay.requests = 0

        a.sync.onOpen()!!.join()
        assertNull(a.sync.onOpen())
        a.now = a.now.plusSeconds(10)
        assertNull(a.sync.onOpen())
        a.now = a.now.plusSeconds(30)
        a.sync.onOpen()!!.join()
        assertEquals(2, relay.requests)
    }

    @Test
    fun withoutSharingNothingGoesOnTheNetwork() = runBlocking<Unit> {
        val relay = FakeRelay()
        val a = Scheduled(SharingPhone("a", relay), this)
        a.edit { it.add(expense("Tea")) }.join()
        a.sync.onOpen()?.join()
        a.sync.onConnected().join()
        assertEquals(0, relay.requests)
        assertEquals(0, a.retries)
        assertEquals(ShareStatus.Off, a.phone.sharing.status.value)
    }

    @Test
    fun anOfflineEditIsSentWhenTheConnectionIsBack() = runBlocking<Unit> {
        val relay = FakeRelay()
        val a = Scheduled(SharingPhone("a", relay), this)
        val b = Scheduled(SharingPhone("b", relay), this)
        val link = a.phone.sharing.start()
        b.phone.sharing.join(link)

        relay.offline = true
        a.edit { it.add(expense("Tea")) }.join()
        val status = assertIs<ShareStatus.On>(a.phone.sharing.status.value)
        assertEquals(ShareStatus.Problem.Offline, status.problem)
        assertTrue(status.pending)
        assertEquals(1, a.retries)
        assertEquals(listOf("Tea"), a.phone.names())

        relay.offline = false
        a.sync.onConnected().join()
        assertNull(assertIs<ShareStatus.On>(a.phone.sharing.status.value).problem)
        assertFalse(a.phone.sharing.isPending())
        b.sync.onOpen()!!.join()
        assertEquals(listOf("Tea"), b.phone.names())

        // Nothing waiting any more: the connection coming back again sends nothing.
        relay.requests = 0
        a.sync.onConnected().join()
        assertEquals(0, relay.requests)
    }

    @Test
    fun theBackgroundJobAsksToRunAgainWhileOffline() = runBlocking<Unit> {
        val relay = FakeRelay()
        val a = Scheduled(SharingPhone("a", relay), this)
        a.phone.sharing.start()
        relay.offline = true
        a.edit { it.add(expense("Tea")) }.join()
        assertEquals(1, a.retries)

        // The job itself doesn't enqueue another copy of itself: it returns Retry.
        assertTrue(a.sync.run(pull = false, retry = false))
        assertEquals(1, a.retries)
        relay.offline = false
        assertFalse(a.sync.run(pull = false, retry = false))
    }
}
