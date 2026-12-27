# ADR 0005: Any playback speed, next to the presets

**Status:** Accepted (2026-12-27, #1386). Built in the same change; "What was checked" says how far.

## Context

The player offers seven speeds: 0.5x, 0.75x, 1x, 1.25x, 1.5x, 1.75x and 2x. #1386 asks for the
values in between (0.9x, 1.1x), ideally with a slider next to the presets, as Cloudstream has it:
the speed on top, a slider between a minus and a plus button, and a row of presets.

What was there:

- The list was written out twice: in the phone's `SpeedSelectionDialogFragment` and in
  `TvPlayerScreen`. Both labels had a decimal point in every language.
- `PlayerViewModel.selectSpeed` takes any `Float`, and both engines play any speed in the range
  below. The "Up next" countdown and the sleep timer already count with the speed that plays, and
  so does the TV's "Ends at".
- The speed belongs to one player: it stays for the next episode and is 1x again in a new player.
- A speed between the presets would have been shown wrong: the phone marked nothing, the TV
  marked 0.5x.
- **A bug on mpv.** mpv keeps its speed for the next file and reports no change, but `MPVPlayer`
  set its own copy back to 1x at every item. After 1.5x and Next, the film ran at 1.5x while the
  player said 1x, so a pick of 1x was dropped as "no change", and letting go of the 2x hold gesture
  went to 1x. It could happen with a preset too.

Findroid has an open pull request for this
([jarnedemeulemeester/findroid#895](https://github.com/jarnedemeulemeester/findroid/pull/895)): a
"Custom" row in the list opens a second dialog with a logarithmic slider from 0.25x to 4x and a
"Set" button.

## Options

1. **More presets** (0.9x, 1.1x, …). The smallest change, and the same list on phone and TV. The
   list gets long, and somebody always misses a value.
2. **Findroid's second dialog.** Two dialogs for one value, and the speed is heard only after
   "Set". It is not merged there, so taking it saves no conflict later.
3. **One dialog with the slider, the step buttons and the presets.** What the issue asks for.

## Decision

Option 3, in seven parts.

1. **One rule for the speeds, in `domain`.** `PlaybackSpeeds` (`domain.playback.rule`) has the
   presets, the range, the step, the neighbours of a speed and its label. Phone and TV both use
   it. It counts in hundredths, so 0.95 plus a step is exactly 1x and marks the preset.
2. **0.25x to 3x, in steps of 0.05.** The step holds every preset and the 0.9x and 1.1x of the
   issue; a finer one is hard to hear and hard to hit on a slider. The scale is linear: the label
   says the value, and the buttons do the fine work. mpv's audio filter is silent below 0.25x by
   default, which sets the lower end; above 3x is skimming, which the seek bar does better.
3. **The phone keeps its Material dialog, with Compose inside.** Same title, motion and place as
   the sleep timer's. A preset is still one tap that also closes the dialog; the slider and the
   buttons leave it open, to tune by ear.
4. **The slider applies its speed when it is let go**, the buttons on each press. ExoPlayer drains
   its audio pipeline for every change of speed, and a drag would ask for dozens.
5. **TV gets the step buttons above a row of presets, and no slider.** A remote cannot drag. Focus
   starts on the preset that plays, or the closest one, so picking a preset takes as many presses
   as before and the step buttons are one press up. The presets in a list, as in the other TV
   dialogs, filled the height of the screen and put the buttons three presses away. A speed set
   with the buttons is kept with Back; Down from them goes to the closest preset.
6. **`MPVPlayer` no longer resets its speed per file.** It follows mpv, which keeps it. It also
   compares a request with the speed it last asked for, since mpv reports a change a moment later:
   plus and then minus left the film at the plus.
7. **The hold gesture never slows down.** It still plays at 2x, but at a speed above 2x it leaves
   the speed as it is.

The labels follow the language now: 1.25x is "1,25x" in Dutch.

## Not in this decision

- **Remembering the speed**, for the app or per series. It is a separate wish with its own
  questions (a film at the 1.5x of yesterday's lecture surprises), so the speed still starts at 1x.
- **The speed of the hold gesture** stays 2x, with no setting for it.
- **Cast** has no speed control today and gets none here.

## Consequences

- Two new strings, the names of the step buttons for a screen reader, in all languages.
- `PlayerViewModel` does not change, so its size ceiling (R24) is not touched.
- With audio passthrough, ExoPlayer cannot change the speed of the sound it hands on. That is so
  for the presets today and stays so.
- The next change to the speeds is one file and its test.
- The view model's `playbackSpeed` is a copy that only `selectSpeed` writes, and the dialogs open
  on it. That was so before; a new way to change the speed has to go through `selectSpeed`.
- The label uses the language's own digits where it has them (Persian, Bengali), with a Latin "x".

## What was checked

On emulators, with the test server:

- **Phone (API 34), ExoPlayer and mpv:** the step buttons, the slider and the presets. The speed
  stays after Next, Previous and a quality switch, and 1x picked after Next plays at 1x. On mpv,
  22.2 s of film played in 20.05 s at 1.1x. `docs/mpv-checklist.md` passes on both: start, seek,
  media session, refresh-rate vote, back out, resume, next and previous, segments, autoplay and
  the end, and the quality switch. The report is on the pull request.
- **TV (1080p), ExoPlayer and mpv:** the focus, the step buttons, a preset, Back, and "Ends at".
  The seven presets still fit the row at a font scale of 1.3.
- `MpvPlayerSpeedTest` fails without the fixes in `MPVPlayer`.

Not checked: a real phone or TV, the sound by ear, a phone in portrait, a tablet, a language other
than English on the screen, the hold gesture above 2x on a device (only its rule, `whileHeld`,
has a unit test), and the checklist's https and slow-link items, which this change does not touch.
