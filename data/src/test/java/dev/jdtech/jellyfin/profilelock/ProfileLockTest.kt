package dev.jdtech.jellyfin.profilelock

import dev.jdtech.jellyfin.application.profiles.port.UserLocks
import dev.jdtech.jellyfin.application.profiles.service.ProfileLock
import dev.jdtech.jellyfin.application.profiles.service.ProfileLockEntry
import dev.jdtech.jellyfin.application.server.port.StoredUsers
import dev.jdtech.jellyfin.domain.common.model.UserId
import dev.jdtech.jellyfin.domain.common.model.toServerId
import dev.jdtech.jellyfin.domain.common.model.toUserId
import dev.jdtech.jellyfin.domain.server.model.ProfileLockType
import dev.jdtech.jellyfin.domain.server.model.User
import dev.jdtech.jellyfin.domain.server.port.ActiveServer
import dev.jdtech.jellyfin.domain.server.port.ActiveServerHolder
import dev.jdtech.jellyfin.testing.FakeRoles
import dev.jdtech.jellyfin.testing.asUserId
import dev.jdtech.jellyfin.testing.kotlinName
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test

class ProfileLockTest {
    private val alice =
        User(
            id = UUID.randomUUID().toString().toUserId(),
            name = "Alice",
            serverId = "s".toServerId(),
        )
    private val bob =
        User(
            id = UUID.randomUUID().toString().toUserId(),
            name = "Bob",
            serverId = "s".toServerId(),
        )
    private val users = mutableMapOf(alice.id to alice, bob.id to bob)
    private val active =
        ActiveServerHolder(ActiveServer(serverId = "s".toServerId(), userId = alice.id))
    private val lock = newLock()

    /** The lock of a process that starts now. */
    private fun newLock() = ProfileLock(fakeStore(users).role(), fakeStore(users).role(), active)

    private fun putOn(user: User?) = active.onSameServer { it.copy(userId = user?.id) }

    @Test
    fun `set, verify and clear a PIN`() = runBlocking {
        assertFalse(lock.hasPin(alice.id))

        lock.setPin(alice.id, "1234")

        assertTrue(lock.hasPin(alice.id))
        assertNotNull(users.getValue(alice.id).pinSalt)
        assertFalse(users.getValue(alice.id).pinHash!!.contains("1234"))
        assertTrue(lock.verifyPin(alice.id, "1234"))
        assertFalse(lock.verifyPin(alice.id, "4321"))

        lock.clearPin(alice.id)

        assertFalse(lock.hasPin(alice.id))
        assertNull(users.getValue(alice.id).pinHash)
        assertNull(users.getValue(alice.id).pinSalt)
    }

    @Test
    fun `a PIN of three digits is refused`(): Unit = runBlocking {
        assertFailsWith<IllegalArgumentException> { lock.setPin(alice.id, "123") }
    }

    @Test
    fun `setting a PIN unlocks that profile`() = runBlocking {
        lock.setPin(alice.id, "1234")

        assertFalse(lock.isLocked(users[alice.id]))
        assertFalse(lock.needsPinToSwitch(alice.id))
    }

    @Test
    fun `switching to another profile locks the first one again`() = runBlocking {
        lock.setPin(alice.id, "1234")
        lock.unlock(bob.id)
        putOn(bob)

        assertTrue(lock.needsPinToSwitch(alice.id))
        assertFalse(lock.needsPinToSwitch(bob.id))
        // Bob is current now, and his profile is open.
        assertFalse(lock.isLocked(users[bob.id]))
    }

    @Test
    fun `a new process starts locked`() = runBlocking {
        lock.setPin(alice.id, "1234")
        val restarted = newLock()

        assertTrue(restarted.needsPinToSwitch(alice.id))
        assertTrue(restarted.isLocked(users[alice.id]))
    }

    @Test
    fun `the start lock follows the profile's setting`() = runBlocking {
        lock.setPin(alice.id, "1234")
        lock.setPinOnStart(alice.id, false)

        val restarted = newLock()

        assertFalse(restarted.isLocked(users[alice.id]))
        assertFalse(restarted.isLocked(users[bob.id]))
        assertFalse(restarted.isLocked(null))
    }

