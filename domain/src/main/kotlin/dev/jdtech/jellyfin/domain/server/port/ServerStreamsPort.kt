package dev.jdtech.jellyfin.domain.server.port

import dev.jdtech.jellyfin.domain.common.model.ServerStreamId
import dev.jdtech.jellyfin.domain.common.model.UserId
import dev.jdtech.jellyfin.domain.server.model.ServerStream

/** CE (#1379): what is playing from the server. Failures as in [ServerAdministration]. */
interface ServerStreamsPort {
    /** What every user plays now, paused included. A device that plays nothing is not in it. */
    suspend fun streams(): List<ServerStream>

    /**
     * Who is signed in on the device of [id] now, also when it plays nothing (#1413). Null when
     * nobody is, or when the server has not heard of the device lately.
     */
    suspend fun userOf(id: ServerStreamId): UserId?

    /**
     * Asks the device to stop. It is a request: the stream is gone from [streams] once the device
     * did, and a device without `ServerStream.canStop` does nothing.
     */
    suspend fun stop(id: ServerStreamId)

    /** Shows [text] on the device for a few seconds, under [title]. */
    suspend fun sendMessage(id: ServerStreamId, title: String, text: String)
}
