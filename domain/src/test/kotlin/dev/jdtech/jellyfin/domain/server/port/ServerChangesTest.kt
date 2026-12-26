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

    @Test
    fun `#1384 each user or server put on starts a turn, and coming back starts another`() {
        val alice = "alice".toUserId()
        holder.onSameServer { it.copy(userId = alice, accessToken = "t") }
        assertEquals(AccountTurn(alice, 1), holder.accountTurn.value)

        holder.onSameServer { it.copy(baseUrl = "http://c", accessToken = "u") }
        holder.switchTo(holder.value.copy(type = "emby"))
        assertEquals(AccountTurn(alice, 1), holder.accountTurn.value)

        val before = holder.value
        holder.switchTo(b.copy(userId = alice))
        assertEquals(AccountTurn(alice, 2), holder.accountTurn.value)
        holder.switchTo(before)
        assertEquals(AccountTurn(alice, 3), holder.accountTurn.value)
        holder.onSameServer { it.copy(userId = null, accessToken = null) }
        assertEquals(AccountTurn(null, 4), holder.accountTurn.value)
    }

    @Test
    fun `#1384 restoring the saved session is still the start`() {
        val saved = a.copy(userId = "alice".toUserId())
        val inRoom = a.copy(userId = "bob".toUserId())
        val starting = ActiveServerHolder()

        starting.switchTo(saved, expected = ActiveServer.NONE)
        starting.switchTo(inRoom, expected = saved)

        assertEquals(inRoom.userId, starting.accountTurn.value.userId)
        assertEquals(true, starting.accountTurn.value.atStart)
    }

    @Test
    fun `#1384 after another user was on, a restore is not the start`() {
        val saved = a.copy(userId = "alice".toUserId())
        val starting = ActiveServerHolder(saved)

        // Away and back: the value is the saved one again, and the turn is not.
        starting.onSameServer { it.copy(userId = null) }
        starting.onSameServer { saved }
        starting.switchTo(b, expected = saved)

        assertEquals(false, starting.accountTurn.value.atStart)
    }

    @Test
    fun `#1437 an account that was left keeps the last value it had`() {
        val onA = a.copy(userId = "u".toUserId(), accessToken = "t")
        val holder = ActiveServerHolder(onA)
        holder.onSameServer { it.copy(baseUrl = "http://lan", accessToken = "t2") }
        holder.onSameServer { it.copy(userId = null, accessToken = null) }
        val refused = b.copy(userId = "u".toUserId())
        assertEquals(false, holder.switchTo(refused, expected = onA))

        assertEquals(
            onA.copy(baseUrl = "http://lan", accessToken = "t2"),
            holder.lastOf(onA.account!!),
        )
        assertEquals(null, holder.lastOf(refused.account!!))
    }
}