    @Test
    fun `#1384 another user who is put on without an unlock locks the first one`() = runBlocking {
        lock.setPin(alice.id, "1234")
        putOn(bob)

        assertTrue(lock.needsPinToSwitch(alice.id))
        assertFalse(lock.needsPinToSwitch(bob.id))
        assertFalse(lock.isLocked(users[bob.id]))
    }

    @Test
    fun `#1384 a profile that comes back without its PIN is locked`() = runBlocking {
        lock.setPin(alice.id, "1234")
        // Also when the start does not ask: this is not the start.
        lock.setPinOnStart(alice.id, false)
        val here = active.value
        active.switchTo(ActiveServer(serverId = "other".toServerId(), userId = bob.id))
        active.switchTo(here)

        assertTrue(lock.needsPinToSwitch(alice.id))
        assertTrue(lock.isLocked(users[alice.id]))

        lock.unlock(alice.id)

        assertFalse(lock.needsPinToSwitch(alice.id))
        assertFalse(lock.isLocked(users[alice.id]))
    }

    @Test
    fun `#1384 the start keeps its setting when the saved session is corrected`() = runBlocking {
        lock.setPin(alice.id, "1234")
        lock.setPinOnStart(alice.id, false)
        lock.setPin(bob.id, "4321")
        val stale = ActiveServer(serverId = "s".toServerId(), userId = bob.id)
        val starting = ActiveServerHolder()
        starting.switchTo(stale, expected = ActiveServer.NONE)
        val restarted = ProfileLock(fakeStore(users).role(), fakeStore(users).role(), starting)

        starting.switchTo(stale.copy(userId = alice.id), expected = stale)

        assertFalse(restarted.isLocked(users[alice.id]))
        // With the setting on it asks, corrected or not.
        assertTrue(restarted.isLocked(users.getValue(alice.id).copy(pinOnStart = true)))

        // A later way back to her is not the start.
        starting.onSameServer { stale }
        starting.onSameServer { it.copy(userId = alice.id) }
        assertTrue(restarted.isLocked(users[alice.id]))
    }

    @Test
    fun `#1384 an unlock for a switch that never came does not count later`() = runBlocking {
        lock.setPin(bob.id, "4321")
        lock.unlock(bob.id)

        // Somebody else comes on first.
        active.switchTo(ActiveServer(serverId = "other".toServerId()))
        assertTrue(lock.needsPinToSwitch(bob.id))
        putOn(bob)

        assertTrue(lock.needsPinToSwitch(bob.id))
        assertTrue(lock.isLocked(users[bob.id]))
    }

    @Test
    fun `#1384 a sign-out locks the profile`() = runBlocking {
        lock.setPin(alice.id, "1234")
        putOn(null)

        assertTrue(lock.needsPinToSwitch(alice.id))
    }

    @Test
    fun `#1384 another address or token does not lock the profile`() = runBlocking {
        lock.setPin(alice.id, "1234")
        active.onSameServer { it.copy(baseUrl = "http://other", accessToken = "new") }

        assertFalse(lock.needsPinToSwitch(alice.id))
        assertFalse(lock.isLocked(users[alice.id]))
    }

    @Test
    fun `the lock does not show at any step of an ordinary switch`() = runBlocking {
        lock.setPin(alice.id, "1234")
        lock.setPin(bob.id, "4321")
        lock.unlock(alice.id)

        lock.unlock(bob.id)
        assertFalse(lock.isLocked(users[alice.id]))
        // The database first, then the client, and the other way round for a late report.
        assertFalse(lock.isLocked(users[bob.id]))
        putOn(bob)
        assertFalse(lock.isLocked(users[alice.id]))
        assertFalse(lock.isLocked(users[bob.id]))
    }

    @Test
    fun `#1384 the lock is reported again for each turn and each unlock`() = runBlocking {
        lock.setPin(alice.id, "1234")
        val reported = mutableListOf<Boolean>()
        val collecting =
            launch(Dispatchers.Unconfined) {
                lock.observeLocked(flowOf(users[alice.id])).collect { reported += it }
            }
        putOn(bob)
        putOn(alice)
        assertTrue(reported.last())

        lock.unlock(alice.id)
        assertFalse(reported.last())
        collecting.cancel()
    }

    @Test
    fun `a profile without a PIN verifies anything`() = runBlocking {
        assertTrue(lock.verifyPin(bob.id, "0000"))
        assertFalse(lock.verifyPin(UUID.randomUUID().toString().toUserId(), "0000"))
    }

