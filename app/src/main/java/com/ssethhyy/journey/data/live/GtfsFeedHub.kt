/*
 * Feature Module: Live
 * File: GtfsFeedHub.kt
 * Description: One place that reads Transport Victoria's GTFS Realtime vehicle position feeds, for everything that
 * needs them (live positions on the map and trip pages, crowding).
 *
 * The feeds are regenerated about every 30 seconds (the header's timestamp says when), and each vehicle's position is
 * already some seconds old by then, so asking more often than that only gets the same answer back. To keep up with a
 * moving train the hub learns the feed's rhythm and asks again just as the next one is due, then every second and a
 * half until it arrives: a new position is in hand within a second or two of Transport Victoria publishing it, with
 * only two or three requests a cycle (well inside the feeds' limit of about 20 a minute).
 *
 * Requests for a feed never overlap: whoever asks while one is on its way shares its answer.
 */

package com.ssethhyy.journey.data.live

import android.os.SystemClock
import com.ssethhyy.journey.data.crowding.CrowdingApi
import com.ssethhyy.journey.data.crowding.CrowdingException
import com.ssethhyy.journey.data.crowding.CrowdingFeed
import com.ssethhyy.journey.data.crowding.RtFeed
import com.ssethhyy.journey.data.crowding.RtVehicle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/** A feed as last read: what it said, and when (on this phone's elapsed-time clock) it was read. */
data class FeedSnapshot(val feed: RtFeed, val readAtMs: Long) {
    val vehicles: List<RtVehicle> get() = feed.vehicles
}

/** When to ask a feed again, from how it has been behaving. Pure, so it can be tested. */
object FeedRhythm {
    /** Feeds are regenerated about this often until we've seen otherwise. */
    const val DEFAULT_PERIOD_S = 30.0

    /** How often to ask once the next feed is due but hasn't turned up yet. */
    const val CHASE_MS = 1_500L

    /** After this many asks without a new feed, slow down: the feed has stalled. */
    const val MAX_CHASES = 10

    const val STALLED_MS = 5_000L
    const val FAILED_MS = 5_000L
    const val RATE_LIMITED_MS = 20_000L

    /** The period, learned a little from each gap between two feeds (gaps outside 5..90 s are ignored). */
    fun learn(period: Double, gapSeconds: Long): Double =
        if (gapSeconds in 5..90) period * 0.7 + gapSeconds * 0.3 else period

    /**
     * How long to wait before asking again: until half a second before the next feed is due (counted from when the
     * current one was first seen), then [CHASE_MS] at a time, slowing to [STALLED_MS] if it doesn't come.
     */
    fun waitMs(nowMs: Long, changedAtMs: Long?, periodS: Double, chases: Int): Long {
        if (changedAtMs == null) return STALLED_MS
        val due = changedAtMs + (periodS * 1000).toLong() - 500
        return when {
            due > nowMs -> due - nowMs
            chases < MAX_CHASES -> CHASE_MS
            else -> STALLED_MS
        }
    }
}

class GtfsFeedHub(
    private val api: CrowdingApi,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val clockMs: () -> Long = SystemClock::elapsedRealtime,
) {
    private val latest = ConcurrentHashMap<CrowdingFeed, FeedSnapshot>()
    private val locks = ConcurrentHashMap<CrowdingFeed, Mutex>()
    private val watches = ConcurrentHashMap<CrowdingFeed, SharedFlow<FeedSnapshot>>()

    suspend fun hasKey(): Boolean = api.hasKey()

    /** The last feed read, if any. */
    fun last(feed: CrowdingFeed): FeedSnapshot? = latest[feed]

    /**
     * The feed's vehicles, read again only when the last read is older than [maxAgeMs]. Throws [CrowdingException]
     * when it can't be read.
     */
    suspend fun vehicles(feed: CrowdingFeed, maxAgeMs: Long = 20_000L): List<RtVehicle> = read(feed, maxAgeMs).vehicles

    /** Reads the feed (sharing a read already on its way, or one made in the last [maxAgeMs]). */
    suspend fun read(feed: CrowdingFeed, maxAgeMs: Long): FeedSnapshot {
        latest[feed]?.takeIf { clockMs() - it.readAtMs <= maxAgeMs }?.let { return it }
        val lock = locks.getOrPut(feed) { Mutex() }
        return lock.withLock {
            // Someone else may have just read it while we waited.
            latest[feed]?.takeIf { clockMs() - it.readAtMs <= maxAgeMs }?.let { return@withLock it }
            val snapshot = FeedSnapshot(api.feed(feed), clockMs())
            latest[feed] = snapshot
            snapshot
        }
    }

    /**
     * Every new version of the feed, as soon as it's published, for as long as something is collecting it. One watch
     * per feed is shared by all collectors and stops five seconds after the last one leaves.
     */
    fun watch(feed: CrowdingFeed): Flow<FeedSnapshot> = watches.getOrPut(feed) {
        follow(feed).shareIn(scope, SharingStarted.WhileSubscribed(stopTimeoutMillis = 5_000L, replayExpirationMillis = 0), replay = 1)
    }

    private fun follow(feed: CrowdingFeed): Flow<FeedSnapshot> = flow {
        var period = FeedRhythm.DEFAULT_PERIOD_S
        var lastHeader: Long? = null
        var changedAt: Long? = null
        var chases = 0
        // Start from whatever was read recently, so a new watcher sees something at once.
        latest[feed]?.takeIf { clockMs() - it.readAtMs < 30_000L }?.let { emit(it) }
        while (true) {
            val wait = try {
                val snapshot = read(feed, maxAgeMs = 900L)
                val header = snapshot.feed.headerSec ?: (snapshot.readAtMs / 1000)
                if (header != lastHeader) {
                    lastHeader?.let { period = FeedRhythm.learn(period, header - it) }
                    lastHeader = header
                    changedAt = snapshot.readAtMs
                    chases = 0
                    emit(snapshot)
                } else {
                    chases++
                }
                FeedRhythm.waitMs(clockMs(), changedAt, period, chases)
            } catch (e: CrowdingException.RateLimited) {
                FeedRhythm.RATE_LIMITED_MS
            } catch (e: CrowdingException.MissingKey) {
                return@flow
            } catch (e: CrowdingException.Unauthorized) {
                return@flow
            } catch (e: CrowdingException) {
                FeedRhythm.FAILED_MS
            }
            delay(wait)
        }
    }

    fun clear() = latest.clear()
}
