# ADR 0006: A full subtitle track before "Signs & Songs"

**Status:** Accepted (2026-12-28, #1444). Built in the change after it; "What was checked" says
how far. "Context" describes the player before that change.

## Context

#1444: with anime, the player often starts the "Signs & Songs" subtitle track while the file also
has a full (dialogue) track in the same language. The reporter has English as the preferred
subtitle language and plays with mpv. They ask for a switch to ignore such tracks, and mention
commentary tracks as a second case.

A typical file with two audio languages:

| Track | Language | Title | Flags |
|---|---|---|---|
| Audio 1 | English | | default |
| Audio 2 | Japanese | | |
| Subtitle 1 | English | Signs & Songs | default, sometimes forced |
| Subtitle 2 | English | Full Subtitles | |

Subtitle 1 is made for the English audio: it translates only signs and song lyrics. Whoever
listens to the Japanese audio needs subtitle 2.

What the player does today:

- **A track picked by hand wins.** For a series it is saved per user and found again in the next
  episode by language and title, then by position (`matchSeriesTrack`). For a movie it is kept
  while the player is open. So one pick fixes a series, but every new series starts wrong, and so
  does every movie.
- **Without a pick, the engine chooses.** `EngineDefaults.trackSelector` gives ExoPlayer the
  preferred subtitle language; `MPVPlayer` passes the same language to mpv as `slang`. Shared code
  chooses no subtitle track of its own. It does so for audio since #1215 (`TrackedItem.audioLanguage`,
  a start pick in `TrackPreferences`).
- **Both engines rank the same way**, and neither reads the title. Among the tracks in the
  preferred language: one flagged default first, then a track that is not forced, then the first
  in the file (media3 1.11.2 `DefaultTrackSelector.TextTrackInfo.compareTo`; mpv
  `compare_track` in `player/loadfile.c`, read on mpv's master branch, not on the version our
  libmpv is built from).

So the wrong track starts in two cases: "Signs & Songs" is flagged default (even when it is also
flagged forced, because the default flag is compared first), or no track is flagged and it is the
first in the file. With a forced flag alone ExoPlayer starts the full track. mpv does not when the
audio is in the same language: it then prefers the forced track (`subs-fallback-forced`), which
the emulator showed and the reading had missed.

What the player knows about a track: language, title, and the default and forced flags. Both
engines put them in media3's `Format`. For the tracks a transcode delivers as files that holds
too; a sidecar file and the subtitles of a download have a title but no flags. There is no flag for commentary or for the hearing impaired on either engine
today: media3's Matroska extractor does not read those flags.

## Options

1. **Nothing new: the choice per series.** It exists. It does not help movies, and every new
   series needs a pick first.
2. **A switch "Ignore Signs & Songs subtitles"**, as asked. Simple to explain. But the track must
   not be ignored when it is the only one in the language, so the switch really means "prefer a
   full track", and nobody wants the opposite when they have set a subtitle language. A switch
   that everybody leaves on is a rule, not a setting. It also costs a string in every language.
3. **A rule, always on, no setting.** When a subtitle language is preferred and the file has a
   full track in it, the player starts the full track, never the partial one.
4. **The user's own filters**: a list of words to avoid, as the mpv script
   [mpv-sub-select](https://github.com/CogentRedTester/mpv-sub-select) has (`blacklist`,
   `whitelist`, conditions), or Lua scripts. The most power, and a settings screen few people
   would understand. On ExoPlayer scripts are not possible at all.
5. **Follow the server's default subtitle** (`ItemSource.defaultSubtitleStreamIndex`, from the
   user's subtitle mode on the server). #1215 decided against this for audio: the preferred
   language is an app setting, and a direct stream plays what the engine selects. The server does
   not read titles either, so it picks the same wrong track.

## Decision

Option 3.

1. **The rule.** It applies when a subtitle language is preferred and nothing was picked for the
   item (no saved choice of the series, no pick in this player, subtitles not turned off). Each
   track in the preferred language is one of three kinds:
   - **commentary**: the title has the word "commentary";
   - **partial**: the forced flag, or a title with one of the words "sign", "signs", "song",
     "songs", "forced", "s&s", unless the title also has "full" or "dialogue" (also
     "dialog"): "Full Subtitles + Songs" is a full track. The flag counts whatever the title
     says;
   - **full**: every other track.

   When the language has a full track next to a partial or a commentary one, the player selects
   the full track: one flagged default first, else the first in the file, which is the order of
   both engines. When it has only partial and commentary tracks, it selects the partial one. When
   its tracks are all of one kind the engine chooses, so nothing changes for files without such
   tracks. The player does not look at what the engine started: at the first track list of an
   item the selection can still be the one of the item before it. "Karaoke" is not in the list:
   a full track with karaoke effects is often named after them. A language counts as the
   preferred one also under the macrolanguage media3 reports it with ("hbs-hrv" for Croatian).
