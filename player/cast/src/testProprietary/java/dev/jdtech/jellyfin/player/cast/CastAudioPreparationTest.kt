package dev.jdtech.jellyfin.player.cast

import dev.jdtech.jellyfin.models.toItemId
import dev.jdtech.jellyfin.models.toMediaSourceId
import dev.jdtech.jellyfin.player.cast.models.CastMediaItem
import dev.jdtech.jellyfin.player.core.domain.models.PlayerItem
import dev.jdtech.jellyfin.player.core.domain.models.Track
import kotlin.test.assertEquals
import org.junit.jupiter.api.Test

class CastAudioPreparationTest {
    @Test
    fun `superseded preparation restores original audio without replacing other item fields`() {
        val preparation = CastAudioPreparation()
        preparation.begin(item("first", 0))
        preparation.begin(item("first", 1))
        val latest =
            item("first", 2).let { it.copy(item = it.item.copy(name = "Current metadata")) }
        val restored = preparation.rollback(latest)
        assertEquals(0, restored.audioTracks.single { it.selected }.id)
        assertEquals("Current metadata", restored.item.name)
    }

    @Test
    fun `another item cannot inherit an old preparation baseline`() {
        val preparation = CastAudioPreparation()
        preparation.begin(item("first", 0))
        preparation.begin(item("second", 2))
        assertEquals(
            2,
            preparation.rollback(item("second", 1)).audioTracks.single { it.selected }.id,
        )
    }

    @Test
    fun `submitted LOAD or forgotten receiver clears even a same item baseline`() {
        val preparation = CastAudioPreparation()
        preparation.begin(item("same", 0))
        preparation.clear()
        preparation.begin(item("same", 2))
        assertEquals(2, preparation.rollback(item("same", 1)).audioTracks.single { it.selected }.id)
    }

    private fun item(id: String, selected: Int) =
        CastMediaItem(
            PlayerItem(
                name = "Item",
                itemId = id.toItemId(),
                mediaSourceId = "source".toMediaSourceId(),
                playbackPosition = 0L,
            ),
            audioTracks = (0..2).map { Track(it, null, null, null, it == selected, true) },
        )
}
