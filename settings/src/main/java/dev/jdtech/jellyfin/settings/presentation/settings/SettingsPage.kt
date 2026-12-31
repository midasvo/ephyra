package dev.jdtech.jellyfin.settings.presentation.settings

import androidx.annotation.StringRes
import dev.jdtech.jellyfin.settings.R
import dev.jdtech.jellyfin.settings.presentation.enums.AppVariant

/**
 * The settings pages that are lists of preferences (#969), each with its own view model. A page is
 * named by the string of its row on the page above it, and a route holds the path of those names
 * from the top ([path]); [of] finds the page again.
 */
enum class SettingsPage(
    @param:StringRes val nameStringResource: Int,
    /** The page above this one on the phone. */
    val parent: SettingsPage?,
    /**
     * CE (#1463, TV ADR 0010): the page above this one on TV, where the pages are laid out for the
     * remote. The same as on the phone unless it says otherwise.
     */
    val tvParent: SettingsPage? = parent,
) {
    ROOT(R.string.title_settings, null),
    /** TV only: the languages of audio and subtitles, and how subtitles look. */
    AUDIO_SUBTITLES(R.string.ce_settings_audio_subtitles, ROOT),
    /** TV only: what happens while and after something plays. */
    PLAYBACK(R.string.ce_settings_playback, ROOT),
    /** TV only: what the player does with an intro, the credits and the other segments. */
    MEDIA_SEGMENTS(R.string.media_segments, PLAYBACK),
    /** TV only: seeking, and what the buttons of the remote do in the player. */
    REMOTE(R.string.ce_settings_remote, ROOT),
    /** TV only: sizes, Home and what the pages show. */
    LOOK(R.string.settings_category_appearance, ROOT),
    /** TV only: who is watching, and the lock on this profile. */
    PROFILE(R.string.ce_settings_profile, ROOT),
    /** TV only: how this device plays and connects. The settings for when something is wrong. */
    DEVICE(R.string.settings_category_device, ROOT),
    /** TV only: the player backend and what it sends to the screen. */
    OUTPUT(R.string.ce_settings_output, DEVICE),
    /** Phone only: on TV its rows are on [AUDIO_SUBTITLES] and [DEVICE]. */
    LANGUAGE(R.string.settings_category_language, ROOT),
    /** Phone only: on TV its rows are on [LOOK] and [DEVICE]. */
    INTERFACE(R.string.settings_category_interface, ROOT),
    DETAIL_PAGES(R.string.ce_settings_detail_pages, INTERFACE, tvParent = LOOK),
    /** Phone only: on TV its rows are on [PLAYBACK], [MEDIA_SEGMENTS], [REMOTE] and [OUTPUT]. */
    PLAYER(R.string.settings_category_player, ROOT),
    /** TV only: the phone opens its own subtitle style screen instead. */
    SUBTITLE_STYLE(R.string.subtitle_style, AUDIO_SUBTITLES),
    MPV(R.string.mpv_options, PLAYER, tvParent = OUTPUT),
    DOWNLOADS(R.string.title_download, ROOT),
    NETWORK(R.string.settings_category_network, ROOT, tvParent = DEVICE),
    CACHE(R.string.settings_category_cache, ROOT, tvParent = DEVICE),
    PERMISSIONS(R.string.settings_category_permissions, ROOT, tvParent = DEVICE);

    /** The page above this one in [variant]'s tree. */
    fun parent(variant: AppVariant): SettingsPage? =
        if (variant == AppVariant.TV) tvParent else parent

    /** The names from the top page down to this one in [variant]'s tree, as a route holds them. */
    fun path(variant: AppVariant): List<Int> =
        parent(variant)?.let { it.path(variant) + nameStringResource } ?: emptyList()

    /**
     * The page [variant] shows for this one. The TV has no Language, Interface or Player page: a
     * path that still leads there, such as one in a back stack saved before the TV got its own
     * pages, opens the page that took most of its rows.
     */
    fun shownOn(variant: AppVariant): SettingsPage =
        if (variant != AppVariant.TV) {
            this
        } else {
            when (this) {
                LANGUAGE -> AUDIO_SUBTITLES
                INTERFACE -> LOOK
                PLAYER -> PLAYBACK
                else -> this
            }
        }

    /** [path] on the phone. */
    val path: List<Int>
        get() = path(AppVariant.PHONE)

    companion object {
        /**
         * The page at [indexes]: from the top, each name opens the page below it with that name; a
         * name that is no such page is skipped, and the top page's own name ends the walk. A path
         * of either app's tree is found: no two pages under one page share a name.
         */
        fun of(indexes: List<Int>): SettingsPage {
            var page = ROOT
            for (index in indexes) {
                if (index == R.string.title_settings) break
                entries
                    .find {
                        (it.parent == page || it.tvParent == page) && it.nameStringResource == index
                    }
                    ?.let { page = it }
            }
            return page
        }
    }
}
