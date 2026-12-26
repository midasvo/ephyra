package dev.jdtech.jellyfin.application.userdata.service

import dev.jdtech.jellyfin.application.downloads.port.DownloadUserData
import dev.jdtech.jellyfin.application.userdata.port.UserDataSyncRequester
import dev.jdtech.jellyfin.domain.common.model.ItemId
import dev.jdtech.jellyfin.domain.server.model.AccountKey
import dev.jdtech.jellyfin.domain.userdata.model.PlayState
import dev.jdtech.jellyfin.domain.userdata.model.UnsentPart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * CE (#281): writes a change to the user data of [itemId] and tells the server with [report].
 *
 * The play state [change] computes is written and its row marked to be synced in one transaction,
 * before [report] asks the server. So the change is not lost when the process dies while the
 * request waits (a server that does not answer takes its whole timeout), and the sync's refresh
 * from the server, which leaves marked rows alone, cannot replace it meanwhile. Only items with a
 * row, the downloads, are written and marked; for any other item this is [report] alone.
 *
 * When [report] reaches the server, the mark is taken off again, but only if this call set it (a
 * row marked before holds an earlier change [report] did not send) and only while the row still
 * holds what was written here (a later change keeps its mark, and a sync is asked for). When
 * [report] fails or is cancelled, the row stays marked and a sync is asked for, once for a run of
 * failures. What follows [report] runs to its end also when the caller is cancelled (#1355): a mark
 * left on without a sync could undo, much later, what another device did since. The cancellation
 * still reaches the caller.
 *
 * CE (#1356): the row of a show or a season is sent by no sync, so it never holds a change the
 * server did not get: nothing is written before [report], [change] is applied once [report] reached
 * the server, and a failure of [report] is thrown, so the page does not change. Until #1356 the
 * page of a downloaded show said played or favourite, and the server never heard of it. The request
 * and the write of a show's row run to their end also when the caller is cancelled meanwhile.
 *
 * CE (#1390): an item without a row keeps nothing of a change the server did not get either. With
 * [throwWithoutRow] its failure is thrown: a mark passes true, so the page does not change. The
 * playback reports leave it false: a report that fails is lost, and the player goes on.
 *
 * CE (#1355): [part] is what [change] can touch: the favourite, the progress, or everything when
 * unsure. A sync sends that part alone and leaves the rest as another device may have set it.
 *
 * CE (#1418): the row is marked for the server of [account], the one [report] asks, and no sync
 * offers it to another one. A row that waited for another server until now keeps its mark also when
 * [report] succeeds, and a sync is asked for: [report] did not send what waited.
 *
 * Returns whether [report] reached the server. #966: over [DownloadUserData], moved from `data`.
 */
suspend fun writeAndReport(
    userData: DownloadUserData,
    syncRequester: UserDataSyncRequester,
    account: AccountKey,
    itemId: ItemId,
    change: (PlayState) -> PlayState,
    throwWithoutRow: Boolean = false,
    part: UnsentPart = UnsentPart.EVERYTHING,
    report: suspend () -> Unit,
): Boolean {
    val marked = userData.writeAndMarkToBeSynced(account, itemId, part, change)
    if (marked.notSynced) {
        // Not cancellable: a caller that goes away while the request is out (the page is left)
        // must not leave the server with a mark the row lacks until the next refresh (#1389).
        withContext(NonCancellable) {
            report()
            userData.updatePlayState(account.userId, itemId, change)
        }
        return true
    }
    suspend fun leaveToSync() =
        withContext(NonCancellable) {
            // Marked again, also when this call set the mark: a concurrent call or a sync may have
            // taken it off, and another change may have marked the row since for its own part
            // (#1355).
            val markedAgain = userData.markToBeSynced(account, itemId, part)
            if (marked.marked || marked.takenOver || markedAgain) {
                syncRequester.request()
            }
        }
    try {
        report()
    } catch (e: CancellationException) {
        // CE (#1355): the page was left while the request was out. The change still has to be sent.
        leaveToSync()
        throw e
    } catch (e: Exception) {
        if (throwWithoutRow && marked.written == null) throw e
        leaveToSync()
        currentCoroutineContext().ensureActive()
        return false
    }
    // CE (#1418): what waited for another server was not in the report, and goes here too.
    if (marked.takenOver) syncRequester.request()
    val row = marked.written
    if (marked.marked && row != null) {
        // CE (#1355): another change was made meanwhile. Its own call asks for no sync, as the row
        // was marked already, so this one does: once for each time a row is marked.
        withContext(NonCancellable) {
            if (userData.clearToBeSynced(account, itemId, row, part)) syncRequester.request()
        }
        currentCoroutineContext().ensureActive()
    }
    return true
}
