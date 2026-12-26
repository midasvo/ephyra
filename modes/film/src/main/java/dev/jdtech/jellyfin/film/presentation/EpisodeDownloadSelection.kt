package dev.jdtech.jellyfin.film.presentation

import dev.jdtech.jellyfin.application.catalog.port.ItemCatalog
import dev.jdtech.jellyfin.application.catalog.port.StoredItemSources
import dev.jdtech.jellyfin.application.downloads.port.DownloadQueuePort
import dev.jdtech.jellyfin.application.server.port.CurrentServerId
import dev.jdtech.jellyfin.domain.catalog.model.Episode
import dev.jdtech.jellyfin.domain.common.model.ItemId
import dev.jdtech.jellyfin.domain.common.model.MediaSourceId
import dev.jdtech.jellyfin.domain.downloads.model.DownloadState
import dev.jdtech.jellyfin.domain.downloads.model.downloadState
import dev.jdtech.jellyfin.domain.downloads.model.isWork
import dev.jdtech.jellyfin.domain.downloads.rule.EarlierVersion
import dev.jdtech.jellyfin.domain.downloads.rule.videoHeight
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * What a season or show download adds to the queue, and how many it skipped. [toClaim] are the
 * skipped ones the user asked for (#1432): Smart Downloads may have fetched them.
 */
internal data class EpisodeDownloadSelection(
    val toQueue: List<Episode>,
    val skipped: Int,
    val toClaim: List<ItemId>,
)

/**
 * CE (#636): the question a season or show download asks when some of its episodes are watched:
 * queue all [allCount] episodes, or only the [unwatchedCount] unwatched ones.
 */
data class EpisodeDownloadChoice(val allCount: Int, val unwatchedCount: Int)

/**
 * The episodes a season or show download queues: those the server allows to be downloaded (#373)
 * that are neither downloaded nor in flight already. Those two, [presentIds], count as skipped; the
 * ones the server does not allow are left out.
 *
 * CE (#636): with [unwatchedOnly], watched episodes are left out too. They do not count as skipped,
 * because the user chose to leave them out. An episode watched halfway is not `played`, so it is
 * unwatched and still queued. A watched one that is downloaded counts as skipped as before, but it
 * is not claimed.
 */
internal fun selectEpisodesToDownload(
    episodes: List<Episode>,
    presentIds: Set<ItemId>,
    unwatchedOnly: Boolean = false,
): EpisodeDownloadSelection {
    val toQueue = mutableListOf<Episode>()
    val toClaim = mutableListOf<ItemId>()
    var skipped = 0
    for (episode in episodes) {
        val leftOut = unwatchedOnly && episode.played
        when {
            episode.id in presentIds -> {
                skipped++
                if (!leftOut) toClaim.add(episode.id)
            }
            leftOut -> Unit
            episode.canDownload -> toQueue.add(episode)
        }
    }
    return EpisodeDownloadSelection(toQueue, skipped, toClaim)
}

/**
 * CE (#636): the choice to offer before queuing [episodes], or null when there is nothing to ask
 * because none of the episodes the download would queue are watched.
 */
internal fun downloadChoiceFor(
    episodes: List<Episode>,
    presentIds: Set<ItemId>,
): EpisodeDownloadChoice? {
    val all = selectEpisodesToDownload(episodes, presentIds).toQueue.size
    val unwatched =
        selectEpisodesToDownload(episodes, presentIds, unwatchedOnly = true).toQueue.size
    return if (unwatched < all) EpisodeDownloadChoice(allCount = all, unwatchedCount = unwatched)
    else null
}

/**
 * The downloads of a season or a show, for the view models of both pages (#1436): what is there is
 * read when the user asks, as the list a page shows can be older. An episode finishes or is removed
 * while the page or a question is open.
 */
internal class EpisodeDownloads(
    private val queue: DownloadQueuePort,
    private val sources: StoredItemSources,
    private val currentServer: CurrentServerId,
) {
    /**
     * Which of [episodes] a download skips: those in the queue (waiting, downloading or paused) and
     * those with a finished download of the server in use. The store reads them in batches, by
     * item: the series id stored with a download can be one the server has changed since.
     */
    suspend fun presentIds(episodes: List<Episode>): Set<ItemId> {
        // The queue first: a download has its finished row before it leaves the queue's work, so
        // one that finishes in between is in one of the two.
        val inFlight = queue.queueEntries.value.filter { it.stage.isWork }.map { it.id }.toSet()
        val serverId = currentServer.get() ?: return inFlight
        val stored = sources.localSourcesOfServer(episodes.map { it.id }, serverId)
        return inFlight +
            stored
                .filterValues { local -> local.any { it.downloadState == DownloadState.FINISHED } }
                .keys
    }

    /** Queues what [answer] asks for and is not there yet, and claims the rest (#1432). */
    suspend fun enqueue(answer: EpisodeDownloadPrompts.Answer): EpisodeDownloadSelection {
        val selection =
            selectEpisodesToDownload(
                answer.episodes,
                presentIds(answer.episodes),
                answer.unwatchedOnly,
            )
        queue.claim(selection.toClaim)
        queue.enqueueAnswer(selection.toQueue, answer)
        return selection
    }
}

/** CE (#636): the question a season or show download is asking, before it queues anything. */
sealed interface DownloadPrompt {
    /** Download all episodes, or only the unwatched ones. Asked only when some are watched. */
    data class Episodes(val choice: EpisodeDownloadChoice) : DownloadPrompt

    /**
     * CE (#1294): the quality is asked next, once the first episode's versions are read from the
     * server. Nothing is on screen meanwhile.
     */
    data object Loading : DownloadPrompt

    /**
     * The quality to download at, asked last. CE (#1294, ADR 0004 decision 4): [first] is the first
     * episode the download queues, with its versions, so the dialog can list what that episode can
     * become; the other episodes follow its pick. Null when it could not be read, and the dialog
     * lists the caps only.
     */
    data class Quality(val first: Episode? = null) : DownloadPrompt
}

/**
 * CE (#636): the questions of a season or show download, in order: which episodes (only when some
 * are watched), then the quality. Shared by the Season and Show screens' view models.
 */
internal class EpisodeDownloadPrompts {
    /**
     * What to queue once both questions are answered. #1294: [sourceId] is the version picked for
     * the episode [firstId]; null when the answer was a cap only.
     */
    data class Answer(
        val episodes: List<Episode>,
        val maxBitrate: Int?,
        val unwatchedOnly: Boolean,
        val firstId: ItemId? = null,
        val sourceId: MediaSourceId? = null,
        /** What [sourceId] is like, for when another episode has become the first. */
        val like: EarlierVersion? = null,
    )

    private var episodes: List<Episode> = emptyList()
    private var presentIds: Set<ItemId> = emptySet()
    private var unwatchedOnly = false
    private var request = 0
    private val _prompt = MutableStateFlow<DownloadPrompt?>(null)

    /** The open question, or null when none is. */
    val prompt: StateFlow<DownloadPrompt?> = _prompt.asStateFlow()

    /**
     * Starts the questions for a download of [episodes]. While a question is open, another download
     * (one whose episodes were still loading) is ignored, so the question on screen never changes
     * under the user's answer. True when the questions were started.
     */
    fun start(episodes: List<Episode>, presentIds: Set<ItemId>): Boolean {
        if (_prompt.value != null) return false
        request++
        this.episodes = episodes
        this.presentIds = presentIds
        unwatchedOnly = false
        val choice = downloadChoiceFor(episodes, presentIds)
        _prompt.value =
            if (choice != null) DownloadPrompt.Episodes(choice) else DownloadPrompt.Loading
        return true
    }

    /** The answer to [DownloadPrompt.Episodes]; the quality is asked next. */
    fun chooseEpisodes(unwatchedOnly: Boolean) {
        if (_prompt.value !is DownloadPrompt.Episodes) return
        this.unwatchedOnly = unwatchedOnly
        _prompt.value = DownloadPrompt.Loading
    }

    /**
     * #1294: while [DownloadPrompt.Loading], the first episode the download will queue, whose
     * versions the quality question lists. Null at any other time, or when it queues nothing.
     */
    val firstToQueue: Episode?
        get() =
            if (_prompt.value != DownloadPrompt.Loading) null
            else selectEpisodesToDownload(episodes, presentIds, unwatchedOnly).toQueue.firstOrNull()

    /** #1294: the read of [first] that a question, the one numbered [request], waits for. */
    data class PendingRead(val request: Int, val first: Episode?)

    /** #1294: what to read while [DownloadPrompt.Loading]; null at any other time. */
    val pendingRead: PendingRead?
        get() =
            if (_prompt.value == DownloadPrompt.Loading) PendingRead(request, firstToQueue)
            else null

    /**
     * #1294: ends [DownloadPrompt.Loading]: asks the quality, with [loaded], the episode of [read]
     * with its versions. The answer of a read that belongs to a question closed since is dropped,
     * also when it is for the same episode: the read of the open question is still on its way.
     */
    fun askQuality(read: PendingRead?, loaded: Episode?) {
        if (read == null || read != pendingRead) return
        _prompt.value = DownloadPrompt.Quality(loaded)
    }

    /**
     * The answer to [DownloadPrompt.Quality]: the download to queue, or null if none was
     * asked. #1294: [sourceId] is the version picked for the episode the question listed.
     */
    fun chooseQuality(maxBitrate: Int?, sourceId: MediaSourceId? = null): Answer? {
        val asked = _prompt.value as? DownloadPrompt.Quality ?: return null
        val picked = asked.first?.sources?.firstOrNull { it.id == sourceId }
        val like = picked?.let { EarlierVersion(it.name, it.videoHeight, it.bitrate) }
        val answer = Answer(episodes, maxBitrate, unwatchedOnly, asked.first?.id, sourceId, like)
        dismiss()
        return answer
    }

    /** Closes the open question without downloading anything. */
    fun dismiss() {
        request++
        _prompt.value = null
        episodes = emptyList()
        presentIds = emptySet()
        unwatchedOnly = false
    }
}

/**
 * CE (#1294): after [EpisodeDownloadPrompts.start] or [EpisodeDownloadPrompts.chooseEpisodes],
 * reads the first episode to queue from the server (the episodes of a list carry no versions) and
 * asks the quality. Does nothing unless the prompts are waiting for it.
 */
internal suspend fun EpisodeDownloadPrompts.askQualityWith(catalog: ItemCatalog) {
    val read = pendingRead ?: return
    val loaded =
        try {
            read.first?.let { catalog.getEpisode(it.id) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    askQuality(read, loaded)
}

/**
 * CE (#1294, ADR 0004 decision 4): queues [toQueue] as [answer] says. The first episode names the
 * version picked; the others name none and take what the pick was like with them into the queue
 * (#1336), so each is compared with the pick itself and not with whatever download of the series is
 * unfinished when it starts. When the episode the question listed is no longer the first (another
 * path queued it meanwhile), the first names none either and takes the same with it (#1309).
 */
internal suspend fun DownloadQueuePort.enqueueAnswer(
    toQueue: List<Episode>,
    answer: EpisodeDownloadPrompts.Answer,
) {
    val first = toQueue.firstOrNull() ?: return
    val listed = first.id == answer.firstId
    when {
        // A cap only, or nothing says what the pick was like: the rule decides for each.
        answer.sourceId == null || (!listed && answer.like == null) ->
            enqueueAll(toQueue, answer.maxBitrate)
        listed -> {
            enqueue(first, answer.maxBitrate, sourceId = answer.sourceId)
            enqueueAll(toQueue.drop(1), answer.maxBitrate, like = answer.like)
        }
        else -> {
            enqueue(first, answer.maxBitrate, like = answer.like)
            enqueueAll(toQueue.drop(1), answer.maxBitrate, like = answer.like)
        }
    }
}
