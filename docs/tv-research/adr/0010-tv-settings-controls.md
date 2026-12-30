# ADR 0010: The TV settings are laid out for the remote, with their own pages and controls

**Status:** Accepted (2026-12-30, in #1463), with one change to the proposal: point 2. Being built in steps; the numbers as lists are in.

## Context

The TV settings are the phone's pages with the phone-only rows filtered out (`SettingsTree`, ADR 0008), drawn by one layout (`TvSettingsLayout`). The research is in [7-settings.md](../7-settings.md). In short:

- The first page gives Network and Cache the same weight as Player and does not fit on the screen. The Player page has 29 rows.
- A number is set with four step buttons, and some are shown in milliseconds. The seek steps are the exception: on TV they are a list of values (#127), and that works.
- The right half of the screen repeats the text of the focused row, or is empty.
- A row whose `Preference` type has no branch in the TV layout is not drawn, and nothing says so. The app language is missing on TV for that reason.

The filter decides whether a row is on TV. It does not decide where it is, or how it is changed. Those two are decided here.

## Decision

1. **The TV app has its own page tree.** `settings` keeps the rows: a row is defined once, with its preference, its text and its rules. Which page a row is on is given per app. The TV's pages are: Audio and subtitles, Playback, Remote, Look, Profile, Device (with Video and audio output, Network and Cache under it), About. No page has more than about ten rows; a page that grows past that is split.

2. **Expert settings are under Device on TV**, on pages of their own, and a page does not mix them with everyday ones. There is no level per row and no "expert mode" switch: where a row is says what it is. (The proposal had a level on every row; that was one more thing to explain for little gain.)

3. **A number is a list of values on TV.** A row that is a free number on the phone names its values for TV (as `playerTvSeekBackInc` does). The step buttons and the number pane go. A value is shown in the unit a person uses: seconds or minutes, never milliseconds.

4. **Left and Right change a short select in place.** Up to five options: the row shows the value between two arrows, and Left and Right step through them. OK opens the list, as now. A longer list, and a list that needs a description per option, stays in the pane.

5. **The pane shows what the row cannot.** In this order: a preview of the focused option, where there is one to draw (subtitle style, interface size, poster size); else the options; else why the row is off and what turns it on; else a description that is longer than the two lines on the row. It never repeats text that is whole on the row. On the first page it shows who is signed in, the server and the version.

6. **`Preference` is sealed**, and both apps' layouts have a branch for every type or the build fails.

## Consequences

- The phone's pages do not change. `SettingsPage` and the walk from a route's `indexes` get a tree per app; the phone's is the one there is now.
- `SettingsPagesTest` and `SettingsTreeVariantTest` check the TV's tree next to the phone's. A row on no TV page, and not marked phone only, fails a test.
- Left and Right on a row are now used. Right no longer moves to the pane from a short select; OK does. From a row with a long list, Right still does. `TvSettingsLayoutTest` covers both.
- The lists of values need no new strings: each value is worded as its row words it ("30 s", "Off", "3 episodes"). A stored value that is not in the list is shown as it is and stays until the user picks another.
- The preview for the subtitle style has to draw what both player backends draw. It uses the same style values the players read; `docs/mpv-checklist.md` gets a line to compare the preview with the player.

## Alternatives

- **Reorder the shared pages for both apps.** Less code, and the phone's Player page is long too. Not chosen as the first step: the phone has room, touch and a keyboard, and the two apps would again be held to one shape. The phone can take the TV's split later.
- **A search field in the settings.** It answers "where is it" on a phone. On a TV it means typing with the remote, which is the thing to avoid. Pages of ten rows need no search.
- **Keep the number steps and fix the units.** Cheaper. It leaves 40 presses for a cache size, and a field with no upper limit.
- **A slider for numbers.** Fine for a size in percent, wrong for timeouts and counts, and one more control to keep right with focus. A list covers every case.
