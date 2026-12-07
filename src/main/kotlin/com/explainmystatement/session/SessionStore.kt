package com.explainmystatement.session

import com.explainmystatement.domain.Statement
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class Consent(val version: String, val acceptedAt: Instant)

/** Derived data for one anonymous session. Original PDFs are never stored here. */
class SessionData(var lastSeen: Instant) {
    var consent: Consent? = null
    val statements: MutableList<Statement> = mutableListOf()
    val ignoredChargeKeys: MutableSet<String> = mutableSetOf()
}

/**
 * In-memory, account-free storage ("modo sem conta"): data lives only while the session is active
 * and is discarded after [idleTimeout] or when the user deletes it.
 */
class SessionStore(
    private val clock: Clock = Clock.systemUTC(),
    val idleTimeout: Duration = Duration.ofHours(2),
) {
    private val sessions = ConcurrentHashMap<String, SessionData>()
    private val issuerRequests = ConcurrentHashMap<String, Int>()

    fun create(): String {
        evictExpired()
        val id = UUID.randomUUID().toString()
        sessions[id] = SessionData(clock.instant())
        return id
    }

    /** Returns the session if it exists and has not expired, refreshing its idle timer. */
    fun get(id: String): SessionData? {
        val data = sessions[id] ?: return null
        val now = clock.instant()
        if (Duration.between(data.lastSeen, now) > idleTimeout) {
            sessions.remove(id)
            return null
        }
        data.lastSeen = now
        return data
    }

    fun delete(id: String) {
        sessions.remove(id)
    }

    fun evictExpired() {
        val now = clock.instant()
        sessions.entries.removeIf { Duration.between(it.value.lastSeen, now) > idleTimeout }
    }

    fun requestIssuer(name: String): Int {
        val key = name.trim().lowercase().take(60)
        return issuerRequests.merge(key, 1, Int::plus)!!
    }

    fun issuerRequestCount(name: String): Int = issuerRequests[name.trim().lowercase()] ?: 0

    fun size(): Int = sessions.size
}
