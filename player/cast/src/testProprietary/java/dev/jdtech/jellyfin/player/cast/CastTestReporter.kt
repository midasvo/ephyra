package dev.jdtech.jellyfin.player.cast

import dev.jdtech.jellyfin.application.log.port.AppLog
import dev.jdtech.jellyfin.application.playback.service.PlaybackReporter
import dev.jdtech.jellyfin.repository.DataChangeEvents
import dev.jdtech.jellyfin.repository.PlaybackEvents
import dev.jdtech.jellyfin.repository.PlaybackReports
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * The shared reports service over [reports], as `PlaybackReporterModule` builds it for the Cast
 * controller (step 14 of #970). Cast's reports do not use its scope or its dispatcher.
 */
internal fun playbackReporterOver(reports: PlaybackReports): PlaybackReporter =
    PlaybackReporter(
        reports,
        PlaybackEvents(DataChangeEvents()),
        CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        Dispatchers.Unconfined,
        AppLog.NONE,
    )
