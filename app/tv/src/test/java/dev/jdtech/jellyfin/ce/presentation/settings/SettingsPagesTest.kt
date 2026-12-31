package dev.jdtech.jellyfin.ce.presentation.settings

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import dev.jdtech.jellyfin.TV_IMAGE_CACHE_SIZE_MB
import dev.jdtech.jellyfin.application.server.service.AccountPermissions
import dev.jdtech.jellyfin.domain.common.model.toServerId
import dev.jdtech.jellyfin.domain.common.model.toUserId
import dev.jdtech.jellyfin.domain.server.port.ActiveServer
import dev.jdtech.jellyfin.domain.server.port.ActiveServerHolder
import dev.jdtech.jellyfin.settings.R as SettingsR
import dev.jdtech.jellyfin.settings.domain.AppCaches
import dev.jdtech.jellyfin.settings.domain.AppPreferences
import dev.jdtech.jellyfin.settings.domain.bounded
import dev.jdtech.jellyfin.settings.presentation.enums.AppVariant
import dev.jdtech.jellyfin.settings.presentation.models.Preference
import dev.jdtech.jellyfin.settings.presentation.models.PreferenceAction
import dev.jdtech.jellyfin.settings.presentation.models.PreferenceAppLanguage
import dev.jdtech.jellyfin.settings.presentation.models.PreferenceCategory
import dev.jdtech.jellyfin.settings.presentation.models.PreferenceDynamicSelect
import dev.jdtech.jellyfin.settings.presentation.models.PreferenceFileEdit
import dev.jdtech.jellyfin.settings.presentation.models.PreferenceGroup
import dev.jdtech.jellyfin.settings.presentation.models.PreferenceIntInput
import dev.jdtech.jellyfin.settings.presentation.models.PreferenceLongInput
import dev.jdtech.jellyfin.settings.presentation.models.PreferenceSelect
import dev.jdtech.jellyfin.settings.presentation.models.PreferenceSwitch
import dev.jdtech.jellyfin.settings.presentation.settings.AudioSubtitlesSettingsViewModel
import dev.jdtech.jellyfin.settings.presentation.settings.CacheSettingsViewModel
import dev.jdtech.jellyfin.settings.presentation.settings.DownloadSettingsViewModel
import dev.jdtech.jellyfin.settings.presentation.settings.InterfaceSettingsViewModel
import dev.jdtech.jellyfin.settings.presentation.settings.LookSettingsViewModel
import dev.jdtech.jellyfin.settings.presentation.settings.PlaybackSettingsViewModel
import dev.jdtech.jellyfin.settings.presentation.settings.PlayerSettingsViewModel
import dev.jdtech.jellyfin.settings.presentation.settings.ProfileSettingsViewModel
import dev.jdtech.jellyfin.settings.presentation.settings.SettingsAction
import dev.jdtech.jellyfin.settings.presentation.settings.SettingsEvent
import dev.jdtech.jellyfin.settings.presentation.settings.SettingsPage
import dev.jdtech.jellyfin.settings.presentation.settings.SettingsPageViewModel
import dev.jdtech.jellyfin.settings.presentation.settings.SettingsTree
import dev.jdtech.jellyfin.settings.presentation.settings.SubtitleStyleSettingsViewModel
import dev.jdtech.jellyfin.testing.FakeContractLibrary
import dev.jdtech.jellyfin.testing.FakeMediaServer
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.junit.jupiter.RobolectricExtension

/**
 * #969: each settings page has its own view model. What moved there from the one view model: the
 * rows of the page, the bounds on load and save, the dependencies, the storage options, Smart
 * Downloads' start date, Clear cache, and the rows that open other pages and screens.
 */
@ExtendWith(RobolectricExtension::class)
@Config(sdk = [34], application = Application::class)
class SettingsPagesTest {
    private lateinit var context: Context
    private lateinit var appPreferences: AppPreferences

