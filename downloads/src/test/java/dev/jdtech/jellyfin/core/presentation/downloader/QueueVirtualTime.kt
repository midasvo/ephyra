package dev.jdtech.jellyfin.core.presentation.downloader

import dev.jdtech.jellyfin.application.downloads.port.DownloadStart
import dev.jdtech.jellyfin.application.downloads.port.Downloader
import dev.jdtech.jellyfin.domain.downloads.model.DownloadFailure
import dev.jdtech.jellyfin.repository.DataChangeEvents
import dev.jdtech.jellyfin.repository.DownloadSettings
import dev.jdtech.jellyfin.repository.DownloadSources
import dev.jdtech.jellyfin.repository.ServerAvailability
import dev.jdtech.jellyfin.utils.NetworkConnectivity
import dev.jdtech.jellyfin.utils.download.TestDownloadTexts
import java.io.IOException
import kotlin.test.fail
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.robolectric.RuntimeEnvironment

/*
 * #970, ADR 0003 step 4: the queue tests run the queue in the virtual time of `runTest`. The queue
 * gets the test's scheduler for its dispatcher, `backgroundScope` for its scope (cancelled when the
 * test ends, so no pump outlives it) and clocks that read the scheduler's time. A test waits by
 * moving that time on, so a backoff of minutes takes no real time and no test sleeps.
 */

/**
 * A start that failed for want of the server, as the downloader reports it. The queue shows
 * [TestDownloadTexts.START_ERROR] for it.
 */
internal val START_FAILED = DownloadStart.Failed(DownloadFailure.StartError(IOException("gone")))

/** The wall clock the queue reads in a test: a fixed date plus the virtual time. */
internal fun TestScope.wallClock(): Long = WALL_CLOCK_START_MS + testScheduler.currentTime

/** The monotonic clock (ns) the queue reads in a test. It starts above 0, which means "never". */
internal fun TestScope.monotonicClock(): Long = (1 + testScheduler.currentTime) * 1_000_000L

/** A queue as Hilt builds it, but with its clocks, dispatcher and scope in this test's time. */
internal fun TestScope.queueInVirtualTime(
    downloader: Downloader,
    settings: DownloadSettings,
    downloadSources: DownloadSources,
    connectivity: NetworkConnectivity? = null,
    serverAvailability: ServerAvailability = ServerAvailability.NONE,
): DownloadQueue {
    val test = this
    return DownloadQueue(
        downloader = downloader,
        settings = settings,
        downloadSources = downloadSources,
        context = RuntimeEnvironment.getApplication(),
        texts = TestDownloadTexts,
        dataChanges = DataChangeEvents(),
        connectivity = connectivity ?: AlwaysOnline,
        serverAvailability = serverAvailability,
        wallClock = { test.wallClock() },
        monotonicClock = { test.monotonicClock() },
        io = StandardTestDispatcher(testScheduler),
        scope = backgroundScope,
    )
}

/**
 * Lets the queue work, [stepMs] of virtual time at a time, until [condition] holds, and fails with
 * [message] once [timeoutMs] of virtual time have passed without it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun TestScope.runQueueUntil(
    message: () -> String,
    timeoutMs: Long = QUEUE_TIMEOUT_MS,
    stepMs: Long = 10L,
    condition: () -> Boolean,
) {
    runQueueWhile(timeoutMs, stepMs) { !condition() }
    if (!condition()) fail(message())
}

/**
 * Lets the queue work, [stepMs] of virtual time at a time, for as long as [condition] holds, but no
 * longer than [timeoutMs] of virtual time. The caller checks the outcome.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun TestScope.runQueueWhile(
    timeoutMs: Long = QUEUE_TIMEOUT_MS,
    stepMs: Long = 10L,
    condition: () -> Boolean,
) {
    val deadline = testScheduler.currentTime + timeoutMs
    runCurrent()
    while (condition() && testScheduler.currentTime < deadline) {
        advanceTimeBy(stepMs)
        runCurrent()
    }
}

/** Lets the queue work for [ms] of virtual time, as a real-time test slept. */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun TestScope.letQueueRun(ms: Long) {
    advanceTimeBy(ms)
    runCurrent()
}

private object AlwaysOnline : NetworkConnectivity {
    override fun isOnline() = true

    override fun isMetered() = false

    override fun isRoaming() = false
}

/** How long a test waits for the queue, in virtual time: the real-time tests waited 5 to 8 s. */
internal const val QUEUE_TIMEOUT_MS = 8_000L

/** 2026-01-01, so the times the queue stores look like times. */
private const val WALL_CLOCK_START_MS = 1_767_225_600_000L
