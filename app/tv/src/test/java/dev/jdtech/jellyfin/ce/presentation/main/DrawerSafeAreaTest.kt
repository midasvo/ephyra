package dev.jdtech.jellyfin.ce.presentation.main

import android.app.Application
import android.content.pm.PackageManager
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import dev.jdtech.jellyfin.ce.ui.ProvideInterfaceSize
import dev.jdtech.jellyfin.ce.ui.TvSafeArea
import dev.jdtech.jellyfin.core.presentation.dummy.dummyCollections
import dev.jdtech.jellyfin.core.presentation.dummy.dummyServer
import dev.jdtech.jellyfin.core.presentation.dummy.dummyUser
import dev.jdtech.jellyfin.domain.catalog.model.Library
import dev.jdtech.jellyfin.domain.common.model.InterfaceSize
import dev.jdtech.jellyfin.domain.common.model.asString
import dev.jdtech.jellyfin.domain.common.model.toItemId
import dev.jdtech.jellyfin.domain.server.model.Server
import dev.jdtech.jellyfin.domain.server.model.User
import dev.jdtech.jellyfin.presentation.theme.FindroidTheme
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.junit.jupiter.RobolectricExtension

/**
 * #539: the drawer's icons, avatar and labels start inside the TV safe area (48 dp from the left
 * edge) with the drawer collapsed and expanded, and the pages beside it still start at 80 dp. #567:
 * the profile item shows the user name over the server name, both inside the item.
 */
@ExtendWith(RobolectricExtension::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "w960dp-h540dp")
class DrawerSafeAreaTest {
    private val iconTags =
        listOf(
            "drawer_icon_profile",
            "drawer_icon_search",
            "drawer_icon_home",
            "drawer_icon_favorites",
            "drawer_icon_settings",
        ) + dummyCollections.map { "drawer_icon_library_${it.id.asString()}" }

    private fun ComposeUiTest.setUp(
        user: User = dummyUser,
        server: Server = dummyServer,
        interfaceSize: InterfaceSize = InterfaceSize.LARGE,
        libraries: List<Library> = dummyCollections,
        homeContent: @Composable () -> Unit = {
            Box(Modifier.fillMaxSize().testTag("home_screen_content").focusable())
        },
    ) {
        setContent {
            FindroidTheme {
                ProvideInterfaceSize(interfaceSize) {
                    MainScreenLayout(
                        user = user,
                        server = server,
                        libraries = libraries,
                        navigateToSettings = {},
                        navigateToUsers = {},
                        homeContent = homeContent,
                        searchContent = {},
                        favoritesContent = {},
                        libraryContent = {},
                    )
                }
            }
        }
        waitForIdle()
    }

    private fun ComposeUiTest.assertIconsInSafeArea(state: String) {
        for (tag in iconTags) {
            val left = onNodeWithTag(tag, useUnmergedTree = true).getBoundsInRoot().left
            assertTrue(
                left >= TvSafeArea.horizontal(InterfaceSize.LARGE),
                message =
                    "$state: $tag starts at $left, in the margin (${TvSafeArea.horizontal(InterfaceSize.LARGE)})",
            )
        }
    }

    @Test
    fun collapsedIconsAreInsideTheSafeArea() = runComposeUiTest {
        setUp()
        onNodeWithTag("home_screen_content").requestFocus()
        waitForIdle()
        onNodeWithTag("home_screen_content").assertIsFocused()

        assertIconsInSafeArea("collapsed")
        // The avatar is the widest leading content: it sits on the edge.
        assertEquals(
            TvSafeArea.horizontal(InterfaceSize.LARGE),
            onNodeWithTag("drawer_icon_profile", useUnmergedTree = true).getBoundsInRoot().left,
        )
    }

    /** #1451: in pixels, one per dp of the screen here, the edge stays at 48 at every size. */
    @Test fun theDrawerStartsAtTheSafeAreaAtNormal() = assertAvatarOnTheEdge(InterfaceSize.NORMAL)

    @Test fun theDrawerStartsAtTheSafeAreaAtCompact() = assertAvatarOnTheEdge(InterfaceSize.COMPACT)

