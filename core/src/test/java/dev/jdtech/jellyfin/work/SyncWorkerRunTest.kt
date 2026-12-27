package dev.jdtech.jellyfin.work

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import dev.jdtech.jellyfin.application.catalog.service.DataChangeEvents
import dev.jdtech.jellyfin.application.downloads.port.SmartDownloadChecker
import dev.jdtech.jellyfin.application.playback.service.PlaybackEvents
import dev.jdtech.jellyfin.application.server.service.AddressFallback
import dev.jdtech.jellyfin.application.userdata.port.UserDataSyncRequester
import dev.jdtech.jellyfin.application.userdata.service.writeAndReport
import dev.jdtech.jellyfin.core.reachability.ServerReachability
import dev.jdtech.jellyfin.core.session.FakeServerSession
import dev.jdtech.jellyfin.database.RoomDownloadStore
import dev.jdtech.jellyfin.database.RoomPendingUserDataStore
import dev.jdtech.jellyfin.database.ServerDatabase
import dev.jdtech.jellyfin.database.ServerDatabaseDao
import dev.jdtech.jellyfin.domain.common.model.ItemId
import dev.jdtech.jellyfin.domain.common.model.UserId
import dev.jdtech.jellyfin.domain.common.model.asString
import dev.jdtech.jellyfin.domain.common.model.toItemId
import dev.jdtech.jellyfin.domain.common.model.toServerAddressId
import dev.jdtech.jellyfin.domain.common.model.toServerId
import dev.jdtech.jellyfin.domain.common.model.toUserId
import dev.jdtech.jellyfin.domain.server.model.AccountKey
import dev.jdtech.jellyfin.domain.server.model.ServerException
import dev.jdtech.jellyfin.domain.server.model.ServerType
import dev.jdtech.jellyfin.domain.userdata.model.PlayState
import dev.jdtech.jellyfin.domain.userdata.model.UnsentPart
import dev.jdtech.jellyfin.domain.userdata.port.ServerUserData
import dev.jdtech.jellyfin.domain.userdata.port.UserDataSyncPort
import dev.jdtech.jellyfin.domain.userdata.port.UserDataSyncPorts
import dev.jdtech.jellyfin.models.MovieEntity
import dev.jdtech.jellyfin.models.ServerAddressEntity
import dev.jdtech.jellyfin.models.ServerEntity
import dev.jdtech.jellyfin.models.ShowEntity
import dev.jdtech.jellyfin.models.UserDataEntity
import dev.jdtech.jellyfin.models.UserEntity
import dev.jdtech.jellyfin.settings.domain.AppPreferences
import dev.jdtech.jellyfin.testing.FakeNetworkSignals
import java.time.LocalDateTime
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.junit.jupiter.RobolectricExtension

/**
 * #762: a whole run of [SyncWorker] against a fake [UserDataSyncPort] and an in-memory Room
 * database, one test per outcome for a row written while the server was away. The decisions alone
 * are in [SyncWorkerDecisionsTest] and [LastPlayedDateSyncTest].
 */
