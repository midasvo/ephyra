# User data and sync

Status: works on phone and TV; one known limit, for two copies of one server: see "A marked row names its server" under Pitfalls.

## Start here

- The rules (played, favourite, resume position, last played, who wins in a sync) are `PlayState`, `PlayStop` and `SyncMerge` in `domain/.../domain/userdata/` and nowhere else (rule R14). Times are parameters; nothing there reads a clock.
- The writes are in `MediaRepositoryImpl` (`markAsPlayed`, `markAsUnplayed`, `markAsFavorite` of the role `UserDataUpdates`; `postPlaybackProgress`, `postPlaybackStop` of the role `PlaybackReports`, #967), through `reportUserData` and `writeAndReport` (`UserDataReport.kt` in `application`, over the store role `DownloadUserData` since #966): write the row, mark it `toBeSynced`, ask the server, unmark when it answered.
- What is owed to the server is `PendingUserDataStore` (port in `application`, Room in `data`). `UserDataSync` and `SyncWorker` in `core` send it, through `UserDataSyncPort` (`JellyfinUserDataSync`). The current user's marks go through `UserDataPort` (`JellyfinUserData`).
- Only downloads have a row; for any other item a write is the server call alone, and a mark that fails is thrown (#1390). State is per user: `AccountKey(serverId, userId)`.
- Test fast: `./gradlew :domain:test :application:test :data:testDebugUnitTest`, and `./gradlew :core:testLibreDebugUnitTest --tests '*Sync*'`.

## What it does

Played, favourite, resume position and last played date belong to a user and an item. The server keeps them. For a download the app keeps a copy in Room (`UserDataEntity`, table `userdata`), so the item can be watched and marked without the server.

A change goes to the row first and is marked `toBeSynced` in the same transaction. Then the request goes out. If it reaches the server, the mark is taken off. If not, the mark stays and `UserDataSync.request` asks WorkManager for a `SyncWorker` run. The worker visits each saved server and user with marked rows, reads what the server has, lets `PlayState.mergeWithServer` decide and sends. If another device played the item later, the server's progress replaces the local one (`SyncMerge.TakeServer`); otherwise the local state is sent, with its date only when newer (`SyncMerge.SendLocal`). Only the part of the row that changed here is sent (`UnsentPart`: the favourite, the progress or everything); the row takes the server's value for the rest ([#1355](https://github.com/midasvo/ephyra/issues/1355)). The worker then refreshes the rows of downloads from the server, those of their shows and seasons included ([#1389](https://github.com/midasvo/ephyra/issues/1389)), unless the player had an item open when the run began for that user (`refreshesDownloads`). A skipped refresh is not made up at the stop. Only the stop of a download that fails to reach the server asks for a run, which refreshes: a streamed item has no row to mark, and a stop that succeeds asks for nothing. Otherwise the next refresh comes at app start, or when the server answers again or the app comes back to the foreground with the server reachable (`restartIfWaiting`). With nothing waiting to be sent, those two refresh only when the last refresh they asked for is 15 minutes old (`refreshIfDue`); there is no timer.

Marking a download played clears its resume position in the same write as the played flag. A later partial rewatch can create a new resume position while the item stays marked played. [#1169](https://github.com/midasvo/ephyra/issues/1169)

While the app is in the foreground, the server's own changes come in over the session socket ([#660](https://github.com/midasvo/ephyra/issues/660)). Jellyfin sends `UserDataChanged` to every session of the user when a device stops playing or something is marked. `JellyfinServerSession.userDataChanges` maps it to a `UserDataPush`, and `UserDataPushListener` in `core` drops a push for any account but the one in use. The rest goes to the open pages through `DataChangeEvents.onUserDataPushed` and to the rows of downloads, by the refresh rule above: a marked row and the item open in the player stay as they are. A subscription that fails or ends is taken again while the app stays in the foreground, after a wait that grows from 5 s to a minute while nothing arrives; for a server without the socket it only waits; going to the background cancels the wait ([#1306](https://github.com/midasvo/ephyra/issues/1306)). The pages copy the values in place; the season and show pages also mark themselves stale, but not for the echo of their own mark ([home and library](home-and-library.md)). The pages' buffer keeps four pushes: older ones in a burst are dropped, and the page shows them at its next load.

Playback reports are the other flow: [playback-reporting](playback-reporting.md). Its progress and stop write user data through the same `reportUserData`; a stop becomes a `PlayState` through `PlayStop.of`, with the server's resume thresholds (#637).

## Syncing a change made while the server is away

WorkManager can retry a failed sync. When the app confirms the server is reachable and rows are pending, `UserDataSync` can also restart work that is waiting. The worker uses the stored credentials for each affected account.

```mermaid
sequenceDiagram
    participant Repo as MediaRepository
    participant Store as Room user-data stores
    participant Server as Server ports
    participant Work as UserDataSync and WorkManager
    participant Worker as SyncWorker
    Repo->>Store: Write downloaded item's state and mark it pending
    Repo->>Server: Report the change
    Server-->>Repo: Server unreachable
    Repo->>Work: Request unique sync work
    Work->>Worker: Run when network is available
    Worker->>Store: Read pending rows for AccountKey
    Worker->>Server: Read play session and current user data
    alt Read succeeds
        Worker->>Worker: Merge local and server PlayState
        alt Server has newer progress, or only the favourite changed here
            opt Local favourite change still needs to be sent
                Worker->>Server: Send favourite change
            end
            Worker->>Store: Apply server progress if row still matches
        else Send local state
            Worker->>Server: Write the part that changed here
            Server-->>Worker: Success
            Worker->>Store: Clear pending mark if row still matches
        end
    else Server still unreachable
        Worker-->>Work: Retry with pending rows intact
    end
```

The worker also ends a stale play session for this device before applying the merged state. When the worker sends local state, it clears the pending mark only if the stored played flag, favourite flag, playback position and last played date still match the local snapshot it read before the request, and the row still has the same part to send (`unsentPart`). A concurrent write that leaves those values unchanged can be cleared by the same sync.

## Where the code is

| Path | What |
|---|---|
| [`domain/.../domain/userdata/model/PlayState.kt`](../../domain/src/main/kotlin/dev/jdtech/jellyfin/domain/userdata/model/PlayState.kt) | `markedPlayed`, `afterPlayedReport`, `markedUnplayed`, `afterUnplayedReport`, `withFavorite`, `progressed`, `stopped` |
| [`domain/.../domain/userdata/model/PlayStop.kt`](../../domain/src/main/kotlin/dev/jdtech/jellyfin/domain/userdata/model/PlayStop.kt), [`SyncMerge.kt`](../../domain/src/main/kotlin/dev/jdtech/jellyfin/domain/userdata/rule/SyncMerge.kt) | What a stop writes; `mergeWithServer`, `refreshedFromServer` |
| [`domain/.../domain/userdata/rule/WatchRows.kt`](../../domain/src/main/kotlin/dev/jdtech/jellyfin/domain/userdata/rule/WatchRows.kt) | Which downloads Home's Continue Watching and Next Up hold while the server is away, from the play states (`PlayState.hasResumePosition`, `WatchRows.continueWatching`, `WatchRows.nextUp`; [#1054](https://github.com/midasvo/ephyra/issues/1054), see [home and library](home-and-library.md)); `WatchRowsTest` |
| [`application/.../application/catalog/service/MediaRepositoryImpl.kt`](../../application/src/main/kotlin/dev/jdtech/jellyfin/application/catalog/service/MediaRepositoryImpl.kt) | The writes, `reportUserData`, `currentUserId` |
| [`application/.../application/userdata/service/UserDataReport.kt`](../../application/src/main/kotlin/dev/jdtech/jellyfin/application/userdata/service/UserDataReport.kt) | `writeAndReport`, over the role `DownloadUserData` (#966) |
| [`application/.../application/downloads/port/DownloadUserData.kt`](../../application/src/main/kotlin/dev/jdtech/jellyfin/application/downloads/port/DownloadUserData.kt) | `writeAndMarkToBeSynced` (one transaction, gives `MarkedUserData`), `markToBeSynced`, `clearToBeSynced`, `updatePlayState`; Room in `RoomDownloadStore` |
| [`data/.../database/ServerDatabaseDao.kt`](../../data/src/main/java/dev/jdtech/jellyfin/database/ServerDatabaseDao.kt) | `updatePlayState`, `writeAndMarkToBeSynced`, `clearUserDataToBeSynced` |
| [`application/.../application/userdata/port/PendingUserDataStore.kt`](../../application/src/main/kotlin/dev/jdtech/jellyfin/application/userdata/port/PendingUserDataStore.kt) | The sync's store port; Room in [`data/.../database/RoomPendingUserDataStore.kt`](../../data/src/main/java/dev/jdtech/jellyfin/database/RoomPendingUserDataStore.kt) |
| [`core/.../work/UserDataSync.kt`](../../core/src/main/java/dev/jdtech/jellyfin/work/UserDataSync.kt) | The `UserDataSyncRequester`: unique work, restart when the server is back |
| [`core/.../work/SyncWorker.kt`](../../core/src/main/java/dev/jdtech/jellyfin/work/SyncWorker.kt) | `doWork`, `syncUserData`, `refreshFromServer`, retry rules |
| [`core/.../core/session/UserDataPushListener.kt`](../../core/src/main/java/dev/jdtech/jellyfin/core/session/UserDataPushListener.kt) | The server's pushed user data (#660): the account check, the pages, the rows of downloads; `UserDataPushListenerTest` |
| [`domain/.../domain/userdata/port/UserDataPort.kt`](../../domain/src/main/kotlin/dev/jdtech/jellyfin/domain/userdata/port/UserDataPort.kt), [`UserDataSyncPort.kt`](../../domain/src/main/kotlin/dev/jdtech/jellyfin/domain/userdata/port/UserDataSyncPort.kt) | The server ports |
| [`server/jellyfin/.../JellyfinUserData.kt`](../../server/jellyfin/src/main/java/dev/jdtech/jellyfin/server/jellyfin/JellyfinUserData.kt), [`JellyfinUserDataSync.kt`](../../server/jellyfin/src/main/java/dev/jdtech/jellyfin/server/jellyfin/JellyfinUserDataSync.kt) | The Jellyfin adapters |
| [`domain/.../domain/server/model/AccountKey.kt`](../../domain/src/main/kotlin/dev/jdtech/jellyfin/domain/server/model/AccountKey.kt) | One user on one server |

## Rules

- **R14**: the play state rules are declared in `domain` alone; `data` and the sync compare no dates. A new rule goes into `PlayState`.
- **R12**: tick conversions are `Ticks`. **R10**: ids are value classes.
- **R4, R9**: only `data` imports `ServerDatabaseDao`; only the apps depend on `data`. The sync reaches Room through `PendingUserDataStore`, the repository through `DownloadUserData` (#966: `MediaRepositoryImpl` is in `application` and names no DAO).
- **R1, R2**: no SDK and no `JellyfinApi` outside `server/jellyfin`.
- A Room migration gets an independent review when no bot reviewed the PR (`CLAUDE.md`).

## How to test it

```bash
./gradlew :domain:test :application:test :architecture:test   # PlayStateTest, PlayStopTest, SyncMergeTest, R14
./gradlew :application:test --tests '*MediaRepositoryImplTest'   # the writes over fakes
./gradlew :data:testDebugUnitTest --tests '*PlayStateWritesTest' --tests '*PendingUserDataSyncTest' --tests '*UserDataReportTest'
./gradlew :core:testLibreDebugUnitTest --tests '*Sync*'       # SyncWorkerRunTest, SyncWorkerDecisionsTest, LastPlayedDateSyncTest
./gradlew :core:testLibreDebugUnitTest --tests '*UserDataPush*'   # UserDataPushListenerTest
./gradlew :server:jellyfin:testDebugUnitTest --tests '*SocketUserDataChanges*'   # the socket messages
```

On a device (`docs/dev-environment.md`, `test-server` skill): users `tester` and `second` on one server, a downloaded Short Movie for both (so both have a row), Resume Show for positions. Marking items on the server is free during tests.

- Server away: `adb root`, `adb shell iptables -I OUTPUT -d 10.0.2.2 -p tcp --dport 8096 -j REJECT --reject-with tcp-reset` (`-D` undoes it). Mark the item played, unplayed, favourite; watch part of it. The row keeps `toBeSynced`; with the server back the sync sends it.
- A request held open (#907): `tools/test-server/forward.py --hold <METHOD> <path-prefix>` holds one chosen request until Enter or `--release-file` (its rate limit slows only long answers). Or hold the call in a unit test, with a fake whose call suspends or switches the user (`PlayStateWritesTest`), and read the rows. On the phone the race did not show (emulator, a proxy holding `DELETE /UserPlayedItems` 15 s, switch from Home): the mark runs in the item page's `viewModelScope`, and the switch is on Home only, so the page and its mark are most likely gone before the server answers.
- Look at the rows with `run-as nl.midasvo.findroid.ce.debug` on the database: `userdata` has `played`, `favorite`, `playbackPositionTicks`, `lastPlayedDate`, `toBeSynced`, `unsentPart` (0 everything, 1 the favourite, 2 the progress), `markedOn` (the server a marked row is for).

## Before a PR

```bash
./gradlew ktfmtCheck
./gradlew :domain:test :application:test :architecture:test
./gradlew :data:testDebugUnitTest :core:testLibreDebugUnitTest
```

A new rule in `PlayState` comes with a test in `PlayStateTest` or `SyncMergeTest`. Then run the server-away steps on an emulator. A change to how `SyncWorker` treats the item open in the player (`playingHere`) also needs [player](player.md) checked.

## Decisions and history

- [#281](https://github.com/midasvo/ephyra/issues/281), [#552](https://github.com/midasvo/ephyra/issues/552): no offline mode; rows are written and marked first; the sync runs when the server is back.
- [#584](https://github.com/midasvo/ephyra/issues/584): the sync ends a stale play session of this device.
- [#633](https://github.com/midasvo/ephyra/issues/633), [#635](https://github.com/midasvo/ephyra/issues/635): last played date in the sync; the server's newer progress wins; the refresh of downloads.
- [#637](https://github.com/midasvo/ephyra/issues/637): the local stop follows the server's resume thresholds.
- [#762](https://github.com/midasvo/ephyra/issues/762), [#770](https://github.com/midasvo/ephyra/issues/770): the sync uses `UserDataSyncPort`, by server type.
- [#898](https://github.com/midasvo/ephyra/issues/898) / [#906](https://github.com/midasvo/ephyra/pull/906): `PlayState` owns the rules. [#899](https://github.com/midasvo/ephyra/issues/899): `PendingUserDataStore`, `AccountKey`.

## Pitfalls

- **Read the user once per write (#907).** `currentUserId` is a getter on `server.session.userId`: every read can answer another user after a profile switch. `markAsUnplayed` used to read it again after the request, so a switch while the request waited cleared the new user's date; it now reads it once and hands it to `reportUserData`. A new write that touches the row after a server call does the same.
- **A request is pinned to its server, the user id is not.** `JellyfinUserData` keeps the `ActiveServer` it was made for; the id used for the local row is a separate read.
- **A mark is dated when it was made ([#1358](https://github.com/midasvo/ephyra/issues/1358)).** `markedPlayed` and `markedUnplayed` set the last-played date to the time of the mark (never earlier than the date the row had, for a phone whose clock is behind). The sync compares only dates, so the date has to say when the row last changed. Until #1358 a mark kept the row's old date, and a mark made offline lost to any play elsewhere since that old date, also one from before the mark: the log said "was played later elsewhere" and the mark was gone. Once the server has the mark, the row follows the server again: `afterUnplayedReport` clears the date, as the server does, and `afterPlayedReport` puts back the date the row had, which the server keeps for a played mark. What the sync sends follows from it: a played mark goes out with its own time as the last-played date, so Smart Downloads counts an episode marked played offline as watched after its download and removes it, and its show moves up in Next Up, where the same mark made online keeps the server's older date. An unplayed mark clears the resume position, as the server does, and goes out without a date (`mergeWithServer` sends none for a row that is unplayed with no position), so the server's "last watched" stays the day of the last play. To check on a phone emulator, go offline with airplane mode, not with an `iptables` rule: a blocked request hangs and arrives after the rule is gone, and the server's websocket still gets through a rule on `OUTPUT` alone.
- **Only what changed here is sent ([#1355](https://github.com/midasvo/ephyra/issues/1355)).** `userdata.unsentPart` (schema 29, `UnsentPart`) says which part of a marked row the server lacks. The favourites of `MediaRepositoryImpl` pass `FAVORITE` to `writeAndReport`; the playback reports and the played and unplayed marks pass `PROGRESS`. Two different parts on a marked row become `EVERYTHING`, which is also the default, what a row left by a build before schema 29 gets, and what an unmarked row holds. A new kind of write passes the part it touches, or `EVERYTHING` when it can touch both. Until #1355 the whole row went out, and a change made on another device was undone in two ways. A favourite toggled offline put back the position of an item marked unplayed elsewhere, because that mark clears the server's date and a server without a date never wins. Offline progress put back the old favourite. The values alone cannot tell what changed, so the row has to say it.
- **What the row holds after a send.** `mergeWithServer` gives the state for both outcomes and `PendingUserDataStore.storeSynced` writes it, only while the row still holds what was read, the part included. A favourite made while progress is on its way keeps the row marked, and the next run sends everything. With the favourite alone no dates are compared. With the progress alone the dates decide, and the row takes the server's favourite. `UserDataSyncPort.setProgress` leaves the favourite out of the request; Jellyfin 12.4.0 then keeps its own (checked on the test server).
- **The server's date is a local date-time**; `toPlayState` and `epochMillisOf` in `SyncWorker.kt` convert it.
- **The refresh leaves marked rows alone and is skipped when the player has an item open as the run begins**; overwriting them would lose offline progress (#635).
- **A write for an item that is not downloaded is the server call only.** If it fails, it is lost. A failed mark (played, favourite) is thrown, so the page does not change; a failed progress or stop report returns, and the player goes on (`throwWithoutRow` of `writeAndReport`, [#1390](https://github.com/midasvo/ephyra/issues/1390)). Until #1390 the mark's failure was swallowed too: the page said played or favourite and the server had neither. To check: open the page online, turn on airplane mode, tap favourite and played; neither button changes. The failure is only in the log ("Failed to mark as favorite"), the page shows no message.
- **A mark on a downloaded show or season is kept only when the server got it ([#1356](https://github.com/midasvo/ephyra/issues/1356)).** The sync sends the rows of movies and episodes only (`getAllUserDataToBeSynced`). For a show's or season's row nothing is written before the request (`RoomDownloadStore.writeAndMarkToBeSynced`, `isShowOrSeason`): `writeAndReport` applies the change once the server has it and throws when the request fails, so the page does not change. The request and the write are not cancellable, so leaving the page while the request is out does not leave the server with a mark the row lacks. Until #1356 the row was written and marked, the downloaded show's page said played or favourite, and no sync ever sent it. Sending it later was not chosen: a played mark on a show marks every episode on the server, and a mark from hours ago would go over what another device did since. To check: airplane mode, My media, TV Shows, the show, tap favourite: the heart does not change and the row is the same. The Downloads tab opens the show's download overview, not its page, with and without the server. Online, reach the show page from Home.
- **A show's or season's row follows the server ([#1389](https://github.com/midasvo/ephyra/issues/1389)).** The show and season pages and the library read played and favourite from it while the server is away. The refresh and the socket's pushes write the server's values into it (`getSyncedUserDataItemIds`, `refreshUserDataFromServer`), also when the row is marked, and take the mark off: no sync sends the row, so a mark on it, left by a build before #1356, means nothing. A marked row of a movie or episode is still skipped. The server derives a show's played flag from all its episodes, so the downloads here cannot tell it. For a show or season it answers position 0 and, on the test server, no last played date; both are stored as they come, because nothing reads them from these rows (the library's played date of a show comes from its episodes). This was checked on the test server's Jellyfin (12.4.0) only; an older server may answer a series' stored `Played` instead of the derived one. A refresh that read the server before a mark on a show, and writes after the mark's row, puts the old state back until the next push for that id, the next app start, or the next refresh when the app comes to the foreground or the server is back. The server is right throughout, and nothing is sent. Until #1389 the refresh covered movies and episodes only, and a mark made on another device never showed offline.
- **A push names its account; compare it with the one in use ([#1387](https://github.com/midasvo/ephyra/issues/1387)).** `UserDataPush.account` is the user in the message on the server whose socket it came in on (`JellyfinApi.socketServerId`). The socket follows a switch a moment later, so a push of the server before the switch can still arrive. `UserDataPushListener.onPush` drops it, for the pages and for the rows of downloads. Until #1387 it compared the user id only, and a copy of a server, which has the same user ids, got the other server's progress in its rows until the next sync. A new adapter fills in the server its socket is connected to, never the one in use when the message is read. One gap of milliseconds is left in the Jellyfin adapter, because the SDK does not say which connection a message came from. `socketServerId` answers the next server as soon as the socket starts to connect to it, also when that attempt fails. A message of the old server that comes in while its connection is closing, or that was received earlier and is still on its way through the SDK, then counts as the next server's. Do not make it wait for `connect` to return: that happens at the first message, so the new server's first pushes would be dropped, and it returns false when the old socket's close comes in late, while the new socket works.
- **A marked row names its server ([#1418](https://github.com/midasvo/ephyra/issues/1418)).** Two copies of a Jellyfin server, for example a restored backup next to the original, share their user and item ids, and `userdata` has one row per user and item. `userdata.markedOn` (schema 30) says which server a marked row is for, and `pending` gives a row to that server only. The server and the user come from one read, `ServerSession.account`. `reportUserData` sends a change only while that account is still in use; after a switch the row waits for its own server. A switch between that check and the request is not seen. `users` also has one row per user id, so signing in on the copy moves the user there. The change then waits until that user signs in on the first server again, and `hasUserDataToBeSynced` does not count it until then, because no run could send it. The same goes for a server that comes back with a new id: to the app it is another server. A refresh or a push from the copy leaves the row alone, also when the copy has the item downloaded, so that download shows the waiting state until then. Known limit: a change to the same item on the copy takes the row over. `markedOn` becomes the copy, everything the row has to send goes there, and the first server never gets the change that waited; the log has one line about it. The row keeps its mark also when the copy accepts the new change, because that request did not hold what waited, and `writeAndReport` asks for a sync (`MarkedUserData.takenOver`). The other way round, a request to the first server that fails or is cancelled late leaves a row the copy took over alone, and marks nothing when that server was removed meanwhile (`markToBeSynced`). When the copy already has its change by then, the row has no mark, and it is marked for the first server with the values it holds. Keeping both would take a second store of the same state, which is more risk than this case is worth. Removing a server removes the rows that wait for it and keeps those that wait for the others. When the item is also a download of another server, the row stays without its mark (`unmarkUserDataOfServer`) and the next refresh puts it right; a deleted row would come back as unplayed, and watching offline could send that. A row left marked by a build before schema 30 has no server and goes to the one the user is saved on, as before. Leaving out rows whose item is stored for another server, without a migration, was not enough: a copy that took the download over ([#718](https://github.com/midasvo/ephyra/issues/718)) looks the same as a download of the first server, so that change would go to the wrong server or never go out. Until #1418 the change went to whichever server the sync visited first.
- **The call that marked a row asks for the sync when the mark stays ([#1355](https://github.com/midasvo/ephyra/issues/1355)).** A favourite and a played mark can be on their way at once. The second finds the row marked, so when it fails it asks for nothing. The first then reaches the server but cannot take the mark off, because the row holds the second's change. `clearToBeSynced` says so and `writeAndReport` asks for a sync, once for each time a row is marked. A request that is cancelled, because the page was left, asks for one too. Until #1355 the row waited for the next app start or return to the foreground.
- **The stop of a stale session writes no user data ([#1355](https://github.com/midasvo/ephyra/issues/1355)).** The app can be killed while it plays, and the server then has the item playing for a few minutes more. `UserDataSyncPort.reportStopped` ends that session with `Failed: true`. Jellyfin 12.4.0 then leaves position, played state and date alone. With `Failed: false` it dated a half-watched item now, and marked it played because it was a short one. A row that sends the favourite alone, or progress without a date, puts nothing right after that.
- **A sync asked during a run does nothing** (unique work, `KEEP`), so the run itself looks for rows marked meanwhile (`needsAnotherRun`) and then ends in a retry, 30 seconds later or more. It looks after each user, before the Smart Downloads check and, as its last step, after that check ([#1419](https://github.com/midasvo/ephyra/issues/1419)). A new step in `SyncWorker.doWork` goes before that last look. Until #1419 the look per user was the only one, and a change marked during the check waited for the next app start, return to the foreground or sign of the server. A short gap is left, not measured: the last look reads one user after the other, and WorkManager marks the run as finished after it. A change that is marked and also fails to reach the server in that gap still waits, and so does one of a user added during the run. A refused login (401) leaves the row marked for the next sync.
