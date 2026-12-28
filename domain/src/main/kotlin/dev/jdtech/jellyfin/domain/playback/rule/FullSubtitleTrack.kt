package dev.jdtech.jellyfin.domain.playback.rule

/**
 * CE (#1444, ADR 0006): what a subtitle track holds, as far as its flags and its title say. The
 * engines rank the tracks of a language by their flags and their order only, so a "Signs & Songs"
 * track that is the file's default, or its first, started before the full track.
 */
internal enum class SubtitleContent {
    /** Everything that is said. */
    FULL,

    /** Only what the audio of the same language leaves out: signs, song lyrics, foreign lines. */
    PARTIAL,

    /** A commentary on the film. */
    COMMENTARY,
}

/** The words in a title that say a track is partial. One line per word to add (ADR 0006). */
private val PARTIAL_WORDS = setOf("sign", "signs", "song", "songs", "forced")

/** The words that say a track is full after all: "Full Subtitles + Songs". */
private val FULL_WORDS = setOf("full", "dialogue", "dialogues", "dialog", "dialogs")

private val COMMENTARY_WORDS = setOf("commentary", "commentaries")

/** "S&S", the short form of "Signs & Songs", as a word of its own. */
private val SIGNS_AND_SONGS = Regex("""(?<![\p{L}\p{N}])s\s*&\s*s(?![\p{L}\p{N}])""")

private val NOT_A_WORD = Regex("""[^\p{L}\p{N}]+""")

/** Whole words, without case: "Designs" is not "signs". */
internal fun subtitleContent(track: TrackCandidate): SubtitleContent {
    val title = track.title?.lowercase().orEmpty()
    val words = title.split(NOT_A_WORD).toSet()
    return when {
        words.any { it in COMMENTARY_WORDS } -> SubtitleContent.COMMENTARY
        track.forced -> SubtitleContent.PARTIAL
        words.any { it in FULL_WORDS } -> SubtitleContent.FULL
        words.any { it in PARTIAL_WORDS } || SIGNS_AND_SONGS.containsMatchIn(title) ->
            SubtitleContent.PARTIAL
        else -> SubtitleContent.FULL
    }
}

/**
 * The languages a code names: its language and, when it has one, the language after it ("hrv" of
 * "hbs-hrv"). media3 reports some languages under their macrolanguage (Croatian as "hbs-hrv",
 * Bokmål as "no-nob", Indonesian as "ms-ind"), while the setting and mpv's files have the plain
 * code. A region or a script ("pt-BR", "zh-Hant") is not three letters and names no language.
 */
private fun languagesOf(code: String?): Set<String> {
    val tags = code?.trim()?.split('-', '_').orEmpty()
    val extended = tags.getOrNull(1)?.takeIf { it.length == 3 && it.all(Char::isLetter) }
    return setOfNotNull(normalizeLanguage(tags.firstOrNull()), normalizeLanguage(extended))
}

/**
 * CE (#1444, ADR 0006): the subtitle track of [candidates] to start with [preferredLanguage] as the
 * preferred subtitle language, when the engine's own choice could be a lesser one: the full track
 * when the language also has a partial or a commentary track, or the partial one when it has
 * nothing else but commentary. Within a kind, the track flagged default, else the first: the order
 * of both engines.
 *
 * Null leaves the choice to the engine: without a preferred language, without a track in it, or
 * when its tracks are all of one kind.
 */
fun fullSubtitleTrack(candidates: List<TrackCandidate>, preferredLanguage: String?): Int? {
    val languages =
        languagesOf(preferredLanguage).ifEmpty {
            return null
        }
    val byContent =
        candidates.indices
            .filter { index -> languagesOf(candidates[index].language).any { it in languages } }
            .groupBy { subtitleContent(candidates[it]) }
    if (byContent.size < 2) return null
    val best = byContent[SubtitleContent.FULL] ?: byContent.getValue(SubtitleContent.PARTIAL)
    return best.firstOrNull { candidates[it].default } ?: best.first()
}