@ExtendWith(RobolectricExtension::class)
@Config(sdk = [34], application = Application::class)
class SyncWorkerRunTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val room =
        Room.inMemoryDatabaseBuilder(context, ServerDatabase::class.java)
            .setDriver(AndroidSQLiteDriver())
            .build()
    private val database: ServerDatabaseDao = room.getServerDatabaseDao()
    private val preferences =
        AppPreferences(context.getSharedPreferences("sync-worker-run", Context.MODE_PRIVATE))
    private val port = FakeUserDataSyncPort()
    private val playback = PlaybackEvents()
    private val opened = mutableListOf<Triple<String, String?, UserId>>()

    @AfterEach fun close() = room.close()

    /** The saved server with its address and one user. */
    private suspend fun storeServer(
        type: String = ServerType.JELLYFIN.value,
        id: String = SERVER,
        address: String = ADDRESS,
    ) {
        val addressId = if (id == SERVER) ADDRESS_ID else COPY_ADDRESS_ID
        database.insertServer(
            ServerEntity(
                id = id.toServerId(),
                name = "Server",
                currentServerAddressId = addressId,
                currentUserId = USER_ID,
                type = type,
            ),
        )
        database.insertServerAddress(ServerAddressEntity(addressId, id.toServerId(), address))
        database.insertUser(
            UserEntity(
                id = USER_ID,
                name = "User",
                serverId = id.toServerId(),
                accessToken = TOKEN,
            ),
        )
    }

    /** A downloaded movie, so its row outlives the sync. */
    private suspend fun storeMovie() {
        database.insertMovie(
            MovieEntity(
                id = ITEM_ID,
                serverId = SERVER.toServerId(),
                name = "Movie",
                originalTitle = null,
                overview = "",
                runtimeTicks = 6_000_000_000L,
                premiereDate = null,
                communityRating = null,
                officialRating = null,
                status = "",
                productionYear = null,
                endDate = null,
                chapters = null,
            ),
        )
    }

    /** The row as playback wrote it while the server was away. */
    private suspend fun storeMarkedRow() {
        database.insertUserData(
            UserDataEntity(
                userId = USER_ID,
                itemId = ITEM_ID,
                played = false,
                favorite = false,
                playbackPositionTicks = LOCAL_POSITION,
                toBeSynced = true,
                lastPlayedDate = epochMillisOf(LOCAL_PLAYED),
            ),
        )
    }

    /** A stored show whose row a build before #1356 left played, favourite and marked. */
    private suspend fun storeMarkedShow() {
        database.insertShow(
            ShowEntity(
                id = SHOW_ID,
                serverId = SERVER.toServerId(),
                name = "Show",
                originalTitle = null,
                overview = "",
                runtimeTicks = 0L,
                communityRating = null,
                officialRating = null,
                status = "",
                productionYear = null,
                endDate = null,
            ),
        )
        database.insertUserData(
            UserDataEntity(
                userId = USER_ID,
                itemId = SHOW_ID,
                played = true,
                favorite = true,
                playbackPositionTicks = 0L,
                toBeSynced = true,
                lastPlayedDate = epochMillisOf(LOCAL_PLAYED),
            ),
        )
    }

    /** A row the server has: half watched, not a favourite, not marked. */
    private suspend fun storeSyncedRow() {
        storeMarkedRow()
        database.setUserDataToBeSynced(USER_ID, ITEM_ID, false)
    }

    /** #1355: a favourite made while the server is away, as the repository writes it. */
    private suspend fun favoriteOffline(
        requester: UserDataSyncRequester = UserDataSyncRequester {},
    ) = offline(UnsentPart.FAVORITE, requester) { it.withFavorite(true) }

    /** #1355: [change] as the repository writes it while the server is away. */
    private suspend fun offline(
        part: UnsentPart = UnsentPart.PROGRESS,
        requester: UserDataSyncRequester = UserDataSyncRequester {},
        change: (PlayState) -> PlayState,
    ) {
        writeAndReport(
            RoomDownloadStore(database),
            requester,
            AccountKey(SERVER.toServerId(), USER_ID),
            ITEM_ID,
            change,
            part = part,
        ) {
            throw ServerException.Unreachable()
        }
    }

    /** Another device marked the item unplayed: the server has no position and no date. */
    private fun clearedOnServer() {
        port.userData =
            mapOf(
                ITEM_ID to
                    ServerUserData(
                        itemId = ITEM_ID,
                        played = false,
                        favorite = false,
                        playbackPositionTicks = 0L,
                        lastPlayedDate = null,
                    ),
            )
    }

    private fun onServer(lastPlayed: LocalDateTime) {
        port.userData =
            mapOf(
                ITEM_ID to
                    ServerUserData(
                        itemId = ITEM_ID,
                        played = false,
                        favorite = false,
                        playbackPositionTicks = SERVER_POSITION,
                        lastPlayedDate = lastPlayed,
                    ),
            )
    }

    /** Counts the Smart Downloads checks and runs [during] in each. */
    private class CountingSmartDownloads(private val during: suspend () -> Unit = {}) :
        SmartDownloadChecker {
        @Volatile var checks = 0

        override suspend fun checkAll() {
            during()
            checks++
        }
    }

    private fun workerFactory(smartDownloads: SmartDownloadChecker): WorkerFactory {
        val ports = UserDataSyncPorts { baseUrl, accessToken, userId ->
            opened += Triple(baseUrl, accessToken, userId)
            port
        }
        return object : WorkerFactory() {
            override fun createWorker(
                appContext: Context,
                workerClassName: String,
                workerParameters: WorkerParameters,
            ) =
                SyncWorker(
                    appContext,
                    workerParameters,
                    RoomPendingUserDataStore(database),
                    mapOf(ServerType.JELLYFIN to ports),
                    smartDownloads,
                    playback,
                    DataChangeEvents(),
                )
        }
    }

    private fun run(
        smartDownloads: SmartDownloadChecker = SmartDownloadChecker.None,
    ): ListenableWorker.Result = runBlocking {
        TestListenableWorkerBuilder<SyncWorker>(context)
            .setWorkerFactory(workerFactory(smartDownloads))
            .build()
            .doWork()
    }

    /** The app's own requester, over the WorkManager of the test. */
    private fun userDataSync(): UserDataSync {
        val session = FakeServerSession()
        val fallback =
            AddressFallback(
                active = session.active,
                serverWithAddresses = { error("not asked") },
                selection = { _, _ -> false },
                answersAs = { _, _ -> false },
                checkTimeoutMs = { 60_000 },
            )
        return UserDataSync(
            workManager = { WorkManager.getInstance(context) },
            store = RoomPendingUserDataStore(database),
            serverSession = session,
            serverReachability =
                ServerReachability(FakeNetworkSignals(), session, preferences, fallback),
        )
    }

    private fun syncWork(): WorkInfo =
        WorkManager.getInstance(context)
            .getWorkInfosForUniqueWork(UserDataSync.UNIQUE_WORK_NAME)
            .get()
            .single()

    private fun waitFor(condition: () -> Boolean) {
        val until = System.currentTimeMillis() + 10_000
        while (!condition()) {
            check(System.currentTimeMillis() < until) { "Timed out" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
    }

    @Test
    fun `a change marked during the Smart Downloads check gets another run, 1419`() = runBlocking {
        storeServer()
        storeMovie()
        storeSyncedRow()
        onServer(lastPlayed = LOCAL_PLAYED)
        val sync = userDataSync()
        // The run is busy, so WorkManager drops this request (KEEP).
        val smartDownloads = CountingSmartDownloads { favoriteOffline(sync) }
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().setWorkerFactory(workerFactory(smartDownloads)).build(),
        )

        sync.request()
        val first = syncWork()
        assertNotNull(WorkManagerTestInitHelper.getTestDriver(context))
            .setAllConstraintsMet(first.id)
        waitFor { smartDownloads.checks == 1 && syncWork().state != WorkInfo.State.RUNNING }

        assertTrue(assertNotNull(database.getUserData(ITEM_ID, USER_ID)).toBeSynced)
        val after = syncWork()
        assertEquals(first.id, after.id)
        assertEquals(WorkInfo.State.ENQUEUED, after.state)
        assertEquals(1, after.runAttemptCount)

        assertEquals(ListenableWorker.Result.success(), run())
        assertEquals(listOf("setFavorite ${ITEM_ID.asString()} true"), port.writes)
        WorkManagerTestInitHelper.closeWorkDatabase()
    }

    @Test
    fun `a change of a user the run has left goes before the Smart Downloads check, 1419`() =
        runBlocking {
            storeServer()
            storeMovie()
            storeSyncedRow()
            val second = "00000000-0000-0000-0000-000000000002".toUserId()
            database.insertUser(UserEntity(second, "Second", SERVER.toServerId(), TOKEN))
            database.insertUserData(
                assertNotNull(database.getUserData(ITEM_ID, USER_ID))
                    .copy(userId = second, toBeSynced = true),
            )
            port.whileWriting = { favoriteOffline() }
            val smartDownloads = CountingSmartDownloads()

            assertEquals(ListenableWorker.Result.retry(), run(smartDownloads))

            assertEquals(listOf(USER_ID, second), opened.map { it.third })
            assertEquals(0, smartDownloads.checks)
        }

    @Test
    fun `a row the server refuses asks for no other run, 1419`() = runBlocking {
        storeServer()
        storeMovie()
        storeMarkedRow()
        port.failPut = ServerException.HttpStatus(403)
        val smartDownloads = CountingSmartDownloads()

        assertEquals(ListenableWorker.Result.success(), run(smartDownloads))

        assertTrue(assertNotNull(database.getUserData(ITEM_ID, USER_ID)).toBeSynced)
        assertEquals(1, smartDownloads.checks)
    }

    @Test
    fun `a change its server refused is not offered to a copy of that server, 1418`() =
        runBlocking {
            storeServer()
            storeMovie()
            storeSyncedRow()
            favoriteOffline()
            port.failPut = ServerException.HttpStatus(403)
            run()
            assertEquals(listOf("setFavorite ${ITEM_ID.asString()} true"), port.writes)

            // The same user signs in on the copy: Room has one row per user id, so it moves there.
            port.failPut = null
            port.calls.clear()
            storeServer(id = COPY, address = COPY_ADDRESS)
            assertEquals(ListenableWorker.Result.success(), run())

            assertEquals(emptyList(), port.writes)
            assertTrue(assertNotNull(database.getUserData(ITEM_ID, USER_ID)).toBeSynced)

            // Back on the first server, the change goes there.
            storeServer()
            opened.clear()
            assertEquals(ListenableWorker.Result.success(), run())

            assertEquals(listOf("setFavorite ${ITEM_ID.asString()} true"), port.writes)
            assertEquals(listOf(ADDRESS), opened.map { it.first })
            assertFalse(assertNotNull(database.getUserData(ITEM_ID, USER_ID)).toBeSynced)
        }

    @Test
    fun `a change for a server without an adapter asks for no other run, 1419`() = runBlocking {
        storeServer(type = "emby")
        storeMovie()
        storeSyncedRow()
        val smartDownloads = CountingSmartDownloads { favoriteOffline() }

        assertEquals(ListenableWorker.Result.success(), run(smartDownloads))

        assertTrue(assertNotNull(database.getUserData(ITEM_ID, USER_ID)).toBeSynced)
        assertEquals(1, smartDownloads.checks)
    }

    @Test
    fun `a later play on the server replaces the row and nothing of it is sent`() = runBlocking {
        storeServer()
        storeMovie()
        storeMarkedRow()
        onServer(lastPlayed = LOCAL_PLAYED.plusHours(1))

        assertEquals(ListenableWorker.Result.success(), run())

        assertEquals(
            listOf<Triple<String, String?, UserId>>(Triple(ADDRESS, TOKEN, USER_ID)),
            opened,
        )
        assertEquals(listOf("itemLeftPlaying", "userDataOf [${ITEM_ID.asString()}]"), port.calls)
        val row = assertNotNull(database.getUserData(ITEM_ID, USER_ID))
        assertEquals(SERVER_POSITION, row.playbackPositionTicks)
        assertEquals(epochMillisOf(LOCAL_PLAYED.plusHours(1)), row.lastPlayedDate)
        assertFalse(row.toBeSynced)
    }

    @Test
    fun `a later play here is sent and the row is no longer marked`() = runBlocking {
        storeServer()
        storeMovie()
        storeMarkedRow()
        onServer(lastPlayed = LOCAL_PLAYED.minusHours(1))

        assertEquals(ListenableWorker.Result.success(), run())

        assertEquals(
            listOf(
                "itemLeftPlaying",
                "userDataOf [${ITEM_ID.asString()}]",
                "putUserData " +
                    ServerUserData(
                        itemId = ITEM_ID,
                        played = false,
                        favorite = false,
                        playbackPositionTicks = LOCAL_POSITION,
                        lastPlayedDate = LOCAL_PLAYED,
                    ),
            ),
            port.calls,
        )
        val row = assertNotNull(database.getUserData(ITEM_ID, USER_ID))
        assertEquals(LOCAL_POSITION, row.playbackPositionTicks)
        assertFalse(row.toBeSynced)
    }

    @Test
    fun `a favourite made offline leaves the progress another device cleared, 1355`() =
        runBlocking {
            storeServer()
            storeMovie()
            storeSyncedRow()
            favoriteOffline()
            clearedOnServer()

            assertEquals(ListenableWorker.Result.success(), run())

            assertEquals(listOf("setFavorite ${ITEM_ID.asString()} true"), port.writes)
            val row = assertNotNull(database.getUserData(ITEM_ID, USER_ID))
            assertTrue(row.favorite)
            assertEquals(0L, row.playbackPositionTicks)
            assertNull(row.lastPlayedDate)
            assertFalse(row.toBeSynced)
        }

    /** The whole row as `putUserData` gets it. */
    private fun sent(played: Boolean, favorite: Boolean, position: Long, date: LocalDateTime?) =
        "putUserData ${ServerUserData(ITEM_ID, played, favorite, position, date)}"

    @Test
    fun `progress and a favourite made offline are both sent, in either order, 1355`() =
        runBlocking {
            val watched = LOCAL_PLAYED.plusHours(2)
            val progress: suspend () -> Unit = {
                offline { it.progressed(LOCAL_POSITION + 1, at = epochMillisOf(watched)) }
            }
            storeServer()
            storeMovie()
            clearedOnServer()
            for (favoriteFirst in listOf(true, false)) {
                port.calls.clear()
                storeSyncedRow()
                if (favoriteFirst) favoriteOffline()
                progress()
                if (!favoriteFirst) favoriteOffline()

                assertEquals(ListenableWorker.Result.success(), run())

                assertEquals(
                    listOf(sent(false, true, LOCAL_POSITION + 1, watched)),
                    port.writes,
                    message = "favourite first: $favoriteFirst",
                )
            }
        }

    @Test
    fun `a played or unplayed mark and a favourite made offline are both sent, 1355`() =
        runBlocking {
            val marked = LOCAL_PLAYED.plusHours(2)
            storeServer()
            storeMovie()
            // #1358: played elsewhere after the row's date and before the mark.
            onServer(lastPlayed = LOCAL_PLAYED.plusHours(1))
            for (favoriteFirst in listOf(true, false)) {
                for (played in listOf(true, false)) {
                    port.calls.clear()
                    storeSyncedRow()
                    if (favoriteFirst) favoriteOffline()
                    offline {
                        if (played) it.markedPlayed(epochMillisOf(marked))
                        else it.markedUnplayed(epochMillisOf(marked))
                    }
                    if (!favoriteFirst) favoriteOffline()

                    assertEquals(ListenableWorker.Result.success(), run())

                    assertEquals(
                        listOf(sent(played, true, 0L, marked.takeIf { played })),
                        port.writes,
                        message = "favourite first: $favoriteFirst, played: $played",
                    )
                }
            }
        }

    @Test
    fun `a mark made offline loses to a later play, and the favourite is sent, 1355`() =
        runBlocking {
            storeServer()
            storeMovie()
            storeSyncedRow()
            favoriteOffline()
            offline { it.markedPlayed(epochMillisOf(LOCAL_PLAYED.plusHours(1))) }
            onServer(lastPlayed = LOCAL_PLAYED.plusHours(2))

            assertEquals(ListenableWorker.Result.success(), run())

            assertEquals(listOf("setFavorite ${ITEM_ID.asString()} true"), port.writes)
            val row = assertNotNull(database.getUserData(ITEM_ID, USER_ID))
            assertFalse(row.played)
            assertEquals(SERVER_POSITION, row.playbackPositionTicks)
            assertTrue(row.favorite)
        }

    @Test
    fun `a row an older build left marked is sent whole, also after a favourite, 1355`() =
        runBlocking {
            storeServer()
            storeMovie()
            clearedOnServer()
            // The older build did not say what changed.
            storeMarkedRow()
            favoriteOffline()

            assertEquals(ListenableWorker.Result.success(), run())

            assertEquals(listOf(sent(false, true, LOCAL_POSITION, LOCAL_PLAYED)), port.writes)
        }

    @Test
    fun `a played mark that failed beside a favourite arrives with the sync, 1355`() = runBlocking {
        val marked = LOCAL_PLAYED.plusHours(2)
        var syncs = 0
        storeServer()
        storeMovie()
        storeSyncedRow()
        onServer(lastPlayed = LOCAL_PLAYED)

        writeAndReport(
            RoomDownloadStore(database),
            { syncs++ },
            AccountKey(SERVER.toServerId(), USER_ID),
            ITEM_ID,
            { it.withFavorite(true) },
            part = UnsentPart.FAVORITE,
        ) {
            offline { it.markedPlayed(epochMillisOf(marked)) }
        }
        assertEquals(1, syncs)
        assertEquals(ListenableWorker.Result.success(), run())

        assertEquals(listOf(sent(true, true, 0L, marked)), port.writes)
        assertFalse(assertNotNull(database.getUserData(ITEM_ID, USER_ID)).toBeSynced)
    }

    /** The server's row, a favourite since another device made it one; last played before here. */
    private fun favoriteElsewhere(lastPlayed: LocalDateTime = LOCAL_PLAYED) {
        onServer(lastPlayed)
        port.userData = port.userData.mapValues { it.value.copy(favorite = true) }
    }

    @Test
    fun `progress made offline leaves the favourite of another device, 1355`() = runBlocking {
        val watched = LOCAL_PLAYED.plusHours(2)
        storeServer()
        storeMovie()
        storeSyncedRow()
        offline { it.progressed(LOCAL_POSITION + 1, at = epochMillisOf(watched)) }
        favoriteElsewhere()
        // The item is open in the player, so no refresh hides what the sync itself wrote.
        playback.onPlaying(ITEM_ID)

        assertEquals(ListenableWorker.Result.success(), run())

        assertEquals(
            listOf("setProgress ${ITEM_ID.asString()} false ${LOCAL_POSITION + 1} $watched"),
            port.writes,
        )
        val row = assertNotNull(database.getUserData(ITEM_ID, USER_ID))
        assertTrue(row.favorite)
        assertEquals(LOCAL_POSITION + 1, row.playbackPositionTicks)
        assertEquals(epochMillisOf(watched), row.lastPlayedDate)
        assertFalse(row.toBeSynced)
        assertEquals(UnsentPart.EVERYTHING, row.unsentPart)
    }

    @Test
    fun `a played mark made offline leaves the favourite of another device, 1355`() = runBlocking {
        val marked = LOCAL_PLAYED.plusHours(2)
        storeServer()
        storeMovie()
        storeSyncedRow()
        offline { it.markedPlayed(epochMillisOf(marked)) }
        favoriteElsewhere()
        playback.onPlaying(ITEM_ID)

        assertEquals(ListenableWorker.Result.success(), run())

        assertEquals(listOf("setProgress ${ITEM_ID.asString()} true 0 $marked"), port.writes)
        val row = assertNotNull(database.getUserData(ITEM_ID, USER_ID))
        assertTrue(row.favorite)
        assertTrue(row.played)
        assertFalse(row.toBeSynced)
    }

    @Test
    fun `progress that loses to a later play takes its favourite too, 1355`() = runBlocking {
        storeServer()
        storeMovie()
        storeSyncedRow()
        offline { it.progressed(LOCAL_POSITION + 1, epochMillisOf(LOCAL_PLAYED.plusHours(1))) }
        favoriteElsewhere(lastPlayed = LOCAL_PLAYED.plusHours(2))
        playback.onPlaying(ITEM_ID)

        assertEquals(ListenableWorker.Result.success(), run())

        assertEquals(emptyList(), port.writes)
        val row = assertNotNull(database.getUserData(ITEM_ID, USER_ID))
        assertTrue(row.favorite)
        assertEquals(SERVER_POSITION, row.playbackPositionTicks)
        assertFalse(row.toBeSynced)
    }

    @Test
    fun `progress is sent when the server has no user data of the item, 1355`() = runBlocking {
        val watched = LOCAL_PLAYED.plusHours(2)
        storeServer()
        storeMovie()
        storeSyncedRow()
        offline { it.progressed(LOCAL_POSITION + 1, at = epochMillisOf(watched)) }

        assertEquals(ListenableWorker.Result.success(), run())

        assertEquals(
            listOf("setProgress ${ITEM_ID.asString()} false ${LOCAL_POSITION + 1} $watched"),
            port.writes,
        )
    }

    @Test
    fun `a favourite made while the sync sends progress is sent by the next run, 1355`() =
        runBlocking {
            val watched = LOCAL_PLAYED.plusHours(2)
            storeServer()
            storeMovie()
            storeSyncedRow()
            offline { it.progressed(LOCAL_POSITION, at = epochMillisOf(watched)) }
            onServer(lastPlayed = LOCAL_PLAYED)
            port.whileWriting = { favoriteOffline() }

            assertEquals(ListenableWorker.Result.retry(), run())
            assertTrue(assertNotNull(database.getUserData(ITEM_ID, USER_ID)).toBeSynced)
            port.whileWriting = {}
            port.calls.clear()
            assertEquals(ListenableWorker.Result.success(), run())

            assertEquals(listOf(sent(false, true, LOCAL_POSITION, watched)), port.writes)
        }

    @Test
    fun `a favourite of an item gone from the server drops its row, 1355`() = runBlocking {
        storeServer()
        storeSyncedRow()
        favoriteOffline()
        port.failPut = ServerException.HttpStatus(404)

        assertEquals(ListenableWorker.Result.success(), run())

        assertEquals(listOf("setFavorite ${ITEM_ID.asString()} true"), port.writes)
        assertNull(database.getUserData(ITEM_ID, USER_ID))
    }

    @Test
    fun `a favourite that is not sent stays the only thing to send, 1355`() = runBlocking {
        storeServer()
        storeMovie()
        storeSyncedRow()
        favoriteOffline()
        clearedOnServer()
        port.failPut = ServerException.HttpStatus(503)

        assertEquals(ListenableWorker.Result.retry(), run())
        port.failPut = null
        port.calls.clear()
        assertEquals(ListenableWorker.Result.success(), run())

        assertEquals(listOf("setFavorite ${ITEM_ID.asString()} true"), port.writes)
    }

    @Test
    fun `a show's row takes the server's values and is never sent, 1389`() = runBlocking {
        storeServer()
        storeMarkedShow()
        port.userData =
            mapOf(
                SHOW_ID to
                    ServerUserData(
                        itemId = SHOW_ID,
                        played = false,
                        favorite = false,
                        playbackPositionTicks = 0L,
                        lastPlayedDate = null,
                    ),
            )

        assertEquals(ListenableWorker.Result.success(), run())

        assertEquals(listOf("userDataOf [${SHOW_ID.asString()}]"), port.calls)
        val row = assertNotNull(database.getUserData(SHOW_ID, USER_ID))
        assertFalse(row.played)
        assertFalse(row.favorite)
        assertFalse(row.toBeSynced)
        assertNull(row.lastPlayedDate)
    }

    @Test
    fun `an item gone from the server drops its row`() = runBlocking {
        // The download was deleted before the sync ran: the row was kept only to be sent.
        storeServer()
        storeMarkedRow()
        port.failPut = ServerException.HttpStatus(404)

        assertEquals(ListenableWorker.Result.success(), run())

        assertEquals(3, port.calls.size)
        assertNull(database.getUserData(ITEM_ID, USER_ID))
    }

    @Test
    fun `a server error retries and keeps the row marked`() = runBlocking {
        storeServer()
        storeMovie()
        storeMarkedRow()
        port.failPut = ServerException.HttpStatus(503)

        assertEquals(ListenableWorker.Result.retry(), run())

        val row = assertNotNull(database.getUserData(ITEM_ID, USER_ID))
        assertTrue(row.toBeSynced)
        assertEquals(LOCAL_POSITION, row.playbackPositionTicks)
    }

    @Test
    fun `a server of a type without an adapter is left as it is, without a retry`() = runBlocking {
        // CE (#770): saved by a build that knows more server types.
        storeServer(type = "emby")
        storeMovie()
        storeMarkedRow()

        assertEquals(ListenableWorker.Result.success(), run())

        assertTrue(opened.isEmpty())
        assertTrue(port.calls.isEmpty())
        val row = assertNotNull(database.getUserData(ITEM_ID, USER_ID))
        assertTrue(row.toBeSynced)
        assertEquals(LOCAL_POSITION, row.playbackPositionTicks)
    }

    @Test
    fun `a server that is not reached ends the run after one request`() = runBlocking {
        storeServer()
        storeMovie()
        storeMarkedRow()
        port.failLeftPlaying = ServerException.Unreachable()

        assertEquals(ListenableWorker.Result.retry(), run())

        assertEquals(listOf("itemLeftPlaying"), port.calls)
        assertTrue(assertNotNull(database.getUserData(ITEM_ID, USER_ID)).toBeSynced)
    }

    /** Answers with [userData] and records each call; a `fail*` is thrown by its call. */
    private class FakeUserDataSyncPort : UserDataSyncPort {
        var userData: Map<ItemId, ServerUserData> = emptyMap()
        var failPut: Exception? = null
        var failLeftPlaying: Exception? = null
        val calls = mutableListOf<String>()

        /** The calls that write user data. */
        val writes: List<String>
            get() = calls.filter {
                it.startsWith("putUserData") || it.startsWith("set")
            }

        /** Runs while a write is on its way to the server. */
        var whileWriting: suspend () -> Unit = {}

        override suspend fun userDataOf(itemIds: List<ItemId>): Map<ItemId, ServerUserData> {
            calls += "userDataOf ${itemIds.map { it.asString() }}"
            return userData.filterKeys { it in itemIds }
        }

        override suspend fun putUserData(data: ServerUserData) {
            calls += "putUserData $data"
            whileWriting()
            failPut?.let { throw it }
        }

        override suspend fun setProgress(
            itemId: ItemId,
            played: Boolean,
            positionTicks: Long,
            lastPlayedDate: LocalDateTime?,
        ) {
            calls += "setProgress ${itemId.asString()} $played $positionTicks $lastPlayedDate"
            whileWriting()
            failPut?.let { throw it }
        }

        override suspend fun setFavorite(itemId: ItemId, favorite: Boolean) {
            calls += "setFavorite ${itemId.asString()} $favorite"
            failPut?.let { throw it }
        }

        override suspend fun reportStopped(itemId: ItemId, positionTicks: Long) {
            calls += "reportStopped ${itemId.asString()} $positionTicks"
        }

        override suspend fun itemLeftPlaying(): ItemId? {
            calls += "itemLeftPlaying"
            failLeftPlaying?.let { throw it }
            return null
        }
    }

    private companion object {
        const val SERVER = "server"
        const val ADDRESS = "http://jellyfin.test:8096"
        const val COPY = "copy"
        const val COPY_ADDRESS = "http://copy.test:8096"
        val COPY_ADDRESS_ID = "00000000-0000-0000-0000-0000000000ae".toServerAddressId()
        const val TOKEN = "token"
        val ADDRESS_ID = "00000000-0000-0000-0000-0000000000ad".toServerAddressId()
        val USER_ID: UserId = "00000000-0000-0000-0000-000000000001".toUserId()
        val ITEM_ID: ItemId = "00000000-0000-0000-0000-000000000040".toItemId()
        val SHOW_ID: ItemId = "00000000-0000-0000-0000-000000000020".toItemId()
        const val LOCAL_POSITION = 1_800_000_000L
        const val SERVER_POSITION = 3_600_000_000L
        val LOCAL_PLAYED: LocalDateTime = LocalDateTime.of(2026, 11, 20, 20, 15, 0)
    }
}
