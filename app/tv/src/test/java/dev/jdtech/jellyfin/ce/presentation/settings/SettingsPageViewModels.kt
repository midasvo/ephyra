package dev.jdtech.jellyfin.ce.presentation.settings

import android.content.Context
import dev.jdtech.jellyfin.application.server.service.AccountPermissions
import dev.jdtech.jellyfin.domain.server.port.ActiveServer
import dev.jdtech.jellyfin.domain.server.port.ActiveServerHolder
import dev.jdtech.jellyfin.settings.domain.AppCaches
import dev.jdtech.jellyfin.settings.presentation.enums.AppVariant
import dev.jdtech.jellyfin.settings.presentation.settings.AudioSubtitlesSettingsViewModel
import dev.jdtech.jellyfin.settings.presentation.settings.CacheSettingsViewModel
import dev.jdtech.jellyfin.settings.presentation.settings.CastBuild
import dev.jdtech.jellyfin.settings.presentation.settings.DetailPagesSettingsViewModel
import dev.jdtech.jellyfin.settings.presentation.settings.DeviceSettingsViewModel
import dev.jdtech.jellyfin.settings.presentation.settings.DownloadSettingsViewModel
import dev.jdtech.jellyfin.settings.presentation.settings.InterfaceSettingsViewModel
import dev.jdtech.jellyfin.settings.presentation.settings.LanguageSettingsViewModel
import dev.jdtech.jellyfin.settings.presentation.settings.LookSettingsViewModel
import dev.jdtech.jellyfin.settings.presentation.settings.MediaSegmentsSettingsViewModel
import dev.jdtech.jellyfin.settings.presentation.settings.MpvSettingsViewModel
import dev.jdtech.jellyfin.settings.presentation.settings.NetworkSettingsViewModel
import dev.jdtech.jellyfin.settings.presentation.settings.OutputSettingsViewModel
import dev.jdtech.jellyfin.settings.presentation.settings.PermissionsSettingsViewModel
import dev.jdtech.jellyfin.settings.presentation.settings.PlaybackSettingsViewModel
import dev.jdtech.jellyfin.settings.presentation.settings.PlayerSettingsViewModel
import dev.jdtech.jellyfin.settings.presentation.settings.ProfileSettingsViewModel
import dev.jdtech.jellyfin.settings.presentation.settings.RemoteSettingsViewModel
import dev.jdtech.jellyfin.settings.presentation.settings.SettingsPage
import dev.jdtech.jellyfin.settings.presentation.settings.SettingsPageViewModel
import dev.jdtech.jellyfin.settings.presentation.settings.SettingsTree
import dev.jdtech.jellyfin.settings.presentation.settings.SettingsViewModel
import dev.jdtech.jellyfin.settings.presentation.settings.SubtitleStyleSettingsViewModel
import dev.jdtech.jellyfin.testing.FakeMediaServer
import kotlinx.coroutines.Dispatchers

/** The top page, for an account whose [permissions] the server has given if they were refreshed. */
internal fun topPage(
    tree: SettingsTree,
    active: ActiveServerHolder = ActiveServerHolder(ActiveServer.NONE),
    permissions: AccountPermissions = AccountPermissions(FakeMediaServer(), active),
) = SettingsViewModel(tree, permissions, active)

/**
 * The pages with the rows about the player (#1463): the Player page on the phone, and on TV the
 * pages those rows are laid out over.
 */
internal fun playerPages(variant: AppVariant): List<SettingsPage> =
    if (variant == AppVariant.TV) {
        listOf(
            SettingsPage.AUDIO_SUBTITLES,
            SettingsPage.PLAYBACK,
            SettingsPage.MEDIA_SEGMENTS,
            SettingsPage.REMOTE,
            SettingsPage.OUTPUT,
        )
    } else {
        listOf(SettingsPage.PLAYER)
    }

/**
 * The pages that have the rows of [page] in [variant] (#1463): the page itself on the phone, and on
 * TV the pages its rows are laid out over.
 */
internal fun pagesWithRowsOf(page: SettingsPage, variant: AppVariant): List<SettingsPage> =
    if (variant != AppVariant.TV) {
        listOf(page)
    } else {
        when (page) {
            SettingsPage.LANGUAGE -> listOf(SettingsPage.AUDIO_SUBTITLES, SettingsPage.DEVICE)
            SettingsPage.INTERFACE -> listOf(SettingsPage.LOOK, SettingsPage.DEVICE)
            SettingsPage.PLAYER -> playerPages(variant)
            else -> listOf(page)
        }
    }

/** The view model the settings screens pick for [path], as `settingsPageViewModel` does there. */
internal fun settingsPageViewModel(
    context: Context,
    tree: SettingsTree,
    path: List<Int>,
    castBuild: CastBuild = CastBuild.None,
    appCaches: AppCaches = AppCaches.None,
): SettingsPageViewModel =
    when (SettingsPage.of(path)) {
        SettingsPage.ROOT -> topPage(tree)
        SettingsPage.LANGUAGE -> LanguageSettingsViewModel(tree)
        SettingsPage.INTERFACE -> InterfaceSettingsViewModel(context, tree)
        SettingsPage.DETAIL_PAGES -> DetailPagesSettingsViewModel(tree)
        SettingsPage.PLAYER -> PlayerSettingsViewModel(context, tree, castBuild)
        SettingsPage.AUDIO_SUBTITLES -> AudioSubtitlesSettingsViewModel(context, tree, castBuild)
        SettingsPage.LOOK -> LookSettingsViewModel(context, tree)
        SettingsPage.PROFILE -> ProfileSettingsViewModel(tree)
        SettingsPage.PLAYBACK -> PlaybackSettingsViewModel(context, tree, castBuild)
        SettingsPage.MEDIA_SEGMENTS -> MediaSegmentsSettingsViewModel(context, tree, castBuild)
        SettingsPage.REMOTE -> RemoteSettingsViewModel(context, tree, castBuild)
        SettingsPage.DEVICE -> DeviceSettingsViewModel(context, tree)
        SettingsPage.OUTPUT -> OutputSettingsViewModel(context, tree, castBuild)
        SettingsPage.SUBTITLE_STYLE -> SubtitleStyleSettingsViewModel(tree)
        SettingsPage.MPV -> MpvSettingsViewModel(tree)
        SettingsPage.DOWNLOADS -> DownloadSettingsViewModel(context, tree, Dispatchers.Unconfined)
        SettingsPage.NETWORK -> NetworkSettingsViewModel(tree)
        SettingsPage.CACHE -> CacheSettingsViewModel(tree, appCaches)
        SettingsPage.PERMISSIONS -> PermissionsSettingsViewModel(tree)
    }
