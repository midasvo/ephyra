# The TV settings: what works, what does not, and what to build

Research for [#1463](https://github.com/midasvo/ephyra/issues/1463), 2026-12-29, on `main` at #1458.

The settings of the TV app were read in the code and walked through with the remote on the 1080p TV emulator (Android 14, Interface size Normal, the test server). This document says what is there, what works, what does not, and what to build. The two decisions that shape the rest are proposed as [ADR 0010](adr/0010-tv-settings-controls.md) and [ADR 0011](adr/0011-settings-scope.md).

A finding marked **seen** was seen on the emulator. One marked **code** was read in the code and not reproduced. Nothing here was checked on a real TV.

## Summary

The settings look good and are safe to use: one layout for every page, focus that comes back where it was, and tests for the rows of every page. That base is worth keeping.

The problems are of another kind. The settings are the phone's list of settings with the phone-only rows left out. Nobody decided what a TV needs. Seven things follow from that:

1. **Things a TV user needs are missing**: a quality limit, the app language, a way to the screensaver settings, a preview of the subtitle style.
2. **Things a TV user does not need are in the way**: timeouts in milliseconds and the image cache are on the first page, next to Player.
3. **The Player page is one list of 29 rows.**
4. **The right half of the screen is mostly wasted.** It repeats the text of the focused row, or is empty.
5. **A number is hard to set**, and some are shown in milliseconds.
6. **Every setting is for the whole device.** A TV is the one device the whole household shares, and the app has profiles with a PIN, yet a child's profile can change the subtitle language for everyone, and can remove the server.
7. **You cannot change a setting where you notice you need it**, which is in the player.

The plan at the end is in three steps: repair (small fixes), rebuild (the pages and the controls), and rethink (profiles, the player, a preview).

## What is there

Settings is the last item of the drawer. It opens a page without the drawer.

| Page | Rows on TV | What is on it |
|---|---|---|
| Settings (top) | 11 in 9 panels | Language, Interface, Player, Users, Ask who is watching, Profile PIN, Servers, Network, Cache, Permissions (Android 16 and later), About |
| Language | 2 | Preferred audio language, preferred subtitle language |
| Interface | 10 | Interface size, Poster size, Theme music, Home rows, Max days in Next Up, Use episode images, Watch Next, Favorites, Hide spoilers, Detail pages |
| Detail pages | 11 | A switch per part of an item page, and External ratings |
| Player | 29 | Subtitle style, backend, Dolby Vision, refresh rate, mpv options, seeking (4), remote buttons (5), media segments (8), trickplay, next episode (2), still watching (4) |
| Subtitle style | 7 | Colours, edge, font, size, override |
| mpv options | 3 | Hardware decoding, video output, audio output |
| Network | 3 | Three timeouts |
| Cache | 5 | Image cache, its size, image size, Home cache, Clear cache |

Screens of their own: Home rows, External ratings, Profile PIN, Users, Servers, About (with the device profile, the playback log and the licences), and the screensaver settings, which only Android's own settings open.

The pages are built by the view models in `settings` and shared with the phone (`SettingsTree`). `TvSettingsLayout` draws them all: the rows on the left half, and on the right half the options, the number steps or the description of the focused row.

![The top page](screenshots/ce-31-settings-top.png)

## What works

- **One layout.** Every page looks and behaves the same. Upstream had a grid on the first page and a different list below it.
- **Focus.** It comes back to the row you left, after a page, a dialog or a screen (ADR 0003), and Left from the options returns to the row they belong to (#419). This is the part of TV settings that is usually broken, and here it is right and tested.
- **The options open on the chosen one** (#1453), and a change is saved at once. There is no Save button to forget.
- **The row shows its value.** You can read a page without opening anything.
- **Remote buttons** (#1216). Pressing the button you want to use is the right way to pick one, and the dialog handles a button that is taken.
- **Seek steps are a list of sensible values** on TV, where the phone has a number in milliseconds (#127). This is the model for every number, see below.
- **Rows the server cannot do are hidden** (`ServerFeature`), not shown and broken.
- **Tests.** `SettingsPagesTest`, `SettingsTreeVariantTest` and `TvSettingsLayoutTest` check the rows of each page per app and the focus. Few apps have this.
- **About.** The device profile and the playback log on the TV itself are what a bug report needs.

## What does not work

### A. Missing on TV

**A1. No quality limit (code).** "Wi-Fi quality" and "Mobile data quality" are phone only, because `PreferenceIntSelect` has no TV row. The TV player has no quality button either (`TvPlayerScreen` has speed, audio and subtitles). So a TV always asks for the original. A TV on weak Wi-Fi, or at a holiday home on a slow line to the server, cannot be helped. The stored value is read (`ResolvePlayback.maxBitrateSetting`); there is only no way to set it.

**A2. No app language (seen).** The Language page has the row on the phone. On TV `PreferenceAppLanguage` passes the filter (it supports both apps by default) and `TvSettingsLayout` has no branch for it, so nothing is drawn. What is left is a gap above the first group. The page is called Language and cannot change the language.

![The Language page: no app language, and a gap where its group is](screenshots/ce-32-settings-language.png)

**A3. The screensaver settings cannot be reached from the app (code).** `ScreensaverSettingsActivity` is opened by Android's screensaver settings only. Some Google TV devices hide that page, or show only their own screensaver (not checked here). Source, interval and clock are then out of reach.

**A4. No preview of the subtitle style (seen).** The phone has a preview (#308). On TV the colours are words in a list, and to see the result you leave the settings, start a video with subtitles, and come back. From Home on the test server (ten libraries in the drawer) that is 21 key presses to change one colour, and then the same again for the next try.

![Subtitle style: colours as words, no preview](screenshots/ce-37-settings-subtitle-style.png)

**A5. Nothing in the player.** Quality, subtitle size, what to do with an intro: you find out you want them changed while you watch. The only way is to stop, go to the settings and start again.

### B. In the way

**B1. The first page is a list of equals that are not equal (seen).** Network (three timeouts) and Cache have the same weight as Player. Each category is a panel of its own with space around it, so at Normal seven rows fit and Cache and About are below the edge. A list of ten words should fit on a TV screen.

**B2. The Player page has 29 rows (seen).** The remote buttons are 9 presses down, Still watching 25. There is no way to jump. The groups are good, they are only all on one page.

**B3. Expert settings look like ordinary ones.** "Player backend: ExoPlayer" has no description. "mpv options" opens hwdec, vo and ao. These are for when something is wrong, and nothing says so.

**B4. The language list has 184 languages in alphabetical order (seen).** Abkhazian, Afar, Afrikaans. Dutch is 43 presses down, English 45. It opens on the chosen one, which helps the second time only.

### C. The right half

**C1. It repeats the row (seen).** For a switch, the pane shows the name and the description that are also on the row. That is the same text twice, the second time larger.

![The same text on the row and in the pane](screenshots/ce-33-settings-switch-pane.png)

**C2. Or it is empty (seen).** On the top page nothing has a description, so half the screen is black on the page you see most. The same for "mpv options" and every other row without a description.

![A row without a description: an empty half](screenshots/ce-34-settings-empty-pane.png)

**C3. Two styles in one pane (seen).** The options of a select are on a `Surface` with a `headlineMedium` title at x=1028. A number or a description has a `headlineSmall` title at x=987 in another colour. Moving down a page, the title in the pane jumps.

**C4. When focus is in the pane, the row is not marked (seen).** The row that the options belong to looks like every other row. Only the title in the pane says where you are.

### D. Numbers

**D1. Milliseconds (seen).** "Skip to next episode threshold: 5000 ms", with buttons "+1 s" and "−10 s" under it. The three timeouts are the same: "30000 ms". The row above it says "5 s" and another "90 min".

![A value in milliseconds with steps in seconds](screenshots/ce-35-settings-number-ms.png)

**D2. Four buttons, in the order +1, −1, +10, −10.** The order has a reason (OK lands on +1, which is never off), and it is still an odd thing to look at. The image cache goes from 100 to 500 MB in 40 presses.

**D3. No upper limit while you step (code).** `stepValue` only stops at 0. Three settings are clamped when saved (`IntPreferenceBounds`); the others take any number.

**D4. A switch and a zero for the same thing (seen).** "Still watching prompt" has a switch, and the number under it says "Set to 0 to disable".

### E. Rows that are off

**E1. A row that is off can be focused, does nothing, and does not say why (seen).** With "Still watching prompt" off, the three rows under it are grey, take focus with a grey ring, and OK does nothing. Which switch turns them on is for the user to guess. Here the switch is the row above. For "Credits" on Detail pages it is "Cast and crew", which is also near. That is luck.

![A row that is off: focus, no action, no reason](screenshots/ce-36-settings-disabled-row.png)

### F. Words

- **Phone words on TV (seen).** "Favorites navigation tab: show the Favorites tab in the navigation bar". The TV has a drawer and no tabs. "Press and hold one to reveal it" is right only if a long press of OK does that on TV; not checked.
- **Words of the code.** "Seek back increment", "Skip to next episode threshold", "Player backend", "Trickplay".
- **The line above the title is always "Settings" (seen).** On Subtitle style it should be "Player", or the whole path. It is fixed text in `SettingsSubScreen`.
- **A group and its first row with the same name**: "Still watching prompt", "Trickplay".

### G. One device, more people

**G1. Every setting is for the device (code).** `AppPreferences` is one file. Only the Home rows, the PIN and "Hide server management" are kept per user. So the preferred audio and subtitle language, the subtitle style, "Hide spoilers", autoplay and the intro action are shared by everyone who uses the TV. A parent who wants the original audio with subtitles and a child who wants the dubbed track cannot both have it.

**G2. A profile with a PIN does not protect the settings (code).** The PIN keeps others out of a profile. It does not keep a child's profile out of Settings: Servers and Users are open to every profile, with the buttons that remove a server or a user from the device.

### H. Under the surface

- **H1. `Preference` is not sealed**, so the `when` in `TvSettingsLayout` is not exhaustive. A2 is what that costs: a row with no branch is silently not drawn. The settings guide already lists this as a pitfall.
- **H2. A player setting shown on TV has to be read by the TV player** (#1353). Nothing checks it. Each new shared switch can be a switch that does nothing on TV.
- **H3. Five header styles.** `TvSettingsLayout` has a small parent line and a `headlineLarge` title. Home rows has `displayMedium` with a `headlineMedium` summary. External ratings, About and the PIN screen each have their own.
- **H4. A list of options is built in three places** (the phone's card and two TV cards). Also in the settings guide.
- **H5. Old comments.** `SettingsScreen` and `SettingsSubScreen` still describe `nestedPreferenceGroups`, which #969 removed.
- **H6. Only the first row of a group may have an icon (seen)**, and then every row is indented for it. Subtitle style shows one palette icon and six empty slots.
- **H7. A scrolled list is cut in the middle of a row under the title (seen)**, with nothing that says there is more above or below.

Seen once and not looked into: OK pressed half a second after Back did nothing. `dropUnlessResumed` drops a press during a page change. That is on purpose, and it may feel like a missed press on a slow box.

## Other ways to look at it

**The person on the sofa.** They open the settings a few times a year, for one of four reasons: the subtitles are too small or the wrong language, the video stutters or looks wrong, the app is too big or too small, or someone else should not see their things. None of these is a category in the app. The first is spread over Language and Player › Subtitle style. The second is Player backend, Dolby Vision, refresh rate and mpv options, with no word about which to try. A page that starts from the problem ("The picture stutters", "No sound", "Wrong colours") and changes the right setting would help more than any reordering.

**The household.** See G. A TV app that has profiles should let a profile have its own taste.

**The person who installs it.** The owner sets up the box once: the server, the backend, the refresh rate. After that those settings should be hard to change by accident and easy to find when something breaks. They are device settings and belong together, apart from taste.

**The remote.** Five keys and Back. Typing is slow, so a number field is wrong and a list of values is right. Left and Right are free on a row and could change a value in place. A long list needs a way to jump.

**From three metres.** The summary line is `bodySmall`, the smallest text in the app, and it is where the value is. At Compact it is drawn as 9 sp was. The value deserves to be at least as easy to read as the name.

**The code.** `settings` knows every setting and the TV app draws what it is given. That is a good shape. What is missing is a statement, per setting, of who it is for (device or profile) and how hard it is (everyday or expert). The first is data on the row; the second, as ADR 0010 was accepted, is where the row is: expert settings get pages of their own under Device.

**Compared with others.** No other app was run for this research; this is from what is known of them, and should be checked before it decides anything. The official Jellyfin Android TV client keeps its user settings on the server, so they follow the user. Kodi gives each setting a level (Basic to Expert) and hides what is above the chosen level. Wholphin's settings were not looked at in #121 either (2-wholphin.md). A preview of the subtitle style in the settings, a player panel that saves a default, and settings by problem are not things these apps are known for. That is where Ephyra can do more than catch up.

## What to build

### Step 1: repair (small, each its own pull request)

1. A quality limit on TV: a select with the rungs of `VideoQualities` (A1).
2. The app language on TV, as a select from the app's languages; on Android 12 and older, leave the row out (A2).
3. A row that opens the screensaver settings, in a group "Android TV" on the Interface page with Watch Next (A3).
4. Seconds, not milliseconds, for every value shown (D1), and no "0 to disable" where there is a switch (D4).
5. Seal `Preference`, so a row without a TV branch does not compile (H1).
6. A row that is off says which switch turns it on, in the pane: "Turn on Still watching prompt first" (E1).
7. The TV words: Favorites, the parent line, the doubled group names (F). New strings are `ce_` keys in all languages.
8. One header for every settings screen (H3), the icon slot (H6), the old comments (H5).
9. A test that fails when a player setting is shown on TV and `TvPlayerScreen` does not read it (H2).

### Step 2: rebuild (ADR 0010)

1. **The first page**: one panel, in this order: Audio and subtitles, Playback, Look, Profile (PIN, Ask who is watching), Device (Users, Servers, and the expert settings), About. Each row has a line with what is set: "Dutch audio · English subtitles · Yellow, large".
2. **Player is split** into Playback (next episode, still watching, seeking, skipping), Remote (the buttons, OK pauses) and, under Device, Video and audio output (backend, Dolby Vision, refresh rate, mpv). No page has more than about ten rows.
3. **Numbers become lists of values** on TV, as the seek steps already are: timeouts 10, 30, 60, 120 s; the cache 100, 250, 500 MB, 1 GB; Next Up 7, 14, 30, 90 days, no limit. The four step buttons go.
4. **Left and Right change a short select in place** (up to about five options): Interface size, Poster size, the seek steps, the intro action. OK still opens the list. Long lists keep the pane.
5. **The language list** starts with the languages of the device, the app and the server's libraries, then the rest, and a letter jump on the side as the library has.
6. **The pane always has something useful**, and never the row's own text: see step 3.

### Step 3: rethink

1. **A preview in the pane.** Subtitle style: a still with a subtitle line in the chosen style, changing as focus moves over the options, before OK. Interface size and Poster size: a small Home in that size. Seek step: the bar with the jump drawn on it. On the first page: who is signed in, on which server, and the app version.
2. **Settings per profile** ([ADR 0011](adr/0011-settings-scope.md)). Each setting is a device setting or a profile setting. Taste (languages, subtitle style, spoilers, autoplay, skipping, Home, detail pages) is per profile, with the device's value as the start. The Device page can be locked with the owner's PIN, which also covers Users and Servers.
3. **A panel in the player.** A gear in the controls (and a remote button that can be assigned to it) opens the few settings that matter while watching: quality, subtitle size and position, the audio and subtitle language, what to do with intros. A change works at once on what plays. "Keep for next time" saves it as the profile's value.
4. **Settings by problem.** A page "Something is wrong with playback" with four or five plain cases. Each says what it will change, changes it, and offers to play a test clip. The backend, hwdec and the rest stay reachable under Device for who knows them. #1174 is the kind of report this is for.
5. **Later, and only as research**: setting up from a phone (a QR code to a page the TV serves on the home network, for the MDBList key and other typing), and keeping the profile settings on the server so they follow the user to another device. Both need a decision on their own; neither is needed for the rest.

## What this means for the phone and tablet

Nothing has to change there now. Four things carry over when they are built, because they are in `settings`, which both apps share:

- The sealed `Preference` (step 1) makes the phone's `when` exhaustive too.
- Seconds for milliseconds, and the bounds, are in the shared rows.
- Device or profile (ADR 0011) is the same question on a family tablet.
- The split of Player would shorten the phone's Player page, which is longer than the TV's.

## How it was tested

- `ce_tv_1080p` (Android 14, API 34), the TV debug build of `main` at #1458, signed in to the test server, Interface size Normal.
- Keys through `scripts/tv-dpad.sh`, a screenshot after each step.
- Not seen: Permissions (the row needs Android 16), Home rows, External ratings and the PIN screen (read in the code only), mpv options, Network and Cache (read in the code; they use the same rows as the pages that were seen).
- Not checked on a real TV. Text size from the sofa, and how the pages feel on a slow box, need one.