    private fun assertAvatarOnTheEdge(size: InterfaceSize) = runComposeUiTest {
        setUp(interfaceSize = size)
        onNodeWithTag("home_screen_content").requestFocus()
        waitForIdle()

        val avatar =
            onNodeWithTag("drawer_icon_profile", useUnmergedTree = true)
                .fetchSemanticsNode()
                .boundsInRoot
        assertEquals(48f, avatar.left, absoluteTolerance = 1f)
        assertEquals(32f * size.factor, avatar.height, absoluteTolerance = 1f)
    }

    @Test
    fun expandedIconsAndLabelsAreInsideTheSafeArea() = runComposeUiTest {
        setUp()
        onNodeWithTag("drawer_item_home").requestFocus()
        waitForIdle()
        onNodeWithTag("drawer_item_home").assertIsFocused()

        assertIconsInSafeArea("expanded")
        for (label in listOf(dummyUser.name, "Search", "Home", "Settings")) {
            val left = onNodeWithText(label, useUnmergedTree = true).getBoundsInRoot().left
            assertTrue(
                left >= TvSafeArea.horizontal(InterfaceSize.LARGE),
                message = "The label $label starts at $left",
            )
        }
    }

    private fun ComposeUiTest.bounds(tag: String) =
        onNodeWithTag(tag, useUnmergedTree = true).getBoundsInRoot()

    /** #567: the user name and the server name, each on one line, inside the profile item. */
    private fun ComposeUiTest.assertProfileLinesInsideTheItem() {
        // Past the labels' enter animation.
        mainClock.advanceTimeBy(2_000)
        waitForIdle()
        val item = bounds("drawer_item_profile")
        val name = bounds("drawer_profile_name")
        val server = bounds("drawer_profile_server")
        for ((label, line) in listOf("name" to name, "server" to server)) {
            assertTrue(
                line.left >= item.left &&
                    line.right <= item.right &&
                    line.top >= item.top &&
                    line.bottom <= item.bottom,
                message = "the $label line $line is outside the profile item $item",
            )
        }
        assertTrue(
            server.top >= name.bottom,
            message = "the server name $server is not below the name $name",
        )
        // One line each: titleMedium is 22.5 sp high, bodySmall 21 sp.
        assertTrue(name.height <= 23.dp, message = "the name takes ${name.height}")
        assertTrue(server.height <= 21.dp, message = "the server name takes ${server.height}")
    }

    @Test
    fun expandedProfileShowsBothLinesInsideTheItem() = runComposeUiTest {
        setUp()
        onNodeWithTag("drawer_item_profile").requestFocus()
        waitForIdle()
        onNodeWithTag("drawer_item_profile").assertIsFocused()

        assertProfileLinesInsideTheItem()
        onNodeWithText(dummyServer.name, useUnmergedTree = true).assertExists()
        // The labels line up with the other items' labels.
        assertEquals(
            onNodeWithText("Search", useUnmergedTree = true).getBoundsInRoot().left,
            bounds("drawer_profile_name").left,
        )
        assertEquals(DrawerProfileItemHeight, bounds("drawer_item_profile").height)
        // The avatar where it was: inside the safe area, 4 dp further in than collapsed.
        assertEquals(
            TvSafeArea.horizontal(InterfaceSize.LARGE) + 4.dp,
            bounds("drawer_icon_profile").left,
        )
    }

    @Test
    fun longProfileNamesStayOnOneLineInsideTheItem() = runComposeUiTest {
        setUp(
            user = dummyUser.copy(name = "A user name far too long for the drawer to show in full"),
            server = dummyServer.copy(name = "A server name far too long for the drawer as well"),
        )
        onNodeWithTag("drawer_item_profile").requestFocus()
        waitForIdle()

        assertProfileLinesInsideTheItem()
    }

