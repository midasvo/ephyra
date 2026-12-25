package dev.jdtech.jellyfin.domain.server.port

import dev.jdtech.jellyfin.domain.common.model.toServerId
import dev.jdtech.jellyfin.domain.common.model.toUserId
import kotlin.test.assertEquals
import org.junit.jupiter.api.Test

/** #1366: [ActiveServerHolder.serverChanges] counts the switches to another server. */
class ServerChangesTest {
    private val a =
        ActiveServer(type = "jellyfin", serverId = "a".toServerId(), baseUrl = "http://a")
    private val b = a.copy(serverId = "b".toServerId())
    private val holder = ActiveServerHolder(a)

    @Test
    fun `away and back is two changes`() {
        holder.switchTo(b)
        holder.switchTo(a)

        assertEquals(2, holder.serverChanges.value)
        assertEquals(a, holder.value)
    }

    @Test
    fun `another type with the same id is a change`() {
        holder.switchTo(ActiveServer(type = "emby", serverId = a.serverId))

        assertEquals(1, holder.serverChanges.value)
    }

    @Test
    fun `another address, token or user of the same server is none`() {
        holder.switchTo(a.copy(baseUrl = "http://c", accessToken = "t", userId = "u".toUserId()))
        holder.onSameServer { it.copy(accessToken = null, serverId = b.serverId) }

        assertEquals(0, holder.serverChanges.value)
    }

    @Test
    fun `a conditional switch counts only when it is made`() {
        assertEquals(false, holder.switchTo(b, expected = b))
        assertEquals(0, holder.serverChanges.value)

        assertEquals(true, holder.switchTo(b, expected = a))
        assertEquals(1, holder.serverChanges.value)
    }
}
