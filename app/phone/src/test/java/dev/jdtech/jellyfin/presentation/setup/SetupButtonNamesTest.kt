package dev.jdtech.jellyfin.presentation.setup

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import dev.jdtech.jellyfin.core.R as CoreR
import dev.jdtech.jellyfin.core.presentation.dummy.dummyDiscoveredServer
import dev.jdtech.jellyfin.core.presentation.dummy.dummyServer
import dev.jdtech.jellyfin.core.presentation.dummy.dummyServerAddress
import dev.jdtech.jellyfin.core.presentation.dummy.dummyUser
import dev.jdtech.jellyfin.domain.common.model.toServerAddressId
import dev.jdtech.jellyfin.domain.server.model.ServerWithAddresses
import dev.jdtech.jellyfin.presentation.setup.addresses.ServerAddressesLayout
import dev.jdtech.jellyfin.presentation.setup.addserver.AddServerScreenLayout
import dev.jdtech.jellyfin.presentation.setup.login.LoginScreenLayout
import dev.jdtech.jellyfin.presentation.setup.pin.ProfilePinLayout
import dev.jdtech.jellyfin.presentation.setup.servers.ServersScreenLayout
import dev.jdtech.jellyfin.presentation.setup.users.UsersScreenLayout
import dev.jdtech.jellyfin.presentation.theme.FindroidTheme
import dev.jdtech.jellyfin.setup.R as SetupR
import dev.jdtech.jellyfin.setup.presentation.addresses.ServerAddressesState
import dev.jdtech.jellyfin.setup.presentation.addserver.AddServerState
import dev.jdtech.jellyfin.setup.presentation.login.LoginState
import dev.jdtech.jellyfin.setup.presentation.pin.ProfilePinSettingsState
import dev.jdtech.jellyfin.setup.presentation.servers.ServersState
import dev.jdtech.jellyfin.setup.presentation.users.UsersState
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.junit.jupiter.RobolectricExtension

/**
 * #1395: what can be tapped on these setup screens has a name for a screen reader. The text of an
 * extended floating action button does not count: Material3 clears its semantics, so the icon has
 * to carry the name.
 */
@ExtendWith(RobolectricExtension::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "w412dp-h915dp-port")
class SetupButtonNamesTest {
    @Test
    fun `servers`() =
        check(CoreR.string.navigate_back, SetupR.string.servers_btn_add_server) {
            ServersScreenLayout(
                state =
                    ServersState(
                        servers =
                            listOf(
                                ServerWithAddresses(
                                    server = dummyServer,
                                    addresses = listOf(dummyServerAddress),
                                    user = null,
                                ),
                            ),
                    ),
                onAction = {},
            )
        }

    @Test
    fun `users`() =
        check(
            CoreR.string.navigate_back,
            SetupR.string.ce_users_switch_server,
            SetupR.string.users_btn_add_user,
            // #1399: the bin says which user it removes.
            then = {
                val remove = activity!!.getString(SetupR.string.remove_user_dialog)
                onNodeWithContentDescription("$remove, ${dummyUser.name}").assertExists()
            },
        ) {
            UsersScreenLayout(state = UsersState(users = listOf(dummyUser)), onAction = {})
        }

    @Test
    fun `add server`() =
        check(CoreR.string.navigate_back) {
            AddServerScreenLayout(
                state = AddServerState(discoveredServers = listOf(dummyDiscoveredServer)),
                onAction = {},
            )
        }

    @Test
    fun `addresses`() =
        check(
            CoreR.string.navigate_back,
            SetupR.string.add_address,
        ) {
            ServerAddressesLayout(
                state =
                    ServerAddressesState(
                        addresses =
                            listOf(
                                dummyServerAddress,
                                dummyServerAddress.copy(
                                    id = "0b7d3c52-3a0e-4a52-9d3b-1f2f7f1f9a10".toServerAddressId(),
                                    address = "https://jellyfin.example.org",
                                ),
                            ),
                    ),
                onAction = {},
            )
        }

    @Test
    fun `profile lock`() =
        check(CoreR.string.navigate_back) {
            ProfilePinLayout(state = ProfilePinSettingsState(), onAction = {})
        }

    @Test
    fun `login, where the eye says what a tap does`() =
        check(
            CoreR.string.navigate_back,
            SetupR.string.ce_users_switch_server,
            SetupR.string.ce_password_show,
            then = {
                onNodeWithContentDescription(activity!!.getString(SetupR.string.ce_password_show))
                    .performClick()
                onNodeWithContentDescription(activity!!.getString(SetupR.string.ce_password_hide))
                    .assertExists()
            },
        ) {
            LoginScreenLayout(state = LoginState(quickConnectEnabled = true), onAction = {})
        }

    /** Shows [screen] and checks that each of [names] is a description and no button lacks one. */
    private fun check(
        vararg names: Int,
        then: AndroidComposeUiTest<ComponentActivity>.() -> Unit = {},
        screen: @Composable () -> Unit,
    ) =
        runAndroidComposeUiTest<ComponentActivity> {
            setContent { FindroidTheme { screen() } }

            val buttons = onAllNodes(hasClickAction()).fetchSemanticsNodes()
            assertTrue(buttons.isNotEmpty(), message = "nothing to tap on this screen")
            val nameless = buttons.filter { it.name().isBlank() }.map { it.boundsInRoot }
            assertEquals(emptyList(), nameless, message = "buttons without a name")
            names.forEach { onNodeWithContentDescription(activity!!.getString(it)).assertExists() }
            then()
        }

    private fun SemanticsNode.name(): String =
        listOfNotNull(
                config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" "),
                config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text },
            )
            .joinToString(" ")
}
