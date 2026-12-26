package dev.jdtech.jellyfin.presentation

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import dev.jdtech.jellyfin.core.R as CoreR
import dev.jdtech.jellyfin.core.presentation.dummy.dummyEpisode
import dev.jdtech.jellyfin.core.presentation.dummy.dummyMovie
import dev.jdtech.jellyfin.core.presentation.dummy.dummyServer
import dev.jdtech.jellyfin.core.presentation.dummy.dummyServerAddress
import dev.jdtech.jellyfin.core.presentation.dummy.dummyUser
import dev.jdtech.jellyfin.domain.common.model.toServerAddressId
import dev.jdtech.jellyfin.domain.server.model.ServerWithAddresses
import dev.jdtech.jellyfin.film.R as FilmR
import dev.jdtech.jellyfin.film.domain.homerows.HomeRowConfig
import dev.jdtech.jellyfin.film.domain.homerows.HomeRowType
import dev.jdtech.jellyfin.film.presentation.downloads.DownloadsState
import dev.jdtech.jellyfin.film.presentation.homerows.HomeRowEntry
import dev.jdtech.jellyfin.film.presentation.homerows.HomeRowsState
import dev.jdtech.jellyfin.models.CollectionSection
import dev.jdtech.jellyfin.models.UiText
import dev.jdtech.jellyfin.presentation.film.DownloadsScreenLayout
import dev.jdtech.jellyfin.presentation.film.components.ItemButtonsBar
import dev.jdtech.jellyfin.presentation.film.components.ServerSelectionItem
import dev.jdtech.jellyfin.presentation.settings.HomeRowsScreenLayout
import dev.jdtech.jellyfin.presentation.setup.addresses.ServerAddressesLayout
import dev.jdtech.jellyfin.presentation.setup.components.UserItem
import dev.jdtech.jellyfin.presentation.theme.FindroidTheme
import dev.jdtech.jellyfin.setup.R as SetupR
import dev.jdtech.jellyfin.setup.presentation.addresses.ServerAddressesState
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.annotation.Config
import org.robolectric.junit.jupiter.RobolectricExtension

/**
 * #1425: what is in use, or on, is said to a screen reader and not only drawn, and a button that
 * every row has says which row it is for.
 */