2. **Words are matched as whole words, without case.** "Designs" is not "signs". The list is one
   constant with a test, so adding a word is a change of one line.
3. **One place, in `domain`.** `fullSubtitleTrack` in `domain/.../playback/rule/`, in plain
   Kotlin, over language, title, default and forced (`TrackCandidate`). `TrackPreferences` adds
   its track to the selections of an item without a subtitle pick (`TracksChoice.Apply.selections`),
   so it goes in with the first track selection and a saved choice always wins (one that is not
   in the file selects nothing, and the rule then applies). `PlayerViewModel`
   only hands over the candidates, which `mapping` now makes with the flags (its size ceiling,
   R24, leaves no room for more). Both engines get the same result, and so do subtitle files:
   they are tracks in media3's list too.
4. **mpv's file choice uses the same rule.** During a transcode mpv fetches a subtitle file only
   when it is wanted (`MpvSubtitleFiles.defaultSubtitleFile`). Without the rule there it would
   fetch the "Signs & Songs" file first and the full one a moment later.
5. **No setting.** A wrong guess costs one pick by hand, which the series then remembers. If the
   rule turns out wrong for real libraries, a switch can still be added; taking one away is
   harder.

Without a preferred subtitle language nothing changes: a forced track in the audio's language
still shows by itself, which is what "Signs & Songs" is for with the English audio.

## Not in this decision

- **The switch #1444 asks for.** The rule takes its place (decision 5).
- **Commentary without a preferred subtitle language.** A commentary track flagged default
  still starts then, as any default track does: without a preferred language the player has no
  language to look for a better track in, and the engine chooses as before.
- **Subtitles for the hearing impaired (SDH).** Whether a plain track goes before an SDH track is
  a preference, not a rule, and the engines give no flag for it. It stays as the file orders it.
- **"No subtitles when the audio is in my language"** (mpv's `subs-with-matching-audio`). With
  English as the subtitle language and English audio, the full English track shows, as it does
  today for any film. It is a separate wish with its own setting.
- **The user's own word lists or Lua scripts** (option 4).
- **Cast.** The receiver starts its own tracks.
- **Titles in other languages than English.** Release groups write these titles in English. The
  word list can grow when an example shows up.

## Consequences

- No new strings, no Room migration, no change to the saved choice of a series.
- The player now overrides the default flag of a file in one case. A file whose full track is
  named like a partial one ("Songs of the Sea" as a track title) starts on another full track if
  there is one; picking by hand fixes it.
- A series whose saved choice is "English, position 0" keeps starting the track at that position.
  The rule does not touch saved choices.
- A user gets something new, so it is a `feat`, with an entry in `docs/features.yaml` and a line
  in the subtitles guide and the user guide.
- The test server has three movies with a "Signs & Songs" track, a full track and a commentary
  track in English (Signs Default Movie, Signs First Movie, Signs Forced Movie), and
  `docs/track-test-series.md` a step list for them.

## What was checked

On the phone emulator (API 34) with the test server, English as the preferred subtitle language,
the three Signs movies (English audio; "Signs & Songs", "Full Subtitles" and "Commentary" in
English), each started from 0:

| | ExoPlayer before | ExoPlayer after | mpv before | mpv after |
|---|---|---|---|---|
| "Signs & Songs" flagged default | Signs | Full | Signs | Full |
| no flags, "Signs & Songs" first | Signs | Full | Signs | Full |
| "Signs & Songs" flagged forced | Full | Full | Signs | Full |

- Without a preferred subtitle language the default-flagged "Signs & Songs" still starts, on
  both engines.
- As a transcode (a cap of 400 kbps, the subtitles delivered as files): "Full Subtitles" on both
  engines. In those two runs the media session said `PLAYING` with the right title, the surface
  voted 24 Hz, and Back sent one playback stop without a crash.
- Unit tests: `FullSubtitleTrackTest` (the rule and the titles it knows), `TrackPreferencesTest`
  (a pick by hand, subtitles off and a series' saved choice go first), `MpvSubtitleFilesTest`
  (the full file is the one mpv fetches first).

Not checked: a real phone or TV and the TV app on an emulator (it shares this code); a download;
a series (only its unit test); a pick by hand followed by a quality switch on a device; whether
the partial track shows for a moment before the full one on mpv (the screenshots were taken
after 14 seconds); real anime files; and the rest of `docs/mpv-checklist.md` (resume, seeking,
https, a slow link), which this change does not touch.
