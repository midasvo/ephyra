package dev.jdtech.jellyfin.admin.presentation

import dev.jdtech.jellyfin.domain.common.model.ServerStreamId
import dev.jdtech.jellyfin.domain.common.model.UserId
import dev.jdtech.jellyfin.domain.server.model.LibraryScan
import dev.jdtech.jellyfin.domain.server.model.MediaCounts
import dev.jdtech.jellyfin.domain.server.model.ServerStorage
import dev.jdtech.jellyfin.domain.server.model.ServerStream
import dev.jdtech.jellyfin.domain.server.model.SystemStatus
import dev.jdtech.jellyfin.models.UiText

/** CE (#1379): the Server page. What the server has not said (yet) is null. */
data class ServerPageState(
    val status: SystemStatus? = null,
    val storage: ServerStorage? = null,
    val counts: MediaCounts? = null,
    val streams: List<ServerStream> = emptyList(),
    val scan: LibraryScan = LibraryScan(running = false),
    /** A scan was asked for and the server does not say yet that it runs. */
    val scanRequested: Boolean = false,
    /** Why the last look at the server failed; what is shown is then from before. */
    val error: UiText? = null,
    /** The stream whose sheet is open. */
    val openStreamId: ServerStreamId? = null,
    /**
     * Whether the server lets this user control what others play. An administrator does not have
     * that by itself.
     */
    val controlsOthers: Boolean = false,
    val userId: UserId? = null,
    /** The streams asked to stop that still play. */
    val stopping: Set<ServerStreamId> = emptySet(),
    /**
     * The stream the user is asked about before it is stopped, as it was when they were asked. Null
     * again once the device plays something else, or for someone else.
     */
    val stopDialogStream: ServerStream? = null,
    /**
     * The stream a message is being written to, as it was when the user began. It stays when the
     * stream ends, so the text is not lost.
     */
    val messageStream: ServerStream? = null,
    val restartDialogOpen: Boolean = false,
    /** The server was told to restart and is not back yet. */
    val restarting: Boolean = false,
    /** The server's own page for the rest, null when it has none. */
    val dashboardUrl: String? = null,
) {
    /** Null also when it stopped while its sheet was open, which closes the sheet. */
    val openStream: ServerStream?
        get() = streams.firstOrNull { it.id == openStreamId }

    /** Whether the user may stop [stream] or send it a message; their own always. */
    fun mayControl(stream: ServerStream): Boolean =
        controlsOthers || (userId != null && stream.userId == userId)

    val scanning: Boolean
        get() = scan.running || scanRequested
}

sealed interface ServerPageAction {
    data object OnBackClick : ServerPageAction

    data object OnRetry : ServerPageAction

    data class OnStreamClick(val id: ServerStreamId) : ServerPageAction

    data object OnStreamDismiss : ServerPageAction

    /** Asks first: [OnStopConfirm] stops the stream. */
    data class OnStopClick(val id: ServerStreamId) : ServerPageAction

    data object OnStopDismiss : ServerPageAction

    data object OnStopConfirm : ServerPageAction

    data class OnMessageClick(val id: ServerStreamId) : ServerPageAction

    data object OnMessageDismiss : ServerPageAction

    data class OnSendMessage(val text: String) : ServerPageAction

    data object OnScanClick : ServerPageAction

    data class OnDashboardClick(val url: String) : ServerPageAction

    data object OnRestartClick : ServerPageAction

    data object OnRestartDismiss : ServerPageAction

    data object OnRestartConfirm : ServerPageAction
}

sealed interface ServerPageEvent {
    data class ShowMessage(val text: UiText) : ServerPageEvent

    /** The user is no administrator any more, or hid the management: the page closes. */
    data object Close : ServerPageEvent
}
