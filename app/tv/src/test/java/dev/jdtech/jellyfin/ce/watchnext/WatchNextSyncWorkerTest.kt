package dev.jdtech.jellyfin.ce.watchnext

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.MatrixCursor
import android.net.Uri
import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.tvprovider.media.tv.TvContractCompat
import androidx.work.ListenableWorker.Result
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.TestListenableWorkerBuilder
import dev.jdtech.jellyfin.application.catalog.port.ItemCatalog
import dev.jdtech.jellyfin.application.catalog.port.ItemLists
import dev.jdtech.jellyfin.application.server.port.CurrentServerId
import dev.jdtech.jellyfin.application.server.port.StoredUsers
import dev.jdtech.jellyfin.database.ServerDatabase
import dev.jdtech.jellyfin.database.ServerDatabaseStartup
import dev.jdtech.jellyfin.domain.catalog.port.ImagePort
import dev.jdtech.jellyfin.domain.common.model.UserId
import dev.jdtech.jellyfin.domain.common.model.asString
import dev.jdtech.jellyfin.domain.common.model.toServerId
import dev.jdtech.jellyfin.domain.common.model.toUserId
import dev.jdtech.jellyfin.domain.server.model.ServerException
import dev.jdtech.jellyfin.domain.server.model.User
import dev.jdtech.jellyfin.domain.server.port.ServerSession
import dev.jdtech.jellyfin.settings.domain.AppPreferences
import dev.jdtech.jellyfin.testing.asUserId
import dev.jdtech.jellyfin.testing.fakeRole
import dev.jdtech.jellyfin.testing.kotlinName
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.junit.jupiter.RobolectricExtension
import org.robolectric.shadows.ShadowContentResolver

/**
 * #1408: after a cancelled PIN the client still has the login of that user, but the launcher must
 * not keep showing their items. What they removed from the row is kept until they are removed from
 * this device. The row has a visible program (12) and one the user removed (15).
 */
@ExtendWith(RobolectricExtension::class)
@Config(sdk = [34], application = Application::class)
class WatchNextSyncWorkerTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val serverId = "server".toServerId()
    private val alice =
        User("11111111-1111-1111-1111-111111111111".toUserId(), "Alice", serverId, "token")

    private val room =
        Room.inMemoryDatabaseBuilder(context, ServerDatabase::class.java)
            .setDriver(AndroidSQLiteDriver())
            .build()
    private val deleted = mutableListOf<Uri>()
    private var serverRequests = 0
    private var deleteAnswer = 1
    private var programsReadable = true
    private val store =
        WatchNextStore(context).apply {
            ownerUserId = alice.id.asString()
            dismissed = mapOf("removed" to 1000L)
        }

    init {
        ShadowContentResolver.registerProviderInternal("android.media.tv", TvProvider())
    }

    @AfterEach fun close() = room.close()

    @Test
    fun `the row is cleared after a cancelled PIN, and what the user removed is kept`() {
        assertEquals(Result.success(), sync(currentUser = null))

        assertEquals(listOf(TvContractCompat.buildWatchNextProgramUri(12L)), deleted)
        assertEquals(0, serverRequests)
        assertEquals(alice.id.asString(), store.ownerUserId)
        assertEquals(mapOf("removed" to 1000L), store.dismissed)
    }

    @Test
    fun `what the user removed is kept after a restart too`() {
        assertEquals(Result.success(), sync(currentUser = null, clientUserId = null))

        assertEquals(listOf(TvContractCompat.buildWatchNextProgramUri(12L)), deleted)
        assertEquals(mapOf("removed" to 1000L), store.dismissed)
    }

    @Test
    fun `a row that could not be cleared is tried again, a few times`() {
        deleteAnswer = -1
        assertEquals(Result.retry(), sync(currentUser = null))
        assertEquals(Result.failure(), sync(currentUser = null, attempt = 3))

        deleteAnswer = 1
        programsReadable = false
        assertEquals(Result.retry(), sync(currentUser = null))
        assertEquals(mapOf("removed" to 1000L), store.dismissed)
    }

    @Test
    fun `everything goes once the user is signed out or removed`() {
        for (clientUserId in listOf(null, alice.id)) {
            deleted.clear()
            store.ownerUserId = alice.id.asString()
            store.dismissed = mapOf("removed" to 1000L)

            val result = sync(currentUser = null, clientUserId = clientUserId, saved = emptyList())

            assertEquals(Result.success(), result)
            assertEquals(listOf(TvContractCompat.WatchNextPrograms.CONTENT_URI), deleted)
            assertNull(store.ownerUserId)
            assertEquals(emptyMap(), store.dismissed)
        }
    }

    @Test
    fun `the row of the current user stays, also when the server does not answer`() {
        assertEquals(Result.retry(), sync(currentUser = alice))

        assertEquals(emptyList(), deleted)
        assertEquals(1, serverRequests)
    }

    /** One run with [clientUserId] on the client, and [currentUser] and [saved] in the database. */
    private fun sync(
        currentUser: User?,
        clientUserId: UserId? = alice.id,
        saved: List<User> = listOf(alice),
        attempt: Int = 0,
    ): Result = runBlocking {
        TestListenableWorkerBuilder<WatchNextSyncWorker>(context)
            .setRunAttemptCount(attempt)
            .setWorkerFactory(
                object : WorkerFactory() {
                    override fun createWorker(
                        appContext: Context,
                        workerClassName: String,
                        workerParameters: WorkerParameters,
                    ) = worker(appContext, workerParameters, currentUser, clientUserId, saved)
                },
            )
            .build()
            .doWork()
    }

    private fun worker(
        context: Context,
        parameters: WorkerParameters,
        currentUser: User?,
        clientUserId: UserId?,
        saved: List<User>,
    ) =
        WatchNextSyncWorker(
            context = context,
            workerParams = parameters,
            appPreferences =
                AppPreferences(context.getSharedPreferences("watch-next", Context.MODE_PRIVATE)),
            serverSession = {
                fakeRole<ServerSession> { _, method, _ ->
                    if (method.kotlinName == "getUserId") clientUserId
                    else throw UnsupportedOperationException(method.kotlinName)
                }
            },
            currentServer = CurrentServerId { serverId },
            storedUsers = {
                fakeRole<StoredUsers> { _, method, args ->
                    when (method.kotlinName) {
                        "currentUser" -> currentUser
                        "user" -> saved.firstOrNull { it.id == args[0].asUserId() }
                        else -> throw UnsupportedOperationException(method.kotlinName)
                    }
                }
            },
            databaseStartup = ServerDatabaseStartup(room),
            lists = {
                fakeRole<ItemLists> { _, _, _ ->
                    serverRequests++
                    throw ServerException.Unreachable()
                }
            },
            catalog = { fakeRole<ItemCatalog> { _, method, _ -> error(method.kotlinName) } },
            images = { fakeRole<ImagePort> { _, method, _ -> error(method.kotlinName) } },
            publisher = WatchNextPublisher(context),
            store = store,
        )

    private inner class TvProvider : ContentProvider() {
        override fun onCreate() = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ) =
            if (!programsReadable) null
            else
                MatrixCursor(arrayOf("_id", "browsable")).apply {
                    addRow(arrayOf(12L, 1))
                    addRow(arrayOf(15L, 0))
                }

        override fun delete(
            uri: Uri,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int {
            deleted.add(uri)
            return deleteAnswer
        }

        override fun getType(uri: Uri): String? = null

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null

        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?,
        ) = 0
    }
}
