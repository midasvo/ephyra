package dev.jdtech.jellyfin.admin.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.jdtech.jellyfin.application.server.service.AccountPermissions
import dev.jdtech.jellyfin.domain.server.model.AccountKey
import dev.jdtech.jellyfin.domain.server.model.StreamDelivery
import dev.jdtech.jellyfin.domain.server.port.ActiveServerHolder
import dev.jdtech.jellyfin.domain.server.port.MediaServer
import javax.inject.Inject
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import timber.log.Timber

/** What the Server row in the settings shows. */
data class ServerRowState(
    /** Whether the row is there at all: only for an administrator. */
    val visible: Boolean = false,
    /** Null until the server has answered. */
    val summary: ServerSummary? = null,
)

data class ServerSummary(val streams: Int, val transcoding: Int, val restartNeeded: Boolean)

/** CE (#1379): the Server row at the top of the settings, with how the server is doing. */
@HiltViewModel
class ServerRowViewModel
@Inject
constructor(
    private val server: MediaServer,
    private val permissions: AccountPermissions,
    private val active: ActiveServerHolder,
) : ViewModel() {
    private data class Held(val account: AccountKey?, val summary: ServerSummary)

    /** With the account it is for: after a switch it is not shown for the next one. */
    private val held = MutableStateFlow<Held?>(null)

    val state: StateFlow<ServerRowState> =
        combine(permissions.flow, held, active.flow) { permissions, held, active ->
                ServerRowState(
                    visible = permissions.administrator,
                    summary =
                        held
                            ?.takeIf { permissions.administrator && it.account == active.account }
                            ?.summary,
                )
            }
            .stateIn(
                viewModelScope,
                SharingStarted.Eagerly,
                ServerRowState(visible = permissions.value.administrator),
            )

    /** Keeps the summary up to date for as long as it runs: while the row is on screen. */
    suspend fun poll() {
        while (true) {
            if (permissions.value.administrator) load()
            delay(POLL_INTERVAL)
        }
    }

    private suspend fun load() {
        try {
            val inUse = active.value
            val administration = server.at(inUse).administration
            val streams = administration.streams.streams()
            val summary =
                ServerSummary(
                    streams = streams.size,
                    transcoding = streams.count { it.delivery == StreamDelivery.TRANSCODE },
                    restartNeeded = administration.status.status().restartNeeded,
                )
            held.value = Held(inUse.account, summary)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.w(e, "Could not ask how the server is doing")
            held.value = null
        }
    }

    private companion object {
        val POLL_INTERVAL = 5.seconds
    }
}
