package com.explainmystatement.session

import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class SessionStoreTest {
    private class MutableClock(var now: Instant) : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId?) = this
        override fun instant() = now
    }

    private val clock = MutableClock(Instant.parse("2026-04-01T10:00:00Z"))
    private val store = SessionStore(clock, Duration.ofHours(2))

    @Test
    fun `sessions expire after the idle timeout`() {
        val id = store.create()
        clock.now = clock.now.plus(Duration.ofMinutes(119))
        assertNotNull(store.get(id))
        clock.now = clock.now.plus(Duration.ofMinutes(121))
        assertNull(store.get(id))
    }

    @Test
    fun `activity refreshes the idle timer`() {
        val id = store.create()
        repeat(3) {
            clock.now = clock.now.plus(Duration.ofMinutes(90))
            assertNotNull(store.get(id))
        }
    }

    @Test
    fun `delete removes the session immediately`() {
        val id = store.create()
        store.delete(id)
        assertNull(store.get(id))
    }

    @Test
    fun `eviction removes expired sessions`() {
        store.create()
        store.create()
        clock.now = clock.now.plus(Duration.ofHours(3))
        store.evictExpired()
        assertEquals(0, store.size())
    }

    @Test
    fun `issuer requests are counted case-insensitively`() {
        store.requestIssuer("Banco XPTO")
        assertEquals(2, store.requestIssuer("banco xpto "))
        assertEquals(2, store.issuerRequestCount("BANCO XPTO"))
    }
}
