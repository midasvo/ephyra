package dev.jdtech.jellyfin.player.cast

import dev.jdtech.jellyfin.domain.common.model.toItemId
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.json.JSONObject
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.annotation.Config
import org.robolectric.junit.jupiter.RobolectricExtension

/**
 * The receiver's custom data names the item that plays (#773). Media without an id, or media this
 * app did not send, is no item: an IDLE status then clears the current item, and nothing is
 * restored or reported for it. What tells this app's media apart is what it puts next to the id,
 * not the id's form (#1368).
 */
@ExtendWith(RobolectricExtension::class)
@Config(sdk = [34])
class CastItemIdTest {
    @Test
    fun `an id this app sent is the item`() {
        assertEquals(ID.toItemId(), ours(ID).castItemIdOrNull())
    }

    @Test
    fun `an id that is no UUID is the item too`() {
        assertEquals(NUMBERED.toItemId(), ours(NUMBERED).castItemIdOrNull())
    }

    @Test
    fun `media a version before the token sent is still this app's`() {
        val withPlayback = JSONObject().put("itemId", ID).put(CastCustomData.KEY, "{}")
        val beforePlayback = JSONObject().put("itemId", ID).put(LEGACY_PLAYBACK_INFO_KEY, "{}")

        assertEquals(ID.toItemId(), withPlayback.castItemIdOrNull())
        assertEquals(ID.toItemId(), beforePlayback.castItemIdOrNull())
    }

    @Test
    fun `media without an id is no item`() {
        assertNull(ours("").castItemIdOrNull())
        assertNull(JSONObject().apply { stampCastMediaToken() }.castItemIdOrNull())
        assertNull(null.castItemIdOrNull())
    }

    @Test
    fun `another sender's media is no item, whatever its id looks like`() {
        assertNull(JSONObject().put("itemId", ID).castItemIdOrNull())
        assertNull(JSONObject().put("itemId", "12345").castItemIdOrNull())
    }

    private fun ours(id: String) = JSONObject().put("itemId", id).apply { stampCastMediaToken() }

    private companion object {
        const val ID = "0f8fad5b-d9cb-469f-a165-70867728950e"
        const val NUMBERED = "dea0c7aaa962409d8c8a8026ed0f34d3.104"
    }
}
