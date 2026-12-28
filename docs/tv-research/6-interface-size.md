# Interface size on TV: research for ADR 0009

Research for [issue #1449](https://github.com/midasvo/ephyra/issues/1449), done on 2026-12-28. The decision is in [ADR 0009](adr/0009-interface-size.md).

The report: on a 1080p Android TV, Home at the default settings shows one row of about five posters under a hero that takes the top third of the screen. It reads as zoomed in.

## What the app does today

- **The canvas.** A 1080p TV at 320 dpi gives the app 960×540 dp. Google maps 720p to tvdpi, 1080p to xhdpi and 4K to xxxhdpi, so a TV that follows this gets the same 960×540 dp at every resolution ([TV layouts](https://developer.android.com/training/tv/playback/compose/layouts)). Fire TV documents the same numbers ([display and layout](https://developer.amazon.com/docs/fire-tv/display-and-layout.html)). The size of the panel in inches plays no part: the layout takes the same share of the screen on a 32 inch TV as on a 65 inch one. From the same sofa the larger TV only looks less crowded.
- **Fixed dp sizes.** `TvPosterSizes` and `TvHomeSizes` hold the card, hero and row title sizes. Of the 960 dp, the rail takes 80 dp and the safe area 48 dp on each side (`TvSafeArea`). A Medium poster is 150 dp wide, so a Home row shows about five. The library and collection grids have a fixed number of columns (`GridCells.Fixed`, 5 at Medium).
- **The type scale.** `Typography` in `app/tv` runs from 56 sp (`displayLarge`) to 12 sp (`labelSmall`); body text is 18, 16 and 14 sp. The tv-material defaults are smaller: body 16, 14 and 12 sp ([TypeScaleTokens.kt](https://github.com/androidx/androidx/blob/androidx-main/tv/tv-material/src/main/java/androidx/tv/material3/tokens/TypeScaleTokens.kt)).
- **Poster size (#1240, in v2.12.0).** Settings → Interface → Poster size, Small or Medium, default Medium. Small makes a poster 90 dp wide (about eight in a row), gives the grids 7 columns and lowers the Home hero from 200 to 120 dp. The card titles and Home's row titles go one text style down. It changes Home, Favourites and the library and collection grids. The item pages, Search, the settings, the drawer and the rest of the text stay as they are, and between 150 and 90 dp there is no step.

So the device in the report is not the cause. The emulator at 1920×1080 and 320 dpi shows the same Home as the photo:

| Medium, the default | Small (#1240) |
|---|---|
| ![Home at Medium: a two-line hero title over one row of five posters that fills the screen](screenshots/ce-26-home-medium.png) | ![Home at Small: a lower hero, six narrow posters with room to spare, and the first card of the next row](screenshots/ce-27-home-small.png) |

Not checked: the density the TV in the report itself reports (`adb shell wm size` and `adb shell wm density`). Its Home has the same proportions as the emulator's, which is what 320 dpi at 1080p gives.

## What other TV apps do

Read from each project's source on 2026-12-28. "Posters per row" is arithmetic on a 960 dp canvas from the sizes in the code, not a count on a device. The closed apps come from forum posts and are marked as such.

| App | Portrait card, posters per row | Size setting | How |
|---|---|---|---|
| Google's TV design guide | 124 dp in its "5-card layout", 20 dp gaps ([cards](https://developer.android.com/design/ui/tv/guides/components/cards)) | – | Design at 960×540 dp ([layouts](https://developer.android.com/design/ui/tv/guides/styles/layouts)) |
| Ephyra | 150 dp, about 5 (Small: 90 dp, about 8) | Poster size: Small, Medium | dp per size |
| Findroid | 150 dp, about 5; grid fixed at 5 columns | none | hardcoded |
| [Wholphin](https://github.com/damontecres/Wholphin) | about 115 dp, about 6.7; "Compact" preset about 7.7 | per Home row and per library: card height 64 to 236 dp, spacing, columns 1 to 12 | stored dp and column counts |
| [jellyfin-androidtv](https://github.com/jellyfin/jellyfin-androidtv) | 100 dp on Home | library grid only: five sizes, 5 to 15 columns | an enum mapped to a column count |
| [NuvioTV](https://github.com/NuvioMedia/NuvioTV) | about 114 dp, about 8 | poster width, six steps from 104 to 140 dp | stored dp. Apart from the setting it overrides `LocalDensity` and `LocalConfiguration` so the canvas is never narrower than 960 dp |
| [Streamyfin](https://github.com/streamyfin/streamyfin) TV | about 95 dp, about 9 | "Display size": Small, Default, Large, XL, for posters and text together | size tokens times a factor |
| [Moonfin](https://github.com/Moonfin-Client/Moonfin-Core) | about 67 dp | both a UI scale (0.9 to 1.6) and a poster size (five steps) | a fixed 1150-wide canvas scaled to the screen |
| [SmartTube](https://github.com/yuliskov/SmartTube) | 16:9 cards, 4 in a row | both a UI scale (0.4 to 1.4) and a grid scale | writes the density into `DisplayMetrics`; needs a restart |
| Kodi | depends on the skin | skin zoom, −30 to +30 | zoom of the whole GUI |
| Plex | 5 to 6 (user reports) | none found | – |
| Emby | not counted | image size in grids: Small, Medium, Large (Fire TV, a moderator's post) | – |
| Netflix | 3 to 4 titles after the 2025 redesign ([TV Guide](https://www.tvguide.com/news/netflix-new-user-interface/)) | none found | – |

Disney+, Prime Video and YouTube were not checked.

What users ask for:

- jellyfin-androidtv [#3072](https://github.com/jellyfin/jellyfin-androidtv/issues/3072) asks for an adjustable poster size on Home. A maintainer agrees the items there are too big; the sizes are hardcoded.
- Wholphin got its per-row sizes from [#891](https://github.com/damontecres/Wholphin/issues/891). The requests that followed are about what a card size leaves out: fonts, the navigation and the scale as a whole ([#643](https://github.com/damontecres/Wholphin/issues/643), [#1804](https://github.com/damontecres/Wholphin/discussions/1804), [#2168](https://github.com/damontecres/Wholphin/discussions/2168)). In [#1464](https://github.com/damontecres/Wholphin/discussions/1464) a contributor proposed a 50 to 150% scale through `LocalDensity` and later changed the proposal to stepped text, card and spacing sizes. No merged change was found.
- NuvioTV [#35](https://github.com/NuvioMedia/NuvioTV/issues/35) asked for an 80/100/120% scale because the grid was too large on a 4K TV.
- Moonfin [#2907](https://github.com/Moonfin-Client/Moonfin-Core/issues/2907) is the other direction: the text is too small on a TV, and the UI scale enlarges the icons with it.
- SmartTube's scale has open bugs where it reverts while scrolling or after a restart ([#5414](https://github.com/yuliskov/SmartTube/issues/5414), [#5045](https://github.com/yuliskov/SmartTube/issues/5045)).
- Ephyra #1240 asked for smaller posters and text; Poster size answered the posters.

What this says:

- The open-source clients show 6.5 to 9 posters per row by default, and Google's guide about 6. Ephyra and Findroid, at 5, show the fewest.
- A size setting is usual in these clients (7 of the 8 read have one). A card size is the common form, a scale of the whole interface the less common one, and named steps are more common than a slider.
- Where there is only a card size, users go on to ask for the rest. Where one scale moves text and icons together, some ask for a text size of its own.

## A scale of the whole interface: two ways

**Override `LocalDensity` at the root.** Compose lays out in dp and sp through `LocalDensity`, so providing a `Density` with the base density times a factor makes every size under it smaller or larger. Google documents the technique, with this code, for layouts such as carousels and grids ([scalable content](https://developer.android.com/develop/ui/compose/accessibility/scalable-content)). A change needs no restart. NuvioTV ships a density override in a Compose TV app.

**Override the configuration** (`densityDpi` through `attachBaseContext`). It reaches Views, resources and dialogs alike, but it can be applied only once before the resources are read ([ContextThemeWrapper](https://developer.android.com/reference/android/view/ContextThemeWrapper)), so a change means recreating the activity. It also changes what a View measures by density, which a `LocalDensity` override leaves alone. SmartTube does it this way and has the bugs above.

### Tried on the emulator

A throwaway change wrapped the content of `FindroidTheme` in a `LocalDensity` with the base density times a factor from a debug system property. It is not in the tree. On `ce_tv_1080p` (Android TV 14, 1920×1080, 320 dpi), Poster size Medium:

| Factor | Canvas | Home |
|---|---|---|
| 1.0 | 960×540 dp | 5 posters, one row |
| 0.85 | 1129×635 dp | almost 6 posters, the next row's title |
| 0.75 | 1280×720 dp | 6.5 posters, the top of the next row |

| 0.85 | 0.75 |
|---|---|
| ![Home at factor 0.85: the same layout a little smaller, six posters and the title of the next row](screenshots/ce-28-home-density-085.png) | ![Home at factor 0.75: six whole posters with space on the right, and the top of the next row's first card](screenshots/ce-29-home-density-075.png) |

The item page and the settings follow without a change of their own (settings at 0.8: [screenshot](screenshots/ce-30-settings-density-080.png)).

What the trial and the code show has to be handled:

- **The safe area shrinks with the rest.** `TvSafeArea` is 48 and 27 dp, 5% of 960×540. At 0.8 the settings title sits 77 px from the left edge of 1920, which is 4%. Google's quality guideline wants no text or control cut off by overscan ([TV app quality](https://developer.android.com/docs/quality-guidelines/tv-app-quality)), so the safe area has to stay 5% of the screen: its dp divided by the factor.
- **The grids do not gain columns.** `GridCells.Fixed` keeps 5 or 7 columns, so in a library the cards keep their width on screen and only their text gets smaller. The column count has to follow the factor.
- **Dialogs.** A Compose `Dialog` or `Popup` is a window of its own and takes its density from the context again ([CompositionLocals.kt](https://github.com/androidx/androidx/blob/androidx-main/compose/ui/ui/src/commonMain/kotlin/androidx/compose/ui/platform/CompositionLocals.kt)), so the dialogs (`TvPinDialog`, `TvPlaybackProblemDialog`, `TvSortByDialog`, `VersionDialog` and the player's) would stay at 100% unless each provides the scaled density again. Not tried on the emulator.
- **Sizes worked out from the configuration.** `ScreensaverScreen` turns `screenWidthDp` into pixels with `LocalDensity`; under a scaled density that gives fewer pixels than the screen has. It should not be under the scale, or should read the window size in pixels. `HeroImages` already uses `LocalWindowInfo` for the backdrop.
- **The player.** The `PlayerView` in `TvPlayerScreen` is an Android View, which a `LocalDensity` override does not reach. Media3's `SubtitleView` sizes text as a share of the view's height by default ([SubtitleView.java](https://github.com/androidx/media/blob/release/libraries/ui/src/main/java/androidx/media3/ui/SubtitleView.java)), so subtitles keep their size. The Compose overlay (seek bar, buttons, Up Next) would scale. Not tried: playback under a scaled density, and mpv.
- **Text.** The system's font scale has to pass through unchanged. At 0.85 the 14 sp body text is drawn as 11.9 sp was, about tv-material's own `bodySmall` (12 sp); at 0.75 it is 10.5 sp and the 12 sp labels are 9 sp. The CDD gives 0.85 as the lower limit of a system display-size setting ([CDD 16, 7.1.1.3](https://source.android.com/docs/compatibility/16/android-16-cdd)).
- **Images.** Coil asks for the size the layout gives it in pixels, so smaller cards load smaller images. Read from Coil's source, not measured.

Not found: a statement from Google against overriding the density, or a Compose issue that ties it to focus, lazy lists or tv-material. The search was short.
