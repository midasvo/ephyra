# ADR 0009: One interface size for the TV app, through the density

**Status:** Accepted (2026-12-28, in #1449), built in #1451

## Context

On a 1080p TV the TV app looks zoomed in: Home shows one row of about five posters under a hero that takes a third of the screen. The research is in [6-interface-size.md](../6-interface-size.md). In short:

- Every TV that follows Android's density rules gives the app 960×540 dp, so the cause is the app's own sizes: a 150 dp poster, a 200 dp hero, and a type scale one step above tv-material's.
- Other open-source TV clients show 6.5 to 9 posters per row by default and Google's design guide about 6. Ephyra and Findroid show 5.
- "Poster size" (#1240) has a Small that shows about eight. It changes the cards with their titles, and Home's hero and row titles. The rest of the text, the item pages, Search, the settings and the drawer stay the same, and there is nothing between 150 and 90 dp. Clients with only a card size get asked for the rest next.
- A `LocalDensity` override at the root, tried on the 1080p emulator, makes every screen smaller in one step without a change per screen.

## Decision

1. **The TV app gets an "Interface size" setting** on the Interface page, TV only (`supportedDeviceTypes`; the phone follows the system's display size). It has named steps, each a factor on the density:

   | Step | Factor | Home row at Medium posters |
   |---|---|---|
   | Large | 1.0 | 5 posters (the app until now) |
   | Normal | 0.85 | almost 6 |
   | Compact | 0.75 | 6.5, and the next row in view |

2. **Normal becomes the default**, also for existing installs. That brings Home in line with Google's guide and the other clients. 0.85 is also the lowest display size the CDD allows a system setting, and at that factor body text is about the size of tv-material's own. Who liked it as it was picks Large. The release notes say so.

3. **It is a `LocalDensity` override, in one place.** The TV app's `MainActivity` provides `Density(base.density × factor, base.fontScale)` around `NavigationRoot`, next to `LocalPosterSize`, with the value from `InterfaceSettings` through `MainState`. The factor is always applied to the density of the context, never to an already scaled one. A change shows at once.

4. **What does not scale:**
   - the safe area: `TvSafeArea` stays 5% of the screen, so its dp are divided by the factor;
   - the video and the subtitles: the `PlayerView` is a View and is not reached, and subtitles keep their own size setting;
   - the system's font scale, which is passed through;
   - the screensaver, which is a composition of its own and stays outside the override.

5. **What has to follow the factor:**
   - the columns of the library and collection grids (`TvPosterSizes.gridColumns`), or a library shows the same cards with smaller text;
   - every `Dialog` and `Popup`: a window takes the density from the context again, so one wrapper provides the scaled one, and the TV dialogs use it.

6. **Poster size stays** and works on top of it: the interface size is how large everything is, the poster size how many titles there are. Compact with Small posters is allowed.

## Rejected

- **Small posters as the TV default.** It fixes Home and the grids, and leaves the item pages, the settings and all text outside the cards and row titles large. From 150 to 90 dp is also a large step to give everyone.
- **More sizes per component** (a third poster size, a second type scale, sizes per row as in Wholphin). Each screen would be tuned by hand for each size, and every new screen again. Wholphin's own proposal went this way and has not landed.
- **Overriding the configuration** (`densityDpi` in `attachBaseContext`). It needs the activity recreated on a change, reaches the player's Views, and is where SmartTube's open bugs are.
- **A slider.** Three steps can each be looked at on the emulator before a release; a free factor cannot. Other clients mostly use named steps too.
- **Leaving it.** Poster size exists, but it is off by default and few will find it; the default is what the report is about.

## Consequences

- One new setting with its strings in 48 languages, a `Preference` on the TV Interface page, a value on `InterfaceSettings` and `MainState`.
- Every existing TV install looks smaller after the update. That is the point, and the owner agreed to it in #1449.
- At Compact the smallest labels (12 sp) are drawn as 9 sp was. If that reads badly from the sofa, Compact gets a floor for the smallest text styles, or goes.
- A screen that works out pixels from `LocalConfiguration` is wrong under the override; it has to use the window size. `InterfaceScaleSourceTest` checks this, and that every dialog goes through the wrapper.
- To verify when building, on `ce_tv_1080p` and `ce_tv_4k` at each step: Home, a library, an item page, the settings, each dialog, the player overlay with subtitles on both backends (`docs/mpv-checklist.md`), and text against the edge of the safe area. On a real TV: whether Normal reads well from viewing distance.
- Not known: the density the TV in the report reports. If a TV reports an unusual one, a later step could first normalise the canvas to 960 dp wide, as NuvioTV does; that is not part of this decision.
