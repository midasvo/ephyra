package dev.jdtech.jellyfin.ce.watchnext

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import dev.jdtech.jellyfin.domain.common.model.UserId

/**
 * Opens [link] once there is a current user, and drops it when it is another user's.
 *
 * #1408: after a cancelled PIN there is no current user, so a link waits here until a profile is
 * picked. That can be another profile than the link's, so the link is compared at that moment, with
 * [currentUserId] from the database: the client still has the login of the user who cancelled.
 *
 * @param currentUserId the current user, or null while the setup screens show.
 * @param onHandled called when [link] was opened or dropped.
 */
@Composable
fun OpenWatchNextLink(
    link: WatchNextLink?,
    currentUserId: UserId?,
    onOpen: (WatchNextLink) -> Unit,
    onHandled: () -> Unit,
) {
    if (link == null || currentUserId == null) return
    LaunchedEffect(link, currentUserId) {
        if (link.isFor(currentUserId)) onOpen(link)
        onHandled()
    }
}
