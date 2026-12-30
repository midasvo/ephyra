# Android TV research

Research into turning `app/tv` into a first-class Android TV client, with [Wholphin](https://github.com/damontecres/Wholphin) as the reference. Tracked in [issue #121](https://github.com/midasvo/ephyra/issues/121).

**Status:** done. #121 and its 19 follow-up issues (#124–#142) are closed. Files 0 to 3 describe the TV app as it was on 2026-11-02, before that work; for what it does now, see the [README](../../README.md#android-tv) and the code. The ADRs in [`adr/`](adr) are still in force; 0010 and 0011 are proposed and not yet accepted.

| Document | Contents |
|---|---|
| [0-plan.md](0-plan.md) | The plan: goal, ground rules, phases, acceptance criteria |
| [1-inventory.md](1-inventory.md) | Phase 1: every TV screen, the player, bugs found in the code, phone vs TV feature matrix |
| [1-walkthrough.md](1-walkthrough.md) | Phase 1: the TV build on an Android TV emulator with the remote, 14 findings with screenshots |
| [2-wholphin.md](2-wholphin.md) | Phase 2: Wholphin on the same emulator plus its source, the full feature matrix, screenshots |
| [3-gaps.md](3-gaps.md) | Phase 3: every gap with impact, size and location, and the order to build them in |
| [4-decisions.md](4-decisions.md) | Phase 4: eight architecture decisions as ADRs in [`adr/`](adr) (accepted) |
| [5-roadmap.md](5-roadmap.md) | Phase 5: 19 follow-up issues (#124–#142) in build order |
| [6-interface-size.md](6-interface-size.md) | Later research (#1449): why the TV app looks zoomed in, what other TV clients do, and a density scale tried on the emulator. Behind [ADR 0009](adr/0009-interface-size.md), which is built in #1451 |
| [7-settings.md](7-settings.md) | Later research (#1463): the TV settings walked through with the remote and read in the code, what works and what does not, and a plan in three steps. Behind [ADR 0010](adr/0010-tv-settings-controls.md), which is accepted and being built, and the proposed [ADR 0011](adr/0011-settings-scope.md) |

## Test setup

- Android TV emulator, image `system-images;android-34;android-tv;x86` (Android 14, 32-bit like the Xiaomi box), 1080p, 2 GB RAM.
- The TV debug build (`./gradlew :app:tv:assembleLibreDebug`, the `x86` APK) and Wholphin v1.0.9.
- Driven only with D-pad, OK and Back key events (`adb shell input keyevent`).
- The final check on the Xiaomi box (speed, memory, Dolby Vision) was not run as part of this research; #121 was closed without it.
