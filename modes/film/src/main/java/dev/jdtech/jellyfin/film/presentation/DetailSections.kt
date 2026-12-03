package dev.jdtech.jellyfin.film.presentation

import dev.jdtech.jellyfin.models.Episode
import dev.jdtech.jellyfin.models.Movie
import dev.jdtech.jellyfin.models.Show
import dev.jdtech.jellyfin.settings.ports.DetailSections

// CE (#332): an item as the detail pages show it, with the parts the settings turn off cleared.
// The switches themselves are DetailSections, read through DetailPageSettings (#969).

fun Movie.shownIn(sections: DetailSections) =
    copy(
        criticRating = criticRating.takeIf { sections.criticRating },
        tagline = tagline.takeIf { sections.tagline },
        studios = if (sections.studios) studios else emptyList(),
        playCount = if (sections.watchHistory) playCount else 0,
        externalLinks = if (sections.externalLinks) externalLinks else emptyList(),
    )

fun Show.shownIn(sections: DetailSections) =
    copy(
        criticRating = criticRating.takeIf { sections.criticRating },
        tagline = tagline.takeIf { sections.tagline },
        studios = if (sections.studios) studios else emptyList(),
        airDays = if (sections.airSchedule) airDays else emptyList(),
        airTime = airTime.takeIf { sections.airSchedule },
        externalLinks = if (sections.externalLinks) externalLinks else emptyList(),
    )

fun Episode.shownIn(sections: DetailSections) =
    copy(
        playCount = if (sections.watchHistory) playCount else 0,
        externalLinks = if (sections.externalLinks) externalLinks else emptyList(),
    )

fun RelatedItemsRequest.shownIn(sections: DetailSections) =
    copy(
        localTrailers = localTrailers && sections.extras,
        specialFeatures = specialFeatures && sections.extras,
        collections = collections && sections.collections,
        similar = similar && sections.similar,
    )
