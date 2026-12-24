package dev.jdtech.jellyfin.player.local.presentation

import android.app.Application
import androidx.lifecycle.SavedStateHandle
import dev.jdtech.jellyfin.domain.catalog.model.ItemKind
import dev.jdtech.jellyfin.domain.common.model.asString
import dev.jdtech.jellyfin.domain.common.model.toItemId
import dev.jdtech.jellyfin.domain.common.model.toMediaSourceId
import dev.jdtech.jellyfin.player.core.domain.models.PlayerItem
import java.util.UUID
import kotlin.test.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.annotation.Config
import org.robolectric.junit.jupiter.RobolectricExtension

/** #1345: what a restored player starts with, and that only its first start is a restored one. */
@ExtendWith(RobolectricExtension::class)
@Config(sdk = [34], application = Application::class)
class SavedPlaybackTest {
    private val first = UUID.randomUUID().toString().toItemId()
    private val second = UUID.randomUUID().toString().toItemId()
    private val other = UUID.randomUUID().toString().toItemId()
    private val series = UUID.randomUUID().toString().toItemId()

    private fun episode(id: dev.jdtech.jellyfin.domain.common.model.ItemId) =
        PlayerItem(
            name = "Episode",
            itemId = id,
            mediaSourceId = "source".toMediaSourceId(),
            playbackPosition = 0L,
            seriesId = series,
        )

    private fun SavedPlayback.startOn(id: dev.jdtech.jellyfin.domain.common.model.ItemId) =
        start(id, "Episode", mediaSourceId = null, startFromBeginning = true, shuffle = true)

    @Test
    fun `a restored view model starts on the item that played, with its position kept`() {
        val state = SavedStateHandle()
        val before = SavedPlayback(state)
        before.startOn(first)
        before.save(episode(second), positionMs = 284_700L)

        // The process died: a new view model on the state that was saved.
        val restored = SavedPlayback(SavedStateHandle(state.keys().associateWith { state[it] }))
        val start = restored.startOn(first)

        assertEquals(second, start.itemId)
        assertEquals(ItemKind.EPISODE, start.kind)
        assertEquals(false, start.startFromBeginning)
        assertEquals(false, start.shuffle)
        // The version that played, not the one asked for the first item (none here).
        assertEquals("source".toMediaSourceId(), start.mediaSourceId)
        assertEquals(284_700L, state.get<Long>("position"))
    }

    @Test
    fun `a later start in the same view model starts what it asks for`() {
        // Play on another item while this player is in picture-in-picture: the keys name what
        // plays now, and that is not a restore.
        val saved = SavedPlayback(SavedStateHandle())
        saved.startOn(first)
        saved.save(episode(first), positionMs = 60_000L)

        val start = saved.startOn(other)

        assertEquals(other, start.itemId)
        assertEquals(true, start.startFromBeginning)
        assertEquals(true, start.shuffle)
    }

    @Test
    fun `only the first start of a restored view model is a restored one`() {
        val state = SavedStateHandle()
        SavedPlayback(state).save(episode(second), positionMs = 1_000L)
        val restored = SavedPlayback(SavedStateHandle(state.keys().associateWith { state[it] }))

        // A start that failed is tried again with what was asked first: still the restored one.
        assertEquals(second, restored.startOn(first).itemId)
        assertEquals(second, restored.startOn(first).itemId)
        // The playback began: the next start is the user's.
        restored.onItem(episode(second))
        assertEquals(other, restored.startOn(other).itemId)
    }

    @Test
    fun `another item is saved without the position of the one before it`() {
        val state = SavedStateHandle()
        val saved = SavedPlayback(state)
        saved.save(episode(first), positionMs = 500_000L)

        // The same item again (a reload for another quality): its position stays.
        saved.onItem(episode(first))
        assertEquals(500_000L, state.get<Long>("position"))

        // The next item: mpv would still give 500 s here.
        saved.onItem(episode(second))
        assertEquals(0L, state.get<Long>("position"))
        assertEquals(second.asString(), state.get<String>("playingItemId"))
    }

    @Test
    fun `with nothing saved the start is as asked`() {
        val start = SavedPlayback(SavedStateHandle()).startOn(first)

        assertEquals(first, start.itemId)
        assertEquals(true, start.startFromBeginning)
    }
}