    @BeforeEach
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        appPreferences =
            AppPreferences(context.getSharedPreferences("settings_pages", Context.MODE_PRIVATE))
    }

    private fun tree(variant: AppVariant = AppVariant.PHONE) = SettingsTree(appPreferences, variant)

    private fun SettingsPageViewModel.rows(): List<Preference> {
        loadPreferences()
        // The load runs on the main looper; the Downloads page reads the storage on the
        // dispatcher it was given, which in these tests runs at once.
        shadowOf(Looper.getMainLooper()).idle()
        return state.value.preferenceGroups.flatMap { it.preferences }
    }

    private inline fun <reified T : Preference> SettingsPageViewModel.row(name: Int): T =
        rows().filterIsInstance<T>().first { it.nameStringResource == name }

    private fun SettingsPageViewModel.nextEvent(action: () -> Unit): SettingsEvent = runBlocking {
        action()
        withTimeout(1_000) { events.first() }
    }

    @Test
    fun `each page shows only its own rows`() {
        for (variant in AppVariant.entries) {
            for (page in SettingsPage.entries) {
                val rows =
                    settingsPageViewModel(context, tree(variant), page.path).rows().map {
                        it.nameStringResource
                    }
                val others =
                    SettingsPage.entries
                        .filter { it != page }
                        .flatMap { settingsPageViewModel(context, tree(variant), it.path).rows() }
                        // The same switch can be on two pages only as a row that opens another.
                        .filterNot { it is PreferenceCategory }
                        .map { it.nameStringResource }
                assertTrue(
                    rows.filterNot { it in pageNames }.none { it in others },
                    "$variant $page shares rows with another page",
                )
            }
        }
    }

    private val pageNames = SettingsPage.entries.map { it.nameStringResource }

    @Test
    fun `the TV's Device page opens the screensaver settings, the phone has no such row`() {
        // #1463: they could only be reached from Android's own screensaver page.
        val interfacePage = SettingsPage.INTERFACE.path
        val tv =
            settingsPageViewModel(
                context,
                tree(AppVariant.TV),
                SettingsPage.DEVICE.path(AppVariant.TV),
            )
        val row = tv.row<PreferenceCategory>(SettingsR.string.pref_tv_screensaver_title)
        assertEquals(
            SettingsEvent.NavigateToScreensaverSettings,
            tv.nextEvent { row.onClick(row) },
        )

        val phone = settingsPageViewModel(context, tree(AppVariant.PHONE), interfacePage)
        assertTrue(
            phone.rows().none {
                it.nameStringResource == SettingsR.string.pref_tv_screensaver_title
            },
        )
    }

    @Test
    fun `each app has one App language row`() {
        // #1463: the TV lists the languages in its pane, from Android 13 (these tests run on 14).
        for (variant in AppVariant.entries) {
            // On the Language page of the phone, and on the TV's Device page.
            val page = if (variant == AppVariant.TV) SettingsPage.DEVICE else SettingsPage.LANGUAGE
            val rows =
                settingsPageViewModel(context, tree(variant), page.path(variant))
                    .rows()
                    .filterIsInstance<PreferenceAppLanguage>()
            assertEquals(1, rows.size, "$variant")
            assertTrue(rows.single().enabled, "$variant")
        }
    }

    @Test
    fun `every number on a TV page has values to pick from, its default among them`() {
        // #1463: the TV lists the values; a number without them could not be changed there.
        var numbers = 0
        for (page in SettingsPage.entries) {
            val rows = settingsPageViewModel(context, tree(AppVariant.TV), page.path).rows()
            numbers += rows.count { it is PreferenceIntInput || it is PreferenceLongInput }
            for (row in rows.filterIsInstance<PreferenceIntInput>()) {
                val name = context.resources.getResourceEntryName(row.nameStringResource)
                assertTrue(row.choices.size >= 3, "$name has no values to pick from")
                assertEquals(row.choices.sorted(), row.choices, "$name is out of order")
                val default = row.backendPreference.defaultValue
                assertTrue(default in row.choices, "$name lacks its default, $default")
                // The TV's image cache starts at its own size (`useTvImageCacheSize`).
                if (row.backendPreference == appPreferences.imageCacheSize) {
                    assertTrue(TV_IMAGE_CACHE_SIZE_MB in row.choices, "$name lacks the TV's size")
                }
                // A value the app would clamp is no choice (#559).
                for (choice in row.choices) {
                    assertEquals(
                        choice,
                        appPreferences.bounded(row.backendPreference, choice),
                        "$name offers $choice",
                    )
                }
            }
            for (row in rows.filterIsInstance<PreferenceLongInput>()) {
                val name = context.resources.getResourceEntryName(row.nameStringResource)
                assertTrue(row.choices.size >= 3, "$name has no values to pick from")
                assertEquals(row.choices.sorted(), row.choices, "$name is out of order")
                val default = row.backendPreference.defaultValue
                assertTrue(default in row.choices, "$name lacks its default, $default")
            }
        }
        // Cache size, Next Up days, three timeouts, two segment times, three for Still watching
        // and the subtitle size. A new number row raises this.
        assertEquals(11, numbers, "the TV pages were not all loaded, or a number row came or went")
    }

    @Test
    fun `every row the TV may show is on exactly one of its pages`() {
        // #1463, TV ADR 0010: the TV lays the rows of the phone's Language, Interface and Player
        // pages, and the account rows of its first page, out over pages of its own. A row added
        // to one of those that the TV may show has to be given a TV page.
        val tv = AppVariant.TV
        fun name(row: Preference) = context.resources.getResourceEntryName(row.nameStringResource)
        val account = ProfileSettingsViewModel(tree(tv))
        val defined =
            (AudioSubtitlesSettingsViewModel(context, tree(tv)).languageGroups +
                    LookSettingsViewModel(context, tree(tv)).interfaceGroups +
                    PlaybackSettingsViewModel(context, tree(tv)).playerGroups)
                .flatMap { it.preferences }
                .filter { tv in it.supportedDeviceTypes }
                .map(::name) +
                listOfNotNull(
                        account.users,
                        account.askUserOnStart,
                        account.profileLock,
                        account.servers,
                        account.permissionsPage,
                    )
                    .map(::name)
        val shown =
            (SettingsPage.entries - SettingsPage.ROOT)
                .flatMap { page ->
                    settingsPageViewModel(context, tree(tv), page.path(tv)).rows()
                }
                .map(::name)
                .groupingBy { it }
                .eachCount()
        assertTrue(defined.size > 40, "the rows were not found: ${defined.size}")
        assertEquals(defined.size, defined.toSet().size, "a row is defined twice for the TV")
        assertEquals(emptyList(), defined.filter { shown[it] != 1 }, "not on exactly one TV page")

        // The phone's pages are empty on TV, and the TV's pages on the phone.
        for (page in listOf(SettingsPage.LANGUAGE, SettingsPage.INTERFACE, SettingsPage.PLAYER)) {
            assertTrue(
                settingsPageViewModel(context, tree(tv), page.path).rows().isEmpty(),
                "$page has rows on TV",
            )
        }
        val tvOnly =
            playerPages(tv) + SettingsPage.LOOK + SettingsPage.PROFILE + SettingsPage.DEVICE
        for (page in tvOnly) {
            assertTrue(
                settingsPageViewModel(context, tree(), page.path(tv)).rows().isEmpty(),
                "$page has rows on the phone",
            )
        }
    }

    @Test
    fun `the TV's first page is its seven pages, and Device opens the expert ones`() {
        val tv = AppVariant.TV
        val top = topPage(tree(tv)).rows().map { it.nameStringResource }
        assertEquals(
            listOf(
                    SettingsPage.AUDIO_SUBTITLES,
                    SettingsPage.PLAYBACK,
                    SettingsPage.REMOTE,
                    SettingsPage.LOOK,
                    SettingsPage.PROFILE,
                    SettingsPage.DEVICE,
                )
                .map { it.nameStringResource } + SettingsR.string.about,
            top,
        )

        val device = settingsPageViewModel(context, tree(tv), SettingsPage.DEVICE.path(tv))
        val rows = device.rows().filterIsInstance<PreferenceCategory>()
        // Permissions only where one applies on this Android version.
        val below =
            listOf(SettingsPage.OUTPUT, SettingsPage.NETWORK, SettingsPage.CACHE) +
                listOfNotNull(
                    SettingsPage.PERMISSIONS.takeIf {
                        ProfileSettingsViewModel(tree(tv)).permissionsPage != null
                    },
                )
        for (page in below) {
            val row = rows.single { it.nameStringResource == page.nameStringResource }
            assertEquals(
                SettingsEvent.NavigateToSettings(page.path(tv)),
                device.nextEvent { row.onClick(row) },
            )
        }
        // Each row sends its event from the page that shows it: Servers and Detail pages are
        // rows of the page's own source, Subtitle style is lent by the player's rows.
        val servers = rows.single {
            it.nameStringResource == SettingsR.string.settings_category_servers
        }
        assertEquals(SettingsEvent.NavigateToServers, device.nextEvent { servers.onClick(servers) })
        val audio = settingsPageViewModel(context, tree(tv), SettingsPage.AUDIO_SUBTITLES.path(tv))
        val style = audio.row<PreferenceCategory>(SettingsR.string.subtitle_style)
        assertEquals(
            SettingsEvent.NavigateToSubtitleStyle,
            audio.nextEvent { style.onClick(style) },
        )
        val look = settingsPageViewModel(context, tree(tv), SettingsPage.LOOK.path(tv))
        val details = look.row<PreferenceCategory>(SettingsR.string.ce_settings_detail_pages)
        assertEquals(
            SettingsEvent.NavigateToSettings(SettingsPage.DETAIL_PAGES.path(tv)),
            look.nextEvent { details.onClick(details) },
        )
    }

    @Test
    fun `the TV gets no row it has no way to draw`() {
        // #1463: these types have an empty branch in TvSettingsLayout. The App language row once
        // reached the TV that way, before it had a row, and left an empty group on its page.
        for (page in SettingsPage.entries) {
            val undrawn =
                settingsPageViewModel(context, tree(AppVariant.TV), page.path).rows().filter {
                    it is PreferenceDynamicSelect || it is PreferenceFileEdit
                }
            assertTrue(
                undrawn.isEmpty(),
                "TV $page has rows the TV does not draw: " +
                    undrawn.map { context.resources.getResourceEntryName(it.nameStringResource) },
            )
        }
    }

    @Test
    fun `a number out of range is shown and saved within its bounds`() {
        appPreferences.setValue(appPreferences.subtitleFontScale, 500)
        appPreferences.setValue(appPreferences.stillWatchingPromptTimeoutSeconds, 1)
        appPreferences.setValue(appPreferences.smartDownloadsKeepReady, 0)

        val subtitles = SubtitleStyleSettingsViewModel(tree(AppVariant.TV))
        val scale = subtitles.row<PreferenceIntInput>(SettingsR.string.subtitle_font_scale)
        assertEquals(200, scale.value)
        subtitles.onAction(SettingsAction.OnUpdate(scale.copy(value = 10)))
        assertEquals(50, appPreferences.getValue(appPreferences.subtitleFontScale))

        val player = PlayerSettingsViewModel(context, tree())
        val timeout =
            player.row<PreferenceIntInput>(
                SettingsR.string.pref_player_still_watching_prompt_timeout,
            )
        assertEquals(5, timeout.value)
        player.onAction(SettingsAction.OnUpdate(timeout.copy(value = 0)))
        assertEquals(5, appPreferences.getValue(appPreferences.stillWatchingPromptTimeoutSeconds))

        val downloads = DownloadSettingsViewModel(context, tree(), Dispatchers.Unconfined)
        val keep = downloads.row<PreferenceIntInput>(SettingsR.string.pref_download_smart_keep)
        assertEquals(1, keep.value)
        downloads.onAction(SettingsAction.OnUpdate(keep.copy(value = -3)))
        assertEquals(1, appPreferences.getValue(appPreferences.smartDownloadsKeepReady))
    }

    @Test
    fun `a row that is off names the switch that turns it on`() {
        // #1463: the TV's pane says it. Before, the row took focus and said nothing.
        fun groups() =
            settingsPageViewModel(
                    context,
                    tree(AppVariant.TV),
                    SettingsPage.PLAYBACK.path(AppVariant.TV),
                )
                .run {
                    rows()
                    state.value.preferenceGroups
                }
        fun afterEpisodes(groups: List<PreferenceGroup>) =
            groups
                .flatMap { it.preferences }
                .first {
                    it.nameStringResource ==
                        SettingsR.string.pref_player_still_watching_after_episodes
                }

        appPreferences.setValue(appPreferences.stillWatchingEnabled, false)
        val off = groups()
        assertEquals(
            SettingsR.string.pref_player_still_watching,
            switchThatTurnsOn(afterEpisodes(off), off),
        )

        appPreferences.setValue(appPreferences.stillWatchingEnabled, true)
        val on = groups()
        assertNull(switchThatTurnsOn(afterEpisodes(on), on))
    }

    @Test
    fun `a row whose switch is off is shown disabled`() {
        appPreferences.setValue(appPreferences.playerGestures, false)
        val player = PlayerSettingsViewModel(context, tree())

        assertTrue(player.row<PreferenceSwitch>(SettingsR.string.player_gestures).enabled)
        assertFalse(player.row<PreferenceSwitch>(SettingsR.string.player_gestures_seek).enabled)
    }

    @Test
    fun `turning Smart Downloads on starts it from now, turning it off does not`() {
        val downloads = DownloadSettingsViewModel(context, tree(), Dispatchers.Unconfined)
        val smart = downloads.row<PreferenceSwitch>(SettingsR.string.pref_download_smart)

        downloads.onAction(SettingsAction.OnUpdate(smart.copy(value = false)))
        assertEquals(0L, appPreferences.getValue(appPreferences.smartDownloadsSince))

        downloads.onAction(SettingsAction.OnUpdate(smart.copy(value = true)))
        assertTrue(appPreferences.getValue(appPreferences.smartDownloadsSince) > 0L)
        assertTrue(appPreferences.getValue(appPreferences.smartDownloads))
    }

    @Test
    fun `the storage select lists the device's storage`() {
        val storage =
            DownloadSettingsViewModel(context, tree(), Dispatchers.Unconfined)
                .row<PreferenceDynamicSelect>(SettingsR.string.pref_download_storage_location)

        assertEquals("0", storage.dynamicOptions.first().first)
    }

    @Test
    fun `Clear cache clears the caches and says so`() {
        var cleared = false
        val cache =
            CacheSettingsViewModel(
                tree(),
                object : AppCaches {
                    override suspend fun clear() {
                        cleared = true
                    }
                },
            )
        val clear = cache.row<PreferenceAction>(SettingsR.string.settings_clear_cache_title)

        val event = cache.nextEvent { clear.onClick(clear) }

        assertEquals(SettingsEvent.CacheCleared, event)
        assertTrue(cleared)
    }

    @Test
    fun `the top page opens each page below it by its path`() {
        val settings = topPage(tree())
        val categories = settings.rows().filterIsInstance<PreferenceCategory>()
        // The phone's top page: the TV's own pages are not on it.
        val onTvOnly =
            setOf(
                SettingsPage.AUDIO_SUBTITLES,
                SettingsPage.PLAYBACK,
                SettingsPage.REMOTE,
                SettingsPage.LOOK,
                SettingsPage.PROFILE,
                SettingsPage.DEVICE,
            )
        val below = SettingsPage.entries.filter { it.parent == SettingsPage.ROOT } - onTvOnly

        for (page in below.filter { it != SettingsPage.PERMISSIONS }) {
            val row = categories.first { it.nameStringResource == page.nameStringResource }
            assertEquals(
                SettingsEvent.NavigateToSettings(page.path),
                settings.nextEvent { row.onClick(row) },
            )
        }
        val users = categories.first { it.nameStringResource == SettingsR.string.users }
        assertEquals(SettingsEvent.NavigateToUsers, settings.nextEvent { users.onClick(users) })
    }

    @Test
    fun `only an administrator on the phone can hide the server management, and show it again`() {
        val name = SettingsR.string.ce_pref_hide_server_management
        val active =
            ActiveServerHolder(
                ActiveServer(serverId = "server".toServerId(), userId = FakeContractLibrary.userId),
            )
        val permissions = AccountPermissions(FakeMediaServer(), active)
        val phone = topPage(tree(), active, permissions)
        assertTrue(phone.rows().none { it.nameStringResource == name })

        // The answer comes while the page is open: the row is there without another load.
        runBlocking { permissions.refresh() }
        shadowOf(Looper.getMainLooper()).idle()
        val rows = phone.state.value.preferenceGroups.flatMap { it.preferences }
        assertTrue(rows.any { it.nameStringResource == name })

        phone.onAction(
            SettingsAction.OnUpdate(phone.row<PreferenceSwitch>(name).copy(value = true)),
        )
        assertTrue(phone.row<PreferenceSwitch>(name).value)
        val account = assertNotNull(active.value.account)
        assertTrue(appPreferences.getValue(appPreferences.hideServerManagement(account)))

        val tv = topPage(tree(AppVariant.TV), active, permissions)
        assertTrue(tv.rows().none { it.nameStringResource == name })
    }

    @Test
    fun `each of two administrators of a server hides it for themselves`() {
        val name = SettingsR.string.ce_pref_hide_server_management
        val one = ActiveServer(serverId = "server".toServerId(), userId = "one".toUserId())
        val two = one.copy(userId = "two".toUserId())
        val active = ActiveServerHolder(one)
        val server = FakeMediaServer()
        server.session.use(baseUrl = null, accessToken = null, userId = one.userId)
        val permissions = AccountPermissions(server, active)
        runBlocking { permissions.refresh() }
        val page = topPage(tree(), active, permissions)
        page.onAction(SettingsAction.OnUpdate(page.row<PreferenceSwitch>(name).copy(value = true)))

        // The page stays open while the account changes.
        active.switchTo(two)
        server.session.use(baseUrl = null, accessToken = null, userId = two.userId)
        runBlocking { permissions.refresh() }
        shadowOf(Looper.getMainLooper()).idle()
        val row =
            page.state.value.preferenceGroups
                .flatMap { it.preferences }
                .filterIsInstance<PreferenceSwitch>()
                .first { it.nameStringResource == name }

        assertFalse(row.value)
        assertEquals(
            appPreferences.hideServerManagement(assertNotNull(two.account)),
            row.backendPreference,
        )
    }

    @Test
    fun `the profile row is a PIN on TV and a lock on phone`() {
        // On TV the row is on the Profile page (#1463).
        val tv =
            settingsPageViewModel(
                    context,
                    tree(AppVariant.TV),
                    SettingsPage.PROFILE.path(AppVariant.TV),
                )
                .rows()
                .map { it.nameStringResource }
        val phone = topPage(tree(AppVariant.PHONE)).rows().map { it.nameStringResource }

        assertTrue(SettingsR.string.ce_settings_profile_pin in tv)
        assertTrue(SettingsR.string.ce_settings_profile_lock in phone)
    }

    @Test
    fun `Player opens mpv options as a page and subtitle style as a screen`() {
        val player = PlayerSettingsViewModel(context, tree())
        val categories = player.rows().filterIsInstance<PreferenceCategory>()
        val mpv = categories.first { it.nameStringResource == SettingsR.string.mpv_options }
        val subtitles = categories.first {
            it.nameStringResource == SettingsR.string.subtitle_style
        }

        assertEquals(
            SettingsEvent.NavigateToSettings(SettingsPage.MPV.path),
            player.nextEvent { mpv.onClick(mpv) },
        )
        assertEquals(
            SettingsEvent.NavigateToSubtitleStyle,
            player.nextEvent { subtitles.onClick(subtitles) },
        )
    }

    @Test
    fun `picking a theme applies it at once`() {
        val page = InterfaceSettingsViewModel(context, tree())
        val theme = page.row<PreferenceSelect>(SettingsR.string.theme)

        assertEquals(SettingsEvent.UpdateTheme("dark"), page.nextEvent { theme.onUpdate("dark") })
        assertEquals(SettingsEvent.UpdateTheme("system"), page.nextEvent { theme.onUpdate(null) })
    }
}
