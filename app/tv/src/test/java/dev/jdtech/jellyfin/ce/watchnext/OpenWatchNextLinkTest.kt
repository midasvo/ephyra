package dev.jdtech.jellyfin.ce.watchnext

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import dev.jdtech.jellyfin.domain.common.model.UserId
import dev.jdtech.jellyfin.domain.common.model.asString
import dev.jdtech.jellyfin.domain.common.model.toUserId
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.annotation.Config
import org.robolectric.junit.jupiter.RobolectricExtension

/**
 * #1408: a Watch Next link opened after a cancelled PIN waits until a profile is picked, and only
 * the profile it belongs to gets it.
 */
@OptIn(ExperimentalTestApi::class)
@ExtendWith(RobolectricExtension::class)
@Config(sdk = [34], application = Application::class)
class OpenWatchNextLinkTest {
    private val alice = "11111111-1111-1111-1111-111111111111".toUserId()
    private val kid = "22222222-2222-2222-2222-222222222222".toUserId()
    private val alicesLink =
        WatchNextLink("item", WatchNextItemType.MOVIE, userId = alice.asString())

    private var link by mutableStateOf<WatchNextLink?>(null)
    private var currentUserId by mutableStateOf<UserId?>(null)
    private val opened = mutableListOf<WatchNextLink>()

    /** Opens [alicesLink] while [current] is on, then makes each of [picked] the current user. */
    private fun open(current: UserId?, picked: List<UserId?> = emptyList()) = runComposeUiTest {
        currentUserId = current
        link = alicesLink
        setContent {
            OpenWatchNextLink(
                link,
                currentUserId,
                onOpen = opened::add,
                onHandled = { link = null },
            )
        }
        waitForIdle()
        // Nobody is on: the link waits until a profile is picked.
        if (current == null) assertEquals(alicesLink, link)
        for (user in picked) {
            currentUserId = user
            waitForIdle()
        }
    }

    @Test
    fun `another profile picked after a cancelled PIN does not get the link`() {
        open(current = null, picked = listOf(kid))

        assertEquals(emptyList(), opened)
        assertNull(link)
    }

    @Test
    fun `a link another profile did not get stays closed when its user comes back`() {
        open(current = null, picked = listOf(kid, null, alice))

        assertEquals(emptyList(), opened)
    }

    @Test
    fun `the profile of the link gets it once the PIN is given after all`() {
        open(current = null, picked = listOf(alice))

        assertEquals(listOf(alicesLink), opened)
        assertNull(link)
    }

    @Test
    fun `a link of the current user opens at once`() {
        open(current = alice)

        assertEquals(listOf(alicesLink), opened)
        assertNull(link)
    }

    @Test
    fun `a link of another user than the current one is dropped`() {
        open(current = kid)

        assertEquals(emptyList(), opened)
        assertNull(link)
    }
}
