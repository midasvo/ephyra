# ADR 0011: A setting belongs to the device or to the profile

**Status:** Proposed (2026-12-29, in #1463)

## Context

The app has profiles: the users of a server on one device, each with an optional PIN (#299). The settings do not follow them. `AppPreferences` is one `SharedPreferences` file for the device. Three things are kept per user already, each in its own way: the Home rows, the profile lock, and "Hide server management" (a preference key per account).

On a TV this shows more than on a phone, since a TV is shared (see [7-settings.md](../7-settings.md), G):

- The preferred audio and subtitle language, the subtitle style, "Hide spoilers", autoplay and what to do with an intro are the same for everyone.
- A profile with a PIN is protected from others. The settings are not protected from it: every profile can open Servers and Users and remove one.

## Decision

1. **Every setting has a scope: device or profile.** It is a property of the row in `settings`, and a rule checks that each row has one.

   | Scope | What | Examples |
   |---|---|---|
   | Device | How this device plays and connects, and who is on it | Backend, Dolby Vision, refresh rate, mpv options, network, cache, interface size, remote buttons, Watch Next, screensaver, Users, Servers, Ask who is watching |
   | Profile | Taste | Audio and subtitle language, subtitle style, hide spoilers, autoplay, up next, still watching, seek steps, segment actions, quality, Home rows, detail pages, poster size, theme music |

2. **A profile setting is stored per account** (`AccountKey(serverId, userId)`), behind the settings ports the view models already use. A profile that has not changed a setting reads the device's value, so nothing changes for an install with one user, and a new profile starts as the device is now.

3. **The first page shows the two apart**: the profile's pages under the profile's name, the device's under "Device".

4. **The Device page can be locked.** One device PIN, set by whoever sets up the TV. When it is set, the Device page and Servers ask for it, and on Users so do the actions that change who is on the device (add a user, remove a user, switch server). Picking a profile on Users never asks for it: that is how people change who is watching. Profile settings are never behind it either. Without a device PIN everything is open, as now.

5. **Both apps follow the scope.** The storage and the ports are shared. The phone shows the same rows in its own pages; the device lock is offered on TV first.

## Consequences

- The settings ports (`PlayerSettings`, `InterfaceSettings`, `MediaSegmentSettings`, …) read through the account in use. They are read live in some places and once in others; each read has to follow a profile switch. `ActiveServerHolder` already says when the account changes.
- No migration of values: the stored device values stay and become the start for every profile. Removing a user from the device removes their settings.
- A setting changed in the player and kept "for next time" (7-settings.md, step 3) is a profile setting.
- The device PIN is a second secret next to the profile PIN. It uses the same hasher and store (`ProfileLock`). The profile PIN's "forgot it" answer does not work for it: that one removes the user in the user list, which the device PIN locks. So the device PIN's prompt has its own way out, "Forgot the PIN", which asks for the server password of the account that set it and then clears the PIN. An account without a password cannot set a device PIN.
- The settings stay out of backups (`sharedpref` is excluded, #731). Wherever the profile values are kept, that stays true.
- Tests: a contract test that two accounts do not read each other's profile settings, and that a device setting is the same for both.

## Alternatives

- **Everything per profile.** Simple to explain. Wrong for the backend or the refresh rate: they are facts about the box, and a guest profile would play badly until someone sets them again.
- **Keep everything per device, and add a "kids" switch.** It solves the lock and not the taste, and a second kind of profile is more to explain than a scope.
- **Keep the profile settings on the server** (Jellyfin's display preferences, as the official TV client does). They would follow the user to another device, which is attractive. It ties the settings to one server type and to being online, and Ephyra's other servers would need the same. Not now; decision 2 puts the values behind a port, so a server store can come later without changing the pages.
- **Lock the whole settings behind the profile PIN.** It does not help: the child's profile has its own PIN, or none.