    /**
     * #1453: at Normal the list ended in the middle of an icon, and left a sliver of it. The height
     * of an item is tv-material's, so this lays out the real drawer. The items are walked down to
     * the last one and up again: one that is left out at first is reached by scrolling.
     */
    @Test
    @Config(qualifiers = "w960dp-h540dp-xhdpi")
    fun aDrawerWithMoreLibrariesThanFitCutsNoIcon() = runComposeUiTest {
        // Compose scrolls lists differently on a TV.
        shadowOf(RuntimeEnvironment.getApplication().packageManager)
            .setSystemFeature(PackageManager.FEATURE_LEANBACK, true)
        val libraries =
            List(10) {
                dummyCollections.first().copy(id = UUID(3, it.toLong()).toString().toItemId())
            }
        val items =
            listOf("search", "home", "favorites") + libraries.map { "library_${it.id.asString()}" }
        setUp(interfaceSize = InterfaceSize.NORMAL, libraries = libraries)
        onNodeWithTag("home_screen_content").requestFocus()
        waitForIdle()
        val shownAtFirst = assertNoIconIsCut(items, "closed")
        assertTrue(shownAtFirst in 4 until items.size, message = "$shownAtFirst icons in view")

        onNodeWithTag("drawer_item_home").requestFocus()
        waitForIdle()
        for (item in items.drop(2)) pressTo(Key.DirectionDown, item, items)
        for (item in items.dropLast(1).asReversed()) pressTo(Key.DirectionUp, item, items)
    }

    private fun ComposeUiTest.pressTo(key: Key, item: String, items: List<String>) {
        onNode(isFocused()).performKeyInput { pressKey(key) }
        waitForIdle()
        onNodeWithTag("drawer_item_$item").assertIsFocused()
        assertNoIconIsCut(items, "on $item")
    }

    /** The number of icons in view. The bounds are what the list leaves of an icon. */
    private fun ComposeUiTest.assertNoIconIsCut(items: List<String>, state: String): Int =
        items.count { item ->
            val icon =
                onAllNodesWithTag("drawer_icon_$item", useUnmergedTree = true)
                    .fetchSemanticsNodes()
                    .singleOrNull()
            val height = icon?.boundsInRoot?.height ?: 0f
            assertTrue(
                height <= 0f || height >= icon!!.size.height - 0.5f,
                message = "$state: $height px of ${icon?.size?.height} of the icon of $item",
            )
            height > 0f
        }

    @Test
    fun collapsedProfileShowsNoLabels() = runComposeUiTest {
        setUp()
        onNodeWithTag("home_screen_content").requestFocus()
        waitForIdle()

        onNodeWithTag("drawer_profile_name", useUnmergedTree = true).assertDoesNotExist()
        assertEquals(TvSafeArea.horizontal(InterfaceSize.LARGE), bounds("drawer_icon_profile").left)
    }

    /**
     * The expanded drawer's items now end at 292 dp, right of a poster that starts at the page's
     * 128 dp and is 150 dp wide (Favorites). A plain Right finds nothing right of the item there
     * and left focus in the drawer.
     */
    @Test
    fun rightFromTheDrawerReachesAPosterThatEndsBeforeTheDrawerItem() = runComposeUiTest {
        setUp(
            homeContent = {
                Box(Modifier.fillMaxSize()) {
                    Box(
                        Modifier.padding(
                                start = TvSafeArea.horizontal(InterfaceSize.LARGE),
                                top = 120.dp,
                            )
                            .size(150.dp, 225.dp)
                            .focusable()
                            .testTag("poster"),
                    )
                }
            },
        )
        onNodeWithTag("poster").requestFocus()
        waitForIdle()

        onNodeWithTag("poster").performKeyInput { pressKey(Key.DirectionLeft) }
        waitForIdle()
        onNodeWithTag("drawer_item_home").assertIsFocused()

        onNodeWithTag("drawer_item_home").performKeyInput { pressKey(Key.DirectionRight) }
        waitForIdle()
        onNodeWithTag("poster").assertIsFocused()
    }

    @Test
    fun pagesBesideTheDrawerStillStartAt80dp() = runComposeUiTest {
        setUp()
        assertEquals(80.dp, onNodeWithTag("home_screen_content").getBoundsInRoot().left)
    }
}
