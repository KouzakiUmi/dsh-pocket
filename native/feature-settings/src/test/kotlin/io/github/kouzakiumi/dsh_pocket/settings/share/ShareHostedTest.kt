package io.github.kouzakiumi.dsh_pocket.settings.share

import io.github.kouzakiumi.dsh_pocket.core.platform.storage.SecretStore
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class ShareHostedTest {
    private class Store : SecretStore {
        var text: String? = null
        var writable = true
        override suspend fun contains(key: String) = text != null
        override suspend fun read(key: String) = text
        override suspend fun readAll() = text?.let { mapOf("hosted_links" to it) }.orEmpty()
        override suspend fun write(key: String, value: String) {
            check(key == "hosted_links" && writable)
            text = value
        }
        override suspend fun delete(key: String) = error("Unexpected clear")
        override suspend fun deleteAll() = error("Unexpected clear")
    }

    private fun link(id: String, expires: String? = null, deleting: Boolean = false) = HostedEntry(buildJsonObject {
        put("id", id)
        put("title", "chat")
        put("k", "A".repeat(43))
        put("dt", "secret")
        put("created", "2026-01-01T01:00:00Z")
        put("origin", LEGACY)
        if (expires != null) put("expires", expires)
        if (deleting) put("deleting", true)
    })

    @Test fun privacyCountIsReadOnlyAndDoesNotResumePendingRevocations() = runBlocking {
        val now = Instant.parse("2026-01-10T00:00:00Z")
        val saved = listOf(link("privacy001"), link("privacy001"), link("privacy002", deleting = true),
            link("privacy003", "2025-12-01T00:00:00Z"), link("privacy004", "2026-01-08T00:00:00Z"))
            .joinToString(prefix = "[", postfix = "]") { it.raw.toString() }
        val store = Store().apply { text = saved; writable = false }
        var attempts = 0
        val service = HostedShares(store) { attempts++ }
        assertEquals(2, service.visibleCount(now))
        assertEquals(2, service.visibleCount(now))
        assertEquals(saved, store.text)
        assertEquals(0, attempts)
    }

    @Test fun expiryUsesTheLocalCalendarAcrossDaylightSavingAndRetainsRecentEntries() = runBlocking {
        val zone = ZoneId.of("America/New_York")
        val now = Instant.parse("2026-03-08T05:45:00Z")
        val s = L10n.forTag("en")
        val store = Store()
        val service = HostedShares(store) { error("Unexpected request") }
        val tomorrow = link("calendar01", "2026-03-09T04:15:00Z")
        assertEquals(s.remoteHostedExpiresTomorrow, tomorrow.expiry(s, now, zone))
        assertEquals(s.remoteHostedExpiresToday, link("calendar02", "2026-03-09T03:59:59Z").expiry(s, now, zone))
        assertEquals(s.remoteHostedExpired, link("calendar03", now.toString()).expiry(s, now, zone))
        assertEquals(s.remoteHostedNeverExpires, link("calendar04").expiry(s, now, zone))
        service.save(tomorrow)
        service.save(link("calendar05", "2026-03-06T00:00:00Z"))
        service.save(link("calendar06", "2026-01-02T00:00:00Z"))
        assertEquals(listOf("calendar05", "calendar01"), service.list(now).map { it.id })
        assertTrue(tomorrow.url.startsWith("$ORIGIN/c/calendar01#k="))
    }

    @Test fun undoAfterNavigatingBackUsesTheSameReceiptAndNeverCallsTheHost() = runBlocking {
        val store = Store()
        val calls = AtomicInteger()
        val service = HostedShares(store) { calls.incrementAndGet() }
        val entry = service.save(link("cancel0001"))
        val pending = service.remove(entry) { true }
        val (rows, restored) = HostedShares(store).snapshot()
        assertTrue(rows.isEmpty())
        assertSame(pending, restored)
        assertTrue(pending.undo())
        assertFalse(pending.undo())
        assertEquals(DeletionOutcome.Undone, withTimeout(2000) { pending.outcome.await() })
        assertEquals(entry.raw, service.list().single().raw)
        assertEquals(0, calls.get())
    }

    @Test fun failedUndoPersistsOnlyAfterRetryAndDoesNotResumeDeletionOnRefresh() = runBlocking {
        val store = Store()
        val calls = AtomicInteger()
        val service = HostedShares(store) { calls.incrementAndGet() }
        val entry = service.save(link("cancel0002"))
        val pending = service.remove(entry) { true }
        store.writable = false
        assertTrue(pending.undo())
        assertEquals(DeletionOutcome.UndoUnsaved, withTimeout(2000) { pending.outcome.await() })
        val retry = service.list().single()
        assertFalse(retry.saved)
        store.writable = true
        service.save(retry)
        assertTrue(service.list().single().saved)
        assertEquals(0, calls.get())
    }

    @Test fun interruptedRemovalIsResumedOnceAndFailureRestoresTheOriginal() = runBlocking {
        val store = Store()
        val calls = AtomicInteger()
        val service = HostedShares(store) { calls.incrementAndGet(); throw ShareHttpError(403) }
        store.text = JsonArray(listOf(link("cancel0003", deleting = true).raw)).toString()
        val (rows, pending) = service.snapshot()
        assertTrue(rows.isEmpty())
        assertEquals(DeletionOutcome.Forbidden, withTimeout(2000) { requireNotNull(pending).outcome.await() })
        assertEquals(link("cancel0003").raw, service.list().single().raw)
        assertEquals(1, calls.get())
    }

    @Test fun changedOwnerOrFailedMarkerWriteLeavesLinkAlone() = runBlocking {
        val store = Store()
        val service = HostedShares(store) { error("Unexpected delete") }
        val entry = service.save(link("cancel0004"))
        assertTrue(runCatching { service.remove(entry) { false } }.isFailure)
        store.writable = false
        assertTrue(runCatching { service.remove(entry) { true } }.isFailure)
        assertNull(service.snapshot().second)
        assertEquals(entry.raw, service.list().single().raw)
    }
}