@ExtendWith(RobolectricExtension::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w412dp-h915dp-port")
class ControlStateSemanticsTest {
    private val otherAddress =
        dummyServerAddress.copy(
            id = "0b7d3c52-3a0e-4a52-9d3b-1f2f7f1f9a10".toServerAddressId(),
            address = "https://jellyfin.example.org",
        )

    @Test
    fun `the sort order of the downloads`() =
        runAndroidComposeUiTest<ComponentActivity> {
            show {
                DownloadsScreenLayout(
                    state =
                        DownloadsState(
                            sections =
                                listOf(
                                    CollectionSection(
                                        id = 1,
                                        name = UiText.DynamicString("Movies"),
                                        items = listOf(dummyMovie),
                                    ),
                                ),
                        ),
                    onItemClick = {},
                    onShowClick = {},
                    onItemsDelete = {},
                    onSortOrderChange = {},
                    onCancelDownload = {},
                    onDismissDownload = {},
                    onRetryDownload = {},
                    onRetryClick = {},
                    onBrowseLibraryClick = {},
                    onStorageClick = {},
                )
            }
            onNodeWithContentDescription(string(CoreR.string.sort_by)).performClick()

            stop(string(CoreR.string.sort_recently_downloaded))
                .assert(selected(true))
                .assert(role(Role.RadioButton))
            stop(string(CoreR.string.sort_name)).assert(selected(false))
        }

    @Test
    fun `the server and the address in use`() =
        runAndroidComposeUiTest<ComponentActivity> {
            show {
                ServerSelectionItem(
                    server =
                        ServerWithAddresses(
                            server = dummyServer,
                            addresses = listOf(dummyServerAddress, otherAddress),
                            user = null,
                        ),
                    selected = true,
                    onClick = {},
                    onClickAddress = {},
                )
            }

            stop(dummyServer.name).assert(selected(true))
            stop(dummyServerAddress.address).assert(selected(true))
            stop(otherAddress.address).assert(selected(false))
        }

    @Test
    fun `a server that is not in use`() =
        runAndroidComposeUiTest<ComponentActivity> {
            show {
                ServerSelectionItem(
                    server =
                        ServerWithAddresses(
                            server = dummyServer,
                            addresses = listOf(dummyServerAddress),
                            user = null,
                        ),
                    selected = false,
                    onClick = {},
                    onClickAddress = {},
                )
            }

            stop(dummyServer.name).assert(selected(false))
        }

    @Test
    fun `a favorite has the button on`() =
        runAndroidComposeUiTest<ComponentActivity> {
            showButtons(favorite = true)

            favoriteButton().assertIsOn().assert(role(Role.Checkbox))
        }

    @Test
    fun `an item that is no favorite has the button off`() =
        runAndroidComposeUiTest<ComponentActivity> {
            showButtons(favorite = false)

            favoriteButton().assertIsOff().assertHasClickAction()
        }

    @Test
    fun `the move buttons of a Home row`() =
        runAndroidComposeUiTest<ComponentActivity> {
            show {
                HomeRowsScreenLayout(
                    state =
                        HomeRowsState(
                            rows =
                                listOf(HomeRowType.CONTINUE_WATCHING, HomeRowType.NEXT_UP).map {
                                    HomeRowEntry(HomeRowConfig(it), UiText.DynamicString(it.name))
                                },
                            isLoading = false,
                        ),
                    onAction = {},
                )
            }
            val up = string(FilmR.string.home_rows_move_up)
            val down = string(FilmR.string.home_rows_move_down)

            onNodeWithContentDescription("$up, CONTINUE_WATCHING").assertIsNotEnabled()
            onNodeWithContentDescription("$down, CONTINUE_WATCHING").assertHasClickAction()
            onNodeWithContentDescription("$up, NEXT_UP").assertHasClickAction()
            onNodeWithContentDescription("$down, NEXT_UP").assertIsNotEnabled()
        }

    @Test
    fun `the move buttons of an address`() =
        runAndroidComposeUiTest<ComponentActivity> {
            show {
                ServerAddressesLayout(
                    state =
                        ServerAddressesState(addresses = listOf(dummyServerAddress, otherAddress)),
                    onAction = {},
                )
            }
            val up = string(SetupR.string.ce_address_move_up)
            val down = string(SetupR.string.ce_address_move_down)

            onNodeWithContentDescription("$down, ${dummyServerAddress.address}")
                .assertHasClickAction()
            onNodeWithContentDescription("$up, ${otherAddress.address}").assertHasClickAction()
        }

    @Test
    fun `a face says its badges`() =
        runAndroidComposeUiTest<ComponentActivity> {
            show {
                Column {
                    UserItem(
                        user = dummyUser.copy(name = "Alice", pinHash = "x", lockType = "pattern"),
                        current = true,
                    )
                    UserItem(user = dummyUser.copy(name = "Bob"))
                }
            }

            stop("Alice")
                .assert(
                    state(
                        string(SetupR.string.ce_users_signed_in) +
                            ", " +
                            string(SetupR.string.ce_profile_lock_status_pattern),
                    ),
                )
            stop("Bob").assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))
        }

    private fun AndroidComposeUiTest<ComponentActivity>.showButtons(favorite: Boolean) = show {
        ItemButtonsBar(
            item = dummyEpisode.copy(favorite = favorite),
            onPlayClick = {},
            onMarkAsPlayedClick = {},
            onMarkAsFavoriteClick = {},
            onDownloadClick = {},
            onDownloadCancelClick = {},
            onDownloadDeleteClick = {},
            onTrailerClick = {},
        )
    }

    private fun AndroidComposeUiTest<ComponentActivity>.favoriteButton() =
        onNodeWithContentDescription(string(CoreR.string.favorite_button_description))

    private fun AndroidComposeUiTest<ComponentActivity>.show(content: @Composable () -> Unit) {
        setContent { FindroidTheme { content() } }
        waitForIdle()
    }

    private fun AndroidComposeUiTest<ComponentActivity>.string(id: Int) = activity!!.getString(id)

    private fun AndroidComposeUiTest<ComponentActivity>.stop(text: String) =
        onNode(hasText(text) and hasClickAction())

    private fun selected(value: Boolean) =
        SemanticsMatcher.expectValue(SemanticsProperties.Selected, value)

    private fun state(value: String) =
        SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, value)

    private fun role(role: Role) = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)
}
