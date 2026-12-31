package dev.jdtech.jellyfin.ce.presentation.settings

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.jdtech.jellyfin.domain.server.model.ServerCapabilities
import dev.jdtech.jellyfin.settings.R as SettingsR
import dev.jdtech.jellyfin.settings.domain.AppPreferences
import dev.jdtech.jellyfin.settings.domain.Constants
import dev.jdtech.jellyfin.settings.presentation.enums.AppVariant
import dev.jdtech.jellyfin.settings.presentation.models.Preference
import dev.jdtech.jellyfin.settings.presentation.models.PreferenceSelect
import dev.jdtech.jellyfin.settings.presentation.settings.SettingsPage
import dev.jdtech.jellyfin.settings.presentation.settings.SettingsPageViewModel
import dev.jdtech.jellyfin.settings.presentation.settings.SettingsTree
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.annotation.Config
import org.robolectric.junit.jupiter.RobolectricExtension

/**
 * #769: the settings of a feature the server lacks are not shown, on both variants, and the
 * auto-play select has no "Use server setting" for a server without that setting. With
 * [ServerCapabilities.ALL] (Jellyfin) everything is as before. The capabilities are read on every
 * load, so a switch of server shows on the next one.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@ExtendWith(RobolectricExtension::class)
@Config(sdk = [34], application = Application::class)
class SettingsCapabilitiesTest {
    private lateinit var context: Context
    private lateinit var appPreferences: AppPreferences
    private var capabilities = ServerCapabilities.ALL

    @BeforeEach
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        appPreferences =
            AppPreferences(context.getSharedPreferences("capabilities", Context.MODE_PRIVATE))
    }

    private fun tree(variant: AppVariant) = SettingsTree(appPreferences, variant) { capabilities }

    /** The pages about the player in [variant]: one on the phone, four on TV (#1463). */
    private fun player(variant: AppVariant) =
        playerPages(variant).map {
            settingsPageViewModel(context, tree(variant), it.path(variant))
        }

    /** The rows of those pages as the server in use now has them, by name. */
    private fun List<SettingsPageViewModel>.playerRows(): List<Preference> = flatMap { page ->
        page.loadPreferences()
        page.state.value.preferenceGroups.flatMap { it.preferences }
    }

    private fun List<SettingsPageViewModel>.names() = playerRows().map { it.nameStringResource }

    private fun List<SettingsPageViewModel>.autoPlayNext(): PreferenceSelect =
        playerRows().filterIsInstance<PreferenceSelect>().first {
            it.nameStringResource == SettingsR.string.pref_player_autoplay_next
        }

    /** The pages with the Interface rows in [variant]: on TV, Appearance and Device (#1463). */
    private fun interfacePage(variant: AppVariant) =
        pagesWithRowsOf(SettingsPage.INTERFACE, variant).map {
            settingsPageViewModel(context, tree(variant), it.path(variant))
        }

    private fun List<SettingsPageViewModel>.interfaceSettings(): List<Int> = names()

    // A row of each: the groups have no title on the TV's pages.
    private val aSegmentRow = SettingsR.string.pref_player_media_segments_on_seek_bar
    private val theTrickplayRow = SettingsR.string.pref_player_trickplay

    @Test
    fun `Jellyfin shows the segment and trickplay settings on both variants`() = runTest {
        for (variant in AppVariant.entries) {
            val names = player(variant).names()

            assertTrue(names.contains(aSegmentRow), "$variant")
            assertTrue(names.contains(theTrickplayRow), "$variant")
        }
        // And the TV's Playback page has the way to the segments page.
        assertTrue(player(AppVariant.TV).names().contains(SettingsR.string.media_segments))
    }

    @Test
    fun `without media segments or trickplay their settings are gone on both variants`() = runTest {
        for (variant in AppVariant.entries) {
            capabilities = ServerCapabilities.ALL.copy(mediaSegments = false)
            val pages = player(variant)
            var names = pages.names()
            assertFalse(names.contains(aSegmentRow), "$variant")
            // The TV's way to the segments page is gone with them.
            assertFalse(names.contains(SettingsR.string.media_segments), "$variant")
            assertTrue(names.contains(theTrickplayRow), "$variant")

            // The next load follows the server in use now.
            capabilities = ServerCapabilities.ALL.copy(trickplay = false)
            names = pages.names()
            assertTrue(names.contains(aSegmentRow), "$variant")
            assertFalse(names.contains(theTrickplayRow), "$variant")
        }
    }

    @Test
    fun `Jellyfin's auto-play select keeps its server choice and summary`() = runTest {
        for (variant in AppVariant.entries) {
            val select = player(variant).autoPlayNext()

            assertEquals(SettingsR.array.player_autoplay_next, select.options)
            assertEquals(SettingsR.array.player_autoplay_next_values, select.optionValues)
            assertEquals(
                SettingsR.string.pref_player_autoplay_next_summary,
                select.descriptionStringRes,
            )
            assertEquals(Constants.PlayerAutoPlayNext.SERVER, select.value)
        }
    }

    @Test
    fun `without the server setting auto-play offers Always and Never`() = runTest {
        capabilities = ServerCapabilities.ALL.copy(autoPlayNextSetting = false)
        for (variant in AppVariant.entries) {
            val select = player(variant).autoPlayNext()

            assertEquals(SettingsR.array.ce_player_autoplay_next_local, select.options)
            assertEquals(
                listOf(Constants.PlayerAutoPlayNext.ON, Constants.PlayerAutoPlayNext.OFF),
                context.resources.getStringArray(select.optionValues).toList(),
            )
            assertNull(select.descriptionStringRes)
            // The stored default follows the server; the player then plays on, as Always.
            assertEquals(Constants.PlayerAutoPlayNext.ON, select.value)
        }
        // Showing it changed nothing that is stored.
        assertEquals(
            Constants.PlayerAutoPlayNext.SERVER,
            appPreferences.getValue(appPreferences.playerAutoPlayNext),
        )
    }

    @Test
    fun `without theme songs the TV has no theme music switch`() = runTest {
        assertTrue(
            interfacePage(AppVariant.TV)
                .interfaceSettings()
                .contains(SettingsR.string.pref_tv_theme_music),
        )

        capabilities = ServerCapabilities.ALL.copy(themeSongs = false)
        val names = interfacePage(AppVariant.TV).interfaceSettings()

        assertFalse(names.contains(SettingsR.string.pref_tv_theme_music))
        // The rest of its group stays.
        assertTrue(names.isNotEmpty())
    }
}
