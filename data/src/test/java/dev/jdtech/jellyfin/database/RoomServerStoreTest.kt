package dev.jdtech.jellyfin.database

import android.app.Application
import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import dev.jdtech.jellyfin.domain.common.model.ServerAddressId
import dev.jdtech.jellyfin.domain.common.model.toItemId
import dev.jdtech.jellyfin.domain.common.model.toServerId
import dev.jdtech.jellyfin.domain.common.model.toUserId
import dev.jdtech.jellyfin.domain.server.model.ProfileLockType
import dev.jdtech.jellyfin.domain.server.model.Server
import dev.jdtech.jellyfin.domain.server.model.ServerAddress
import dev.jdtech.jellyfin.domain.server.model.ServerType
import dev.jdtech.jellyfin.domain.server.model.ServerWithAddressAndUser
import dev.jdtech.jellyfin.domain.server.model.ServerWithAddresses
import dev.jdtech.jellyfin.domain.server.model.User
import dev.jdtech.jellyfin.models.UserDataEntity
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.junit.jupiter.RobolectricExtension

/**
 * #899: [RoomServerStore] over a real Room database. What a caller writes through the store comes
 * back the same, field by field, so the mappers between the domain models and the Room rows lose
 * nothing; and the observing methods follow later writes.
 */
@ExtendWith(RobolectricExtension::class)
@Config(sdk = [34], application = Application::class)
class RoomServerStoreTest {
    private val room =
        Room.inMemoryDatabaseBuilder(
                RuntimeEnvironment.getApplication(),
                ServerDatabase::class.java,
            )
            .setDriver(AndroidSQLiteDriver())
            .build()
    private val store = RoomServerStore(room.getServerDatabaseDao())

    @AfterEach fun close() = room.close()

    private val serverId = "server-1".toServerId()
    private val address = ServerAddress(ServerAddressId.random(), serverId, "http://10.0.0.2:8096")
    // CE (#1167): saved second, so the store puts it second in the order.
    private val other =
        ServerAddress(ServerAddressId.random(), serverId, "https://media.example.org", position = 1)

    /** Every field away from its default, so a mapper that drops one is seen. */
    private val user =
        User(
            id = "00000000-0000-0000-0000-00000000000a".toUserId(),
            name = "Alice",
            serverId = serverId,
            accessToken = "token-a",
            primaryImageTag = "tag-a",
            pinHash = "hash-a",
            pinSalt = "salt-a",
            pinOnStart = false,
            lockType = ProfileLockType.PATTERN.value,
        )
    private val bob =
        User(
            id = "00000000-0000-0000-0000-00000000000b".toUserId(),
            name = "Bob",
            serverId = serverId,
        )
    private val server =
        Server(
            id = serverId,
            name = "Home",
            currentServerAddressId = address.id,
            currentUserId = user.id,
            type = ServerType.EMBY.value,
            autoSwitchAddress = false,
        )

    private suspend fun save() {
        store.insertServer(server)
        store.insertAddress(address)
        store.insertAddress(other)
        store.insertUser(user)
        store.insertUser(bob)
    }

    @Test
    fun `every field of a server, its addresses and its users comes back`() = runBlocking {
        save()

        assertEquals(server, store.server(serverId))
        assertEquals(address, store.address(address.id))
        assertEquals(address, store.currentAddress(serverId))
        assertEquals(user, store.user(user.id))
        assertEquals(user, store.currentUser(serverId))
        assertEquals(setOf(user, bob), store.users(serverId).toSet())
        assertEquals(
            ServerWithAddressAndUser(server, address, user),
            store.serverWithAddressAndUser(serverId),
        )
        val withAddresses = store.serverWithAddresses(serverId)
        assertEquals(ServerWithAddresses(server, withAddresses.addresses, user), withAddresses)
        assertEquals(setOf(address, other), withAddresses.addresses.toSet())
        assertEquals(listOf(withAddresses), store.serversWithAddresses())
    }

