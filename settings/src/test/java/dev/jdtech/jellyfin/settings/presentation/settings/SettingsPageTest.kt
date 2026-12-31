package dev.jdtech.jellyfin.settings.presentation.settings

import dev.jdtech.jellyfin.settings.R
import dev.jdtech.jellyfin.settings.presentation.enums.AppVariant
import kotlin.test.assertEquals
import org.junit.jupiter.api.Test

/** #969: a route's path of names finds the page it was made for, as the one tree walk did. */
class SettingsPageTest {
    @Test
    fun `every page is found again from its own path`() {
        for (page in SettingsPage.entries) {
            assertEquals(page, SettingsPage.of(page.path), "$page")
        }
    }

    @Test
    fun `the paths the screens navigate to`() {
        assertEquals(emptyList(), SettingsPage.ROOT.path)
        assertEquals(listOf(R.string.settings_category_player), SettingsPage.PLAYER.path)
        assertEquals(
            listOf(R.string.settings_category_interface, R.string.ce_settings_detail_pages),
            SettingsPage.DETAIL_PAGES.path,
        )
        assertEquals(
            listOf(R.string.settings_category_player, R.string.mpv_options),
            SettingsPage.MPV.path,
        )
    }

    /** A back stack saved before the TV got its own pages can still hold a path of the phone. */
    @Test
    fun `an old path to a page the TV no longer has opens the page with most of its rows`() {
        val tv = AppVariant.TV
        assertEquals(SettingsPage.PLAYBACK, SettingsPage.PLAYER.shownOn(tv))
        assertEquals(SettingsPage.AUDIO_SUBTITLES, SettingsPage.LANGUAGE.shownOn(tv))
        assertEquals(SettingsPage.LOOK, SettingsPage.INTERFACE.shownOn(tv))
        // Subtitle style was under Player there. Its name is skipped now, so the old path ends
        // on Player, and the TV shows Playback.
        val old = listOf(R.string.settings_category_player, R.string.subtitle_style)
        assertEquals(SettingsPage.PLAYBACK, SettingsPage.of(old).shownOn(tv))
        val phoneOnly = setOf(SettingsPage.PLAYER, SettingsPage.LANGUAGE, SettingsPage.INTERFACE)
        for (page in SettingsPage.entries) {
            assertEquals(page, page.shownOn(AppVariant.PHONE), "$page on the phone")
            if (page !in phoneOnly) assertEquals(page, page.shownOn(tv), "$page")
        }
    }

    /** #1463, TV ADR 0010: the TV has a tree of its own, and a path of either tree is found. */
    @Test
    fun `the TV's paths`() {
        val tv = AppVariant.TV
        assertEquals(listOf(R.string.ce_settings_playback), SettingsPage.PLAYBACK.path(tv))
        assertEquals(
            listOf(R.string.ce_settings_audio_subtitles, R.string.subtitle_style),
            SettingsPage.SUBTITLE_STYLE.path(tv),
        )
        // Under Player on the phone, under Device and its output page on TV.
        assertEquals(
            listOf(
                R.string.settings_category_device,
                R.string.ce_settings_output,
                R.string.mpv_options,
            ),
            SettingsPage.MPV.path(tv),
        )
        assertEquals(
            listOf(R.string.settings_category_device, R.string.settings_category_network),
            SettingsPage.NETWORK.path(tv),
        )
        assertEquals(SettingsPage.DEVICE, SettingsPage.NETWORK.parent(tv))
        assertEquals(SettingsPage.ROOT, SettingsPage.NETWORK.parent(AppVariant.PHONE))
        for (page in SettingsPage.entries) {
            assertEquals(page, SettingsPage.of(page.path(tv)), "$page by its TV path")
            assertEquals(page, SettingsPage.of(page.path), "$page by its phone path")
        }
        // No two pages under one page share a name, or the walk could not tell them apart. It
        // takes a page under either of its parents, so the two trees are counted together.
        val names =
            SettingsPage.entries.flatMap { page ->
                setOf(page.parent, page.tvParent).map { it to page.nameStringResource }
            }
        assertEquals(names.size, names.toSet().size)
    }

    @Test
    fun `the top page's own name is the top page`() {
        // The phone opens Settings with the title of the page as its path.
        assertEquals(SettingsPage.ROOT, SettingsPage.of(listOf(R.string.title_settings)))
        assertEquals(SettingsPage.ROOT, SettingsPage.of(emptyList()))
        // And it ends the walk.
        assertEquals(
            SettingsPage.ROOT,
            SettingsPage.of(listOf(R.string.title_settings, R.string.settings_category_player)),
        )
        assertEquals(
            SettingsPage.PLAYER,
            SettingsPage.of(
                listOf(
                    R.string.settings_category_player,
                    R.string.title_settings,
                    R.string.mpv_options,
                ),
            ),
        )
    }

    @Test
    fun `a name that is no page below is skipped`() {
        // Detail pages is under Interface, not at the top.
        assertEquals(SettingsPage.ROOT, SettingsPage.of(listOf(R.string.ce_settings_detail_pages)))
        assertEquals(
            SettingsPage.PLAYER,
            SettingsPage.of(
                listOf(R.string.settings_category_player, R.string.settings_category_network),
            ),
        )
        assertEquals(
            SettingsPage.MPV,
            SettingsPage.of(
                listOf(R.string.settings_category_player, R.string.users, R.string.mpv_options),
            ),
        )
    }

    @Test
    fun `the Downloads screen opens the Downloads page`() {
        assertEquals(SettingsPage.DOWNLOADS, SettingsPage.of(listOf(R.string.title_download)))
    }
}
