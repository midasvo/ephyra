# Server administration

Status: the first slice of [#1379](https://github.com/midasvo/ephyra/issues/1379), on phone and tablet. The TV app has none of it. Users, devices, deleting media, the task list and the activity log are not built.

## Start here

- An administrator has a Server row at the top of Settings, and a menu with Refresh metadata on the page of a movie, show, season or episode. Nobody else sees either, nor does an administrator who turned on Hide server management.
- The view models are in the module `admin`: `ServerRowViewModel`, `ServerPageViewModel`, `ItemMetadataViewModel`. The screens are in `app/phone/.../presentation/admin/`.
- They call `MediaServer.administration`, four small ports (`SystemStatusPort`, `ServerStreamsPort`, `LibraryScanPort`, `ItemMetadataPort`). `JellyfinAdministration` implements them.
- What the user may do is `UserPermissions`, kept by `AccountPermissions` for the account in use. Whether the app offers the management at all is `ServerManagement`: an administrator who has not hidden it. A new way in to it asks `ServerManagement`, not the permission.
- **Never restart the shared test server.** Jellyfin lets any caller on the local network restart it, administrator or not. The restart is tested with `FakeMediaServer` only.
- Test fast: `./gradlew :admin:testDebugUnitTest`.

## What it does

`AccountPermissionsRefresher` asks the server for the user's permissions each time the app comes to the foreground, when the account changes, and when a server that did not answer is back. `AccountPermissions` holds the answer with the account it is for, so another user or server starts without any. A failed request takes nothing away. `refresh` returns what the server said, and no permission at all when a switch came in between.

The Server row shows what plays and whether a restart is needed. It is hidden while the server is away, and a summary is shown only for the account it was read for. A profile's PIN does not guard the row, nor Refresh metadata.

**Hide server management** is a switch in Settings, below Users and Profile lock. It takes the Server row and the item menu away, and closes a Server page that is open in another window, for one user of one server on this device (`ServerManagementSettings`, stored by `AppPreferences.hideServerManagement`). Only an administrator sees the switch. It stays there when it is on, because it is the way back, and it asks for no PIN. The permissions are still read then, or the switch would be gone too. TV does not have it, as it has no server management.

The Server page asks for the PIN or pattern of a profile that has one, on every visit, also when the profile is unlocked (`ProfileLockCheckViewModel` in `setup`). The page's own view model is created after that, so nothing is fetched before.

The page looks at the server every 5 seconds, and every 2 seconds during a scan or a restart. It does so only while it is on screen (`repeatOnLifecycle` around `ServerPageViewModel.poll`). The free space and the counts are read once, and the counts again after a scan.

- **Streams.** A client signed in to the server is a stream when it plays something. A stream is direct play, remuxing (another container, the same video and audio) or transcoding. The server's reasons for a transcode are codes; `StreamTexts.kt` has words for the common ones and shows the code of any other.
- **Stop and message.** Stop asks first, and the question names what plays, who plays it and where. A stream's id is that of the device, so a confirm looks at the server once more and stops nothing when the device plays another item or has another user by then. A message is not sent when another user is signed in on the device by then, or nobody, also when nothing plays there any more (`ServerStreamsPort.userOf`). When the same user only stopped playing, it goes out. Stop works for a client that takes remote control, a message for one that says it can show it. Otherwise the button is off. For someone else's stream the user also needs the server's permission to control other users' devices, which an administrator does not have by itself; without it the sheet says so. The Ephyra app itself shows no messages yet.
- **Scan.** The server's `RefreshLibrary` task gives the progress. A scan that is over before the page sees it stops waiting after three looks.
- **Restart.** The page asks again whether the user is an administrator, because the server might not. The question and the restart go to one server, taken once (`MediaServer.at`), so a switch in between cannot restart another. The restart is over once the server was away and answers again, or after a minute. Only a look that began after the server took the request counts as "away", and one is enough: a single dropped look on a bad network can end the wait too early. A restart request that got no answer, or a 502 to 504 of a proxy, may have reached the server, so the page waits as after an accepted one. After five minutes the next failed look is an error; that is measured on a clock, because with the host off each look lasts until its connection times out.
- **Refresh metadata** has the server look for what is missing. It replaces nothing.

A 403 is `ServerException.NotAllowed`. The page then reads the permissions again: it closes with a message if the user is no administrator any more, and shows an error if they still are.

## Where the code is

| Path | What |
|---|---|
| [`admin/.../admin/presentation/`](../../admin/src/main/java/dev/jdtech/jellyfin/admin/presentation/) | The three view models with their state, actions and events, and the strings of the area |
| [`app/phone/.../presentation/admin/`](../../app/phone/src/main/java/dev/jdtech/jellyfin/presentation/admin/) | `ServerRow.kt`, `ServerPageScreen.kt`, `StreamSheet.kt`, `StreamTexts.kt`, `ItemAdministration.kt` (the item page's menu) |
| [`domain/.../server/port/ServerAdministration.kt`](../../domain/src/main/kotlin/dev/jdtech/jellyfin/domain/server/port/ServerAdministration.kt) | The four ports together; `NoServerAdministration` for a server type without them |
| [`JellyfinAdministration.kt`](../../server/jellyfin/src/main/java/dev/jdtech/jellyfin/server/jellyfin/JellyfinAdministration.kt), [`AdministrationMappers.kt`](../../server/jellyfin/src/main/java/dev/jdtech/jellyfin/server/jellyfin/mappers/AdministrationMappers.kt) | The Jellyfin side |
| [`AccountPermissions.kt`](../../application/src/main/kotlin/dev/jdtech/jellyfin/application/server/service/AccountPermissions.kt), [`AccountPermissionsRefresher.kt`](../../core/src/main/java/dev/jdtech/jellyfin/core/session/AccountPermissionsRefresher.kt) | What the user may do, and when it is asked |
| [`ServerManagement.kt`](../../application/src/main/kotlin/dev/jdtech/jellyfin/application/server/service/ServerManagement.kt) | Whether the app offers the management: the permission and the switch together |

## Rules

- **R21**: a port has at most fifteen members. A new part (users, devices) is a port of its own under `ServerAdministration`.
- **R1, R2, R11**: no SDK type and no `Jellyfin*` name outside `server/jellyfin`.
- **Words**: what plays is a stream, where it plays is a device. "Session" is only the server's word for both.

## How to test it

`AdministrationContract` runs against `FakeMediaServer` and against the Jellyfin adapter. The adapter replays recordings. Those of a stop, a message and the restart are written by hand, because a live run skips the streams and the restart. The list of streams, also used for who is on a device, is a real answer of Jellyfin 12.4.0 to a scripted client that transcoded Long Movie, with its ids replaced. `FakeMediaServer` answers the status, the counts, a restart and a user's own streams to anyone, as Jellyfin does. Record the others twice: as the `contract` user for the refusals, and as an administrator (`EPHYRA_TEST_USER`, `EPHYRA_TEST_PASSWORD`) for the rest.

On an emulator, use an administrator of your own: `python3 tools/test-server/user.py add <name> --admin`. Never sign in to the app as `admin`. Play something as another user in a browser to have a stream to look at. Look at the restart dialog and cancel it.

## Before a PR

```bash
./gradlew ktfmtCheck
./gradlew :admin:testDebugUnitTest :testing:test :server:jellyfin:testDebugUnitTest --tests '*Administration*'
./gradlew :app:phone:compileLibreDebugKotlin :app:phone:compileProprietaryDebugKotlin :app:tv:compileLibreDebugKotlin
```

## Pitfalls

- **Not every failure is a `ServerException`.** The adapter passes a dropped connection or an unreadable answer on as the SDK's own exception. A view model that catches only `ServerException` crashes on it.
- **Free space in Docker.** Every mount is a device of its own there, also when they are folders of one disk. The mapper counts disks of the same size and (within a thousandth of it) the same free space once. Two real disks that are equally large and equally full look the same in the server's answer, whose device id is only the mount point, so they also count as one. Windows drives have a letter as their id and count apart, also when two letters are one network share.
- **"Update available" may never show.** Recent Jellyfin servers always answer that there is none.
- **A stopped stream stays for a moment.** The server passes the request on to the client, and the stream ends when that client reports it. The sheet says "Stopping…" until then, for three looks at most.