    @Test
    fun `a deleted server takes the user data of its users, also what was not sent`() =
        runBlocking {
            save()
            val otherServer = server.copy(id = "server-2".toServerId(), currentUserId = null)
            val carol =
                bob.copy(
                    id = "00000000-0000-0000-0000-00000000000c".toUserId(),
                    serverId = otherServer.id,
                )
            store.insertServer(otherServer)
            store.insertUser(carol)
            // CE (#718): both servers can have the item.
            val itemId = "00000000-0000-0000-0000-000000000040".toItemId()
            val dao = room.getServerDatabaseDao()
            for (owner in listOf(user, bob, carol)) {
                dao.insertUserData(
                    UserDataEntity(
                        userId = owner.id,
                        itemId = itemId,
                        played = false,
                        favorite = false,
                        playbackPositionTicks = 1L,
                        toBeSynced = owner != bob,
                    ),
                )
            }

            store.deleteServer(serverId)

            assertNull(store.server(serverId))
            assertEquals(emptyList(), store.users(serverId))
            assertNull(dao.getUserData(itemId, user.id))
            assertNull(dao.getUserData(itemId, bob.id))
            assertEquals(1L, dao.getUserData(itemId, carol.id)?.playbackPositionTicks)
            assertEquals(otherServer, store.server(otherServer.id))
        }

    @Test
    fun `the user of a server who is saved for its copy is nobody's current user there`() =
        runBlocking {
            save()
            val copy = server.copy(id = "server-2".toServerId(), currentServerAddressId = null)
            store.insertServer(copy)
            val onCopy = user.copy(serverId = copy.id, accessToken = "token-of-the-copy")

            // #1427: the same user id, as two copies of one server have.
            store.insertUser(onCopy)

            assertNull(store.currentUser(serverId))
            assertNull(store.observeCurrentUser(serverId).first())
            assertNull(store.observeCurrentUserId(serverId).first())
            assertNull(store.serverWithAddressAndUser(serverId)?.user)
            assertNull(store.observeServerWithAddressAndUser(serverId).first()?.user)
            assertNull(store.serverWithAddresses(serverId).user)
            assertEquals(
                mapOf(serverId to null, copy.id to onCopy),
                store.serversWithAddresses().associate { it.server.id to it.user },
            )
            assertEquals(onCopy, store.currentUser(copy.id))
            assertEquals(onCopy.id, store.observeCurrentUserId(copy.id).first())

            // Signing in on the server again moves the row back.
            store.insertUser(user)
            assertEquals(user, store.currentUser(serverId))
            assertEquals(user.id, store.observeCurrentUserId(serverId).first())
            assertNull(store.currentUser(copy.id))
        }

    @Test
    fun `each server and user write changes its own column and keeps the others`() = runBlocking {
        save()

        store.renameServer(serverId, "Renamed")
        assertEquals(server.copy(name = "Renamed"), store.server(serverId))

        store.setCurrentAddress(serverId, other.id)
        assertEquals(other, store.currentAddress(serverId))
        assertEquals(
            server.copy(name = "Renamed", currentServerAddressId = other.id),
            store.server(serverId),
        )

        store.setCurrentUser(serverId, bob.id)
        assertEquals(bob, store.currentUser(serverId))
        assertEquals(
            server.copy(
                name = "Renamed",
                currentServerAddressId = other.id,
                currentUserId = bob.id,
            ),
            store.server(serverId),
        )

        store.setUserImageTag(user.id, "tag-b")
        store.setUserPinOnStart(user.id, true)
        assertEquals(user.copy(primaryImageTag = "tag-b", pinOnStart = true), store.user(user.id))

        store.setUserPin(user.id, "hash-pin", "salt-pin")
        assertEquals(
            user.copy(
                primaryImageTag = "tag-b",
                pinOnStart = true,
                pinHash = "hash-pin",
                pinSalt = "salt-pin",
                lockType = ProfileLockType.PIN.value,
            ),
            store.user(user.id),
        )
    }

    @Test
    fun `a new token keeps the lock of a profile`() = runBlocking {
        save()
        store.setUserPinOnStart(user.id, false)

        store.setUserPattern(user.id, "hash-pattern", "salt-pattern")
        store.setUserToken(user.id, "token-b")
        val pattern =
            user.copy(
                accessToken = "token-b",
                pinHash = "hash-pattern",
                pinSalt = "salt-pattern",
                pinOnStart = false,
                lockType = ProfileLockType.PATTERN.value,
            )
        assertEquals(pattern, store.user(user.id))

        store.setUserPin(user.id, "hash-pin", "salt-pin")
        store.setUserToken(user.id, "token-c")
        assertEquals(
            pattern.copy(
                accessToken = "token-c",
                pinHash = "hash-pin",
                pinSalt = "salt-pin",
                lockType = ProfileLockType.PIN.value,
            ),
            store.user(user.id),
        )
    }

