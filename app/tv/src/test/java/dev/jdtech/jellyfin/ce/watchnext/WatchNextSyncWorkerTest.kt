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
import dev.jdtech.jellyfin.domain.common.model.asString
import dev.jdtech.jellyfin.domain.common.model.toServerId
import dev.jdtech.jellyfin.domain.common.model.toUserId
import dev.jdtech.jellyfin.domain.server.model.ServerException
import dev.jdtech.jellyfin.domain.server.model.User
import dev.jdtech.jellyfin.domain.server.port.ServerSession
import dev.jdtech.jellyfin.settings.domain.AppPreferences
import dev.jdtech.jellyfin.testing.fakeRole
import dev.jdtech.jellyfin.testing.kotlinName
import kotlin.test.assertEquals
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
 * not keep showing their items. The row has a visible program (12) and one the user removed (15).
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
    fun `the row of the current user stays, also when the server does not answer`() {
        assertEquals(Result.retry(), sync(currentUser = alice))

        assertEquals(emptyList(), deleted)
        assertEquals(1, serverRequests)
    }

    /** One run with Alice's login on the client and [currentUser] in the database. */
    private fun sync(currentUser: User?): Result = runBlocking {
        TestListenableWorkerBuilder<WatchNextSyncWorker>(context)
            .setWorkerFactory(
                object : WorkerFactory() {
                    override fun createWorker(
                        appContext: Context,
                        workerClassName: String,
                        workerParameters: WorkerParameters,
                    ) = worker(appContext, workerParameters, currentUser)
                },
            )
            .build()
            .doWork()
    }

    private fun worker(context: Context, parameters: WorkerParameters, currentUser: User?) =
        WatchNextSyncWorker(
            context = context,
            workerParams = parameters,
            appPreferences =
                AppPreferences(context.getSharedPreferences("watch-next", Context.MODE_PRIVATE)),
            serverSession = {
                fakeRole<ServerSession> { _, method, _ ->
                    if (method.kotlinName == "getUserId") alice.id.asString()
                    else throw UnsupportedOperationException(method.kotlinName)
                }
            },
            currentServer = CurrentServerId { serverId },
            storedUsers = {
                fakeRole<StoredUsers> { _, method, _ ->
                    if (method.kotlinName == "currentUser") currentUser
                    else throw UnsupportedOperationException(method.kotlinName)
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
            return 1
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