    @Test
    fun `set, verify and clear a pattern`() = runBlocking {
        val pattern = listOf(0, 1, 2, 5, 8)
        lock.setPattern(alice.id, pattern)

        assertTrue(lock.hasPin(alice.id))
        assertEquals(ProfileLockType.PATTERN, lock.lockType(alice.id))
        assertEquals("pattern", users.getValue(alice.id).lockType)
        assertFalse(users.getValue(alice.id).pinHash!!.contains("0-1-2-5-8"))
        assertTrue(lock.verifyPattern(alice.id, pattern))
        assertFalse(lock.verifyPattern(alice.id, listOf(8, 5, 2, 1, 0)))
        assertFalse(lock.verifyPattern(alice.id, listOf(0, 1, 2, 5)))

        lock.clearPin(alice.id)

        assertNull(lock.lockType(alice.id))
        assertEquals("pin", users.getValue(alice.id).lockType)
        assertNull(users.getValue(alice.id).pinHash)
    }

    @Test
    fun `a pattern of three dots is refused`(): Unit = runBlocking {
        assertFailsWith<IllegalArgumentException> { lock.setPattern(alice.id, listOf(0, 1, 2)) }
    }

    @Test
    fun `a pattern that uses a dot twice is refused`(): Unit = runBlocking {
        assertFailsWith<IllegalArgumentException> { lock.setPattern(alice.id, listOf(0, 1, 2, 1)) }
    }

    @Test
    fun `a profile has one lock type at a time`() = runBlocking {
        lock.setPin(alice.id, "1234")
        lock.setPattern(alice.id, listOf(6, 3, 0, 1, 2))

        assertEquals(ProfileLockType.PATTERN, lock.lockType(alice.id))
        assertFalse(lock.verifyPin(alice.id, "1234"))
        assertTrue(lock.verifyPattern(alice.id, listOf(6, 3, 0, 1, 2)))

        lock.setPin(alice.id, "1234")

        assertEquals(ProfileLockType.PIN, lock.lockType(alice.id))
        assertTrue(lock.verifyPin(alice.id, "1234"))
        assertFalse(lock.verifyPattern(alice.id, listOf(6, 3, 0, 1, 2)))
    }

    @Test
    fun `digits never unlock a pattern, whatever they spell`() = runBlocking {
        lock.setPattern(alice.id, listOf(1, 2, 3, 4))

        assertFalse(lock.verifyPin(alice.id, "1234"))
        assertFalse(lock.verify(alice.id, ProfileLockEntry.Pin("1-2-3-4")))
        assertTrue(lock.verify(alice.id, ProfileLockEntry.Pattern(listOf(1, 2, 3, 4))))
    }

    @Test
    fun `setting a pattern unlocks that profile and locks it in a new process`() = runBlocking {
        lock.setPattern(alice.id, listOf(0, 3, 6, 7))
        assertFalse(lock.needsPinToSwitch(alice.id))

        val restarted = newLock()
        assertTrue(restarted.needsPinToSwitch(alice.id))
        assertTrue(restarted.isLocked(users[alice.id]))
    }

    companion object {
        /** Just the user calls [ProfileLock] makes of its store, on an in-memory table. */
        fun fakeStore(users: MutableMap<UserId, User>): FakeRoles =
            FakeRoles(StoredUsers::class, UserLocks::class) { _, method, args ->
                when (method.kotlinName) {
                    "user" -> users[args[0].asUserId()]
                    "setUserPin" -> {
                        val id = args[0].asUserId()
                        users[id]?.let {
                            users[id] =
                                it.copy(
                                    pinHash = args[1] as String?,
                                    pinSalt = args[2] as String?,
                                    lockType = "pin",
                                )
                        }
                        Unit
                    }
                    "setUserPattern" -> {
                        val id = args[0].asUserId()
                        users[id]?.let {
                            users[id] =
                                it.copy(
                                    pinHash = args[1] as String,
                                    pinSalt = args[2] as String,
                                    lockType = "pattern",
                                )
                        }
                        Unit
                    }
                    "setUserPinOnStart" -> {
                        val id = args[0].asUserId()
                        users[id]?.let { users[id] = it.copy(pinOnStart = args[1] as Boolean) }
                        Unit
                    }
                    "toString" -> "FakeServerStore"
                    else -> throw UnsupportedOperationException(method.kotlinName)
                }
            }
    }
}