    @Test
    fun `a column write to a server that is not saved does nothing`() = runBlocking {
        save()
        val missing = "server-2".toServerId()

        store.renameServer(missing, "Renamed")
        store.setCurrentAddress(missing, other.id)
        store.setCurrentUser(missing, bob.id)
        store.clearCurrentUser(missing)

        assertNull(store.server(missing))
        assertEquals(listOf(server), store.serversWithAddresses().map { it.server })
    }

    @Test
    fun `a sign-out between a read and an address change is kept`() = runBlocking {
        // #988: the address selection read the row before the sign-out cleared its user; it
        // writes only the address, so the server stays without a user.
        save()
        val read = checkNotNull(store.server(serverId))

        store.clearCurrentUser(serverId)
        store.setCurrentAddress(read.id, other.id)

        assertEquals(
            server.copy(currentServerAddressId = other.id, currentUserId = null),
            store.server(serverId),
        )
    }

    @Test
    fun `clearing the current user leaves the server without one`() = runBlocking {
        save()

        store.clearCurrentUser(serverId)

        assertNull(store.currentUser(serverId))
        assertNull(store.server(serverId)?.currentUserId)
        assertEquals(user, store.user(user.id))
        assertNull(store.serverWithAddressAndUser(serverId)?.user)
    }

    @Test
    fun `the observing methods emit again after a write`() = runBlocking {
        save()

        val sessions = twoValues(store.observeServerWithAddressAndUser(serverId))
        val users = twoValues(store.observeCurrentUser(serverId))
        val ids = twoValues(store.observeCurrentUserId(serverId))
        // Each has its first value before the write, so the second can only come from the write.
        withTimeout(5_000) { listOf(sessions, users, ids).forEach { it.first.await() } }

        store.setCurrentUser(serverId, bob.id)

        withTimeout(5_000) {
            assertEquals(
                listOf(
                    ServerWithAddressAndUser(server, address, user),
                    ServerWithAddressAndUser(server.copy(currentUserId = bob.id), address, bob),
                ),
                sessions.all.await(),
            )
            assertEquals(listOf(user, bob), users.all.await())
            assertEquals(listOf(user.id, bob.id), ids.all.await())
        }
    }

    private class TwoValues<T>(val first: CompletableDeferred<Unit>, val all: Deferred<List<T>>)

    /**
     * The first two values of [flow], collected on another thread; [TwoValues.first] says when one
     * came.
     */
    private fun <T> CoroutineScope.twoValues(flow: Flow<T>): TwoValues<T> {
        val first = CompletableDeferred<Unit>()
        val all = async(Dispatchers.IO) { flow.onEach { first.complete(Unit) }.take(2).toList() }
        return TwoValues(first, all)
    }

    /**
     * CE (#1167): a new address goes last, a saved one keeps its place, and the order is written.
     */
    @Test
    fun `addresses keep the server's order`() = runBlocking {
        store.insertServer(server)
        store.insertAddress(address)
        // The position a caller passes is not read: the store puts a new address last.
        store.insertAddress(other.copy(position = 7))
        val third = ServerAddress(ServerAddressId.random(), serverId, "https://third.example.org")
        store.insertAddress(third)
        assertEquals(
            listOf(address.id to 0, other.id to 1, third.id to 2),
            store.serverWithAddresses(serverId).addresses.map { it.id to it.position },
        )

        store.setAddressOrder(serverId, listOf(third.id, address.id, other.id))
        // Saved again, as the add-server flow does: its place stays.
        store.insertAddress(address)
        assertEquals(
            listOf(third.id, address.id, other.id),
            store.serverWithAddresses(serverId).addresses.map { it.id },
        )
    }

    @Test
    fun `the automatic switch is written on its own`() = runBlocking {
        store.insertServer(server.copy(autoSwitchAddress = true))
        store.setAutoSwitchAddress(serverId, false)
        assertEquals(server, store.server(serverId))
        store.setAutoSwitchAddress(serverId, true)
        assertEquals(server.copy(autoSwitchAddress = true), store.server(serverId))
    }
}
