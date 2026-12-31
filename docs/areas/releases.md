# Releases, stores and upstream sync

Status: betas and releases are published by workflows, and a release tag also builds the Google Play bundles and uploads them (#1058). Ephyra's own F-Droid repository follows each release by itself (#1191); the merge request for F-Droid's catalogue is done by hand after each release.

## Start here

- The version is `EphyraVersion` in `buildSrc/src/main/kotlin/EphyraVersion.kt`: `NAME`, `CODE` and `TV_CODE`. Only a release PR changes them; the build fails when the three disagree.
- `.github/workflows/beta.yml` publishes a beta once a day when `main` changed the apps, and at once with `gh workflow run beta.yml`; a merge by itself publishes nothing ([ADR 0007](../architecture/adr/0007-pre-release-channels.md)). A tag `vX.Y.Z` publishes a release through `.github/workflows/release.yml`, and starts `.github/workflows/play.yml`, which builds the Play bundles and uploads them to Google Play. When `release.yml` succeeds, `.github/workflows/pages.yml` deploys the site again with the new APKs in Ephyra's own F-Droid repository (see "Ephyra's F-Droid repository"). Nothing else publishes: the F-Droid catalogue is a step a person or the `release` skill takes afterwards.
- The procedures are the skills, not this guide: `.claude/skills/release/SKILL.md`, `.claude/skills/fdroid-update/SKILL.md` and `.claude/skills/upstream-sync/SKILL.md`. Read the one you need before you change anything here; this guide says how the parts fit.
- The [Amazon Appstore plan](../amazon-appstore.md) covers Fire device targeting and signing. The [submission kit](../amazon-appstore-submission.md) has the draft listing, assets and checks for a manual submission.
- A beta is another app (`nl.midasvo.findroid.ce.staging`, "Ephyra Beta") that installs next to the stable one. It is the `staging` build type, minified like the release.
- Test without releasing: `./gradlew :app:phone:assembleLibreStaging` builds what a beta builds, and `bash .claude/skills/release/scripts/next-version.sh` prints the next version. See "How to test it".

## The chain

```mermaid
flowchart TD
    PR[Pull request: Build, Format, Docs checks] -->|merge commit| MAIN[main]
    MAIN -->|once a day, or a run by hand| SKIP{apps changed since the last beta or release?}
    SKIP -->|yes, or asked by hand| BETA[beta.yml: staging APKs, prerelease v next version -beta.run]
    SKIP -->|no| NOBETA[no beta today]
    MAIN --> RPR[Release PR release/vX.Y.Z: version, changelog, store changelogs, feature lists]
    RPR -->|merge| RC[tag vX.Y.Z-rc.n: release.yml publishes a prerelease that installs over stable]
    RC -->|update tested, or a patch release without a candidate| TAG[tag vX.Y.Z on the same commit]
    TAG --> REL[release.yml: 12 signed APKs and 3 R8 mappings]
    TAG --> NOTES[gh release create: the changelog section as notes]
    REL --> GH[GitHub release]
    NOTES --> GH
    GH --> FD[F-Droid catalogue: fdroid-update skill points the merge request at the tag]
    REL -->|workflow_run, on success| PAGES[pages.yml: site plus Ephyra's F-Droid repository with the latest two releases]
    TAG --> PLAY[play.yml: 2 bundles signed with the upload key, fastlane android upload to Google Play]
```

### From main to a beta

`beta.yml` runs on a schedule (03:00 UTC) and on `workflow_dispatch`. A merge to `main` starts nothing: until ADR 0007 every merge published a beta, 24 of them on one day, and three markers in the merge commit were needed to hold one back.

**The daily run** publishes when `.github/scripts/beta-changed.sh` finds a change to the apps between the commit and its base. The base is the nearest beta or stable release in the history of `main`, so the day after a release brings no beta of the same code. These paths do not count, because no APK contains them: `docs/**`, `site/**`, `devsite/**`, `**/*.md`, `images/**`, `fastlane/**`, `src/libre/fastlane/**`, `.claude/**`, `.agents/**`, `.github/**`, `LICENSE` and the test source sets of every module. The first part is the list `build.yaml` skips its build for. When nothing changed, `prepare` says so in the run's summary and the other jobs are skipped.

**By hand.** `gh workflow run beta.yml` publishes `main` now, whatever changed: after a series of fixes, or when a reporter is waiting. 

**A test build** is one change that is not in `main` yet: `gh workflow run beta.yml -f pr=<number>` builds an open PR merged into its base, and `gh workflow run beta.yml --ref <branch>` builds a branch as it is. The second runs the branch's own copy of `beta.yml`, so a branch from before ADR 0007 still publishes its build as a beta: rebase it first, or use `-f pr`. It is the same app and installs over the beta, but it is no beta: its title starts with "Test build" and its tag is `v<next version>-pr<number>.<run>` (`-test.<run>` for a branch), so the Obtainium filters for betas (`^Beta`, `-beta\.\d+-`) pass it by. The newest three are kept (`KEEP_TEST_BUILDS`), counted apart from the betas. A test build with a Room migration that `main` does not have yet leaves data that a later beta without it cannot open; its notes say so. A PR from a fork is refused, because the build jobs see the keystore. So is a PR that is closed or has conflicts.

What a beta run does: `prepare` runs `next-version.sh` on the commit and computes the tag `v<next version>-beta.<run number>`: v2.12.1-beta.N after the 2.12.0 release, v2.13.0-beta.N once a `feat` is merged (ADR 0007). A commit with nothing since the last release has no next version, and the run stops there. `build` assembles three apps in parallel (`:app:phone:assembleLibreStaging`, `:app:phone:assembleProprietaryStaging`, `:app:tv:assembleLibreStaging`) with `BETA_BUILD` set to the run number and `BETA_VERSION` to the beta's name. `notes` writes "New since vX.Y.Z" from the merged PRs with `.github/scripts/beta-changelog.sh`. `publish` creates a prerelease with the APKs and the R8 mappings, then deletes all but the newest seven betas and their tags (`KEEP_BETAS`), about a week of them. One beta runs at a time (the `beta-release` concurrency group).

### From main to a release

The `release` skill has every step. In short:

1. Start from `origin/main` with green checks, and run the skill's smoke test on the newest beta (step 1b).
2. Pick the version (below) and let the maintainer confirm it.
3. Open the release PR from a branch `release/v<version>`: the three literals in `EphyraVersion.kt`, the new section in [`CHANGELOG.md`](../../CHANGELOG.md), the store changelogs `fastlane/metadata/android/en-US/changelogs/<CODE>.txt` and `<TV_CODE>.txt`, and the feature lists (`docs/features.yaml`, the README, the site).
4. Merge it with a merge commit.
5. For a minor or major release, tag the merge commit `v<version>-rc.1` first: `release.yml` publishes it as a prerelease of the real app, and the skill's step 3b installs it over the last release to see what the update does to a login, a download and the settings. A fix gets `rc.2`.
6. Tag the commit of the last candidate (for a patch release without one: the merge commit) `v<version>` and push the tag. Create the GitHub release at once, with the changelog section as its notes.
7. `release.yml` starts on the tag (the patterns are `v[0-9]+.[0-9]+.[0-9]+` and the same with `-rc.[0-9]+`, matched against the whole tag, so a beta tag never starts it). It first checks that the tag names the `NAME` of its commit. It builds `:app:phone:assembleLibreRelease`, `:app:phone:assembleProprietaryRelease` and `:app:tv:assembleLibreRelease`, appends the "Which APK?" text to the notes and attaches the files, with a checksum file and a provenance attestation for the APKs (#977).
8. `play.yml` starts on a release tag, never on a candidate's. It builds `:app:phone:bundleProprietaryRelease` and `:app:tv:bundleLibreRelease` with the upload key, keeps them and their R8 mappings as the `play-bundles` artifact, and uploads them with `fastlane android upload` to the track, release status and TV choice in the repository variables `PLAY_TRACK`, `PLAY_RELEASE_STATUS` and `PLAY_TV`. It is a workflow of its own so that a Play failure never holds up the release; without the Play secrets it skips what it can't do and says so in its summary ([`play-store.md`](../play-store.md), "In CI").
9. Run the `fdroid-update` skill, then report.

## The version

[`EphyraVersion.kt`](../../buildSrc/src/main/kotlin/EphyraVersion.kt) holds three literals that change together:

| Constant | Value | Used for |
|---|---|---|
| `NAME` | `X.Y.Z`, with Y and Z below 100 | `versionName`, the tag `v<NAME>` |
| `CODE` | `X * 1_000_000 + Y * 10_000 + Z * 100` | the phone's `versionCode` |
| `TV_CODE` | `CODE + 1` | the TV app's `versionCode` in the `release` build type |
| `rcCode(n)` | `CODE - 100 + 2n`, for n from 1 to 49 | the phone's `versionCode` of release candidate n; the TV app's is one more |

2.9.0 is `2090000` and `2090001`. The object's `init` block checks both numbers against `NAME`, so a wrong literal stops every Gradle build. `CODE` is a literal and not computed because F-Droid's update check reads it from the file with a regex. The TV code sits one above the phone code because phone and TV share one application ID ([TV ADR 0005](../tv-research/adr/0005-application-id.md)): Play needs a unique code per upload. Upstream's `Versions.APP_NAME` and `Versions.APP_CODE` are not used.

A release candidate (`vX.Y.Z-rc.<n>`, ADR 0007) is the `release` build type with `RC_BUILD` set to n: the same app and key, named `X.Y.Z-rc.<n>`, with codes that sort above the last release and below its own. For 2.13.0 (`2130000`), `rc.1` is `2129902` on a phone and `2129903` on a TV; the steps of 100 per patch leave that room. Without `RC_BUILD` the release build is what it was, byte for byte, which F-Droid's rebuild depends on.

A beta has its own numbers: `versionCode` is `1_000_000 + <run number>` for phone and TV alike, and `versionName` is `<next version>-beta.<run number>`, the tag without its `v`, where the next version is the one the release steps would pick at that commit (below). The run number names the commit after the beta and its tag are deleted: `gh run list --repo midasvo/ephyra --workflow beta.yml --json number,headSha --jq '.[] | select(.number == <run>)'`. The codes are lower than the stable codes, which does not matter: the beta is another application ID.

**The next version** follows from the conventional commits since the last `vX.Y.Z` tag (X of 2 or more), merge commits left out. `.claude/skills/release/scripts/next-version.sh` applies it and prints the reason on stderr:

| Commits since the last release | Next version |
|---|---|
| a `type!:` subject or `BREAKING CHANGE` in a body | major |
| a `feat` | minor |
| anything else | patch |
| none | an error: nothing to release |

The script cannot see what a commit means for users, so the maintainer has the last word: a `fix` that resets a setting is breaking, a `feat` that only touches CI is a patch. This is why `feat` is only for something a user gets (`AGENTS.md`).

Tags below `v2` are Findroid's, and `v1.2.0-ce.N` are the old Findroid CE releases. Never reuse or move them.

## Flavours, build types and channels

`app/phone` has the flavours `libre` (the default, no Google code) and `proprietary` (with Google Cast). `app/tv` has only `libre`. Both apps have the build types `debug`, `release` and `staging`; `staging` starts as a copy of `release` (`initWith`), so it is minified and signed the same way.

| Build type | Application ID | App name | Version name |
|---|---|---|---|
| `debug` | `nl.midasvo.findroid.ce.debug` | Ephyra Debug | `NAME` |
| `staging` | `nl.midasvo.findroid.ce.staging` | Ephyra Beta | `<next version>-beta.<run>` in the Beta workflow, `-pr<number>.<run>` or `-test.<run>` for a test build; `<NAME>-staging` when built without `BETA_BUILD`, and `<NAME>-beta.<n>` with `BETA_BUILD` alone |
| `release` | `nl.midasvo.findroid.ce` | Ephyra | `NAME` |

The flavours change neither the application ID nor the key, so `libre` and `proprietary` install over each other and keep the login. So do the phone and TV APKs of one build type.

| Channel | Phone | TV | Built by |
|---|---|---|---|
| GitHub release | `libre` and `proprietary`, `release` | `libre`, `release` | `release.yml` |
| GitHub release candidate (prerelease) | `libre` and `proprietary`, `release`, named `-rc.<n>` | `libre`, `release` | `release.yml`, on a tag `vX.Y.Z-rc.<n>` |
| GitHub beta (prerelease) | `libre` and `proprietary`, `staging` | `libre`, `staging` | `beta.yml` |
| F-Droid catalogue (submitted) | `libre`, `release`, `arm64-v8a` only | not on F-Droid | F-Droid, from the tag |
| Ephyra's F-Droid repository | `libre`, `release`, all four ABIs, latest two releases | `libre`, `release`, the same | `pages.yml`, from the GitHub release's APKs |
| Google Play | `proprietary` bundle (#641) | `libre` bundle on the track `tv:<track>` | `play.yml` (#1058), or `fastlane android deploy` by hand |
| Amazon Appstore | `libre` | `libre` | by hand; the repository has no upload step for it |

**APK names.** For `release` and `staging` the build files set the name: `ephyra-v<versionName>-<flavour>-<abi>.apk` for the phone and `ephyra-v<versionName>-libre-tv-<abi>.apk` for TV. The ABI splits are `armeabi-v7a`, `arm64-v8a`, `x86` and `x86_64`, so a release has twelve APKs: four each of `-libre-`, `-proprietary-` and `-libre-tv-`. The R8 mappings are attached as `ephyra-<tag>-mapping.txt`, `-proprietary-mapping.txt` and `-tv-mapping.txt`. Debug builds keep the Android Gradle Plugin's default names. A bundle has no ABI splits: the build files turn them off when a task name contains "bundle".

The store listing (title, descriptions, images, a changelog per version code) is `fastlane/metadata/android/en-US/`. Google Play gets it through fastlane; F-Droid reads it from the tagged commit. F-Droid's build is the phone app without Cast, so `src/libre/fastlane/metadata/android/en-US/` has a short and a full description of its own, which fdroidserver uses for the `libre` flavour in place of the shared ones ([#1396](https://github.com/midasvo/ephyra/issues/1396)). A change to one description usually belongs in the other too. Ephyra's own F-Droid repository copies the shared listing. How the screenshots are made is in [`screenshots.md`](../screenshots.md).

## Signing

Both build files look for a key in two places, in this order:

1. The environment: `KEYSTORE_FILE` (a path), `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`. When `KEYSTORE_FILE` is set, the file below is not read.
2. `keystore.properties` in the repository root, with `storeFile`, `storePassword`, `keyAlias` and `keyPassword`. [`keystore.properties.example`](../../keystore.properties.example) is the template; the real file and any `.jks` are in `.gitignore`.

With neither, no `release` signing config exists, and the `release` and `staging` build types are built without one.

**In CI.** `beta.yml` and `release.yml` decode the secret `KEYSTORE_BASE64` to `findroid-ce.jks` in the workspace and pass the secrets `KEYSTORE_PASSWORD`, `KEY_ALIAS` and `KEY_PASSWORD` to Gradle. Only the build jobs of those two workflows see them. `build.yaml` uses no secret: it builds debug variants.

**Google Play** uses Play App Signing with the same release key, and the bundles are uploaded signed with a separate upload key through the same `KEYSTORE_*` variables ([`play-store.md`](../play-store.md), [`fastlane/Fastfile`](../../fastlane/Fastfile)). In CI that key is in its own secrets, `PLAY_UPLOAD_KEYSTORE_BASE64`, `PLAY_UPLOAD_KEYSTORE_PASSWORD`, `PLAY_UPLOAD_KEY_ALIAS` and `PLAY_UPLOAD_KEY_PASSWORD`, which only `play.yml` reads; it decodes the key under `$RUNNER_TEMP`, not in the workspace, with the service account key `PLAY_SERVICE_ACCOUNT_JSON`. **F-Droid** builds the tag itself and compares the result with the `ephyra-v<version>-libre-arm64-v8a.apk` of the GitHub release, which carries our signature.

**What a contributor can build.** Every debug variant, with no key: `./gradlew :app:phone:assembleLibreDebug`, and `:app:phone:assembleProprietaryDebug` or `:app:tv:assembleLibreDebug`. With a keystore of their own in `keystore.properties`, also `release` and `staging` builds, for example to test the minified app. What they cannot build is an APK that updates an installed Ephyra or Ephyra Beta: that needs the release key, which is only in the repository's secrets. For the same reason the Beta workflow never builds a fork's PR.

## Ephyra's F-Droid repository

Ephyra has its own F-Droid repository at `https://midasvo.nl/ephyra/fdroid/repo` (#1191), on GitHub Pages next to the site. It is a different thing from the [catalogue submission](https://gitlab.com/fdroid/fdroiddata/-/merge_requests/56048): F-Droid builds that one from the tag and signs its own index; this one carries the APKs of the GitHub release, byte for byte, and Ephyra signs the index. The download page (`site/index.html`, `#fdroid`) and the install guide have the link, the QR code (`site/images/fdroid-qr.svg`) and the fingerprint.

**What builds it.** `.github/scripts/fdroid-repo/build.py`, run by `pages.yml` on every deploy: a push to `main` that changes the site, a manual run, and a successful run of `release.yml` (`workflow_run`). It builds the repository from the releases every time, so a docs-only deploy keeps it and a rerun of an old release cannot roll it back. The script:

1. Lists the releases and keeps the published stable ones (`vX.Y.Z`, not a draft or prerelease, v2 or later), newest version first.
2. Passes over a release that has no `ephyra-<tag>-sha256sums.txt` yet: `release.yml` is still uploading, and its `workflow_run` deploys again once it is done. A release that has the checksum file but lacks one of the APKs stops the build.
3. Takes the newest two complete versions per platform. The phone matches the exact names `ephyra-v<version>-libre-<abi>.apk` for the four ABIs, TV `-libre-tv-<abi>.apk`, so neither picks up the other's files, the proprietary APKs or the mappings.
4. Downloads them (kept between runs with `actions/cache`) and checks each against the checksum file, the release certificate (`e2d940cb…`, as in the F-Droid recipe), the package name, `versionName`, `versionCode` (`CODE`, or `CODE + 1` on TV), the ABI, and the leanback feature (TV only).
5. Runs `fdroid update` with the listing from `fastlane/metadata/android/en-US`, then checks the index: every listed file is there with its hash, nothing else is, and the key's fingerprint is `REPO_FINGERPRINT`.

The output goes to `fdroid/repo/` of the composed site. Then `--check-size` adds up the whole site, and the run summary shows the size and what is left. Any failure stops the run before the deploy, and the last deployment stays live.

**Pull requests** get no secret. One that changes the script or `pages.yml` builds the repository with a throwaway key (`--throwaway-key`), so `fdroid update` and the checks run on the real releases. The unit tests (`python3 -m unittest discover -s .github/scripts/fdroid-repo`) run on every Pages pull request.

**Switches** (repository variables): `FDROID_REPO=off` deploys the site without the repository; `FDROID_PLATFORMS` is `phone,tv` by default, `phone` leaves out the TV APKs (only to save space: see the pitfall on features); `FDROID_SKIP_TAGS` (comma-separated tags) leaves out a release whose assets are broken, so one bad release does not hold up every deploy of the site. A broken release gets a new patch version (a tag never moves); once that one and the release before the broken one are the newest two, the entry can go.

**The links.** The download page links to `fdroidrepos://midasvo.nl/ephyra/fdroid/repo?fingerprint=…`, a scheme F-Droid registers. The `https://` form opens in the browser on Android 12 and later, because midasvo.nl is no verified App Link for F-Droid, so it is only in the QR code, for F-Droid's own scanner. In a browser it shows the page `fdroid update` writes, `repo/index.html`.

**The key.** The index is signed with a key of its own, not the app's release key and not the Play upload key: a PKCS12 keystore with a 4096-bit RSA key, made on 2026-12-17. Its certificate's SHA-256 is `F9E7402317205E310A9A56B005D99B6CD916A9FEE08F6D28067678E2D4BEEC43`; that is the fingerprint in the import link, and `REPO_FINGERPRINT` in the script refuses any other key. In CI it is in the secrets `FDROID_REPO_KEYSTORE_BASE64`, `FDROID_REPO_KEYSTORE_PASSWORD` (store and key) and `FDROID_REPO_KEY_ALIAS`, which only the publishing step of `pages.yml` reads; it decodes the key under `$RUNNER_TEMP` and deletes it afterwards. The maintainer keeps a backup of the keystore, its password and alias outside GitHub. To restore: set the three secrets from the backup (`base64 -w0 <keystore>` for the first) and run `gh workflow run pages.yml`. A lost key cannot be replaced without breaking every client: a new key means a new fingerprint, and everyone has to remove the repository and add it again. Then change `REPO_FINGERPRINT`, the links, the QR code (made with [segno](https://pypi.org/project/segno/)) and this section together.

**Retention.** Two complete versions per platform, never an archive: the next release drops the oldest one from the index and the site. Older APKs stay on GitHub Releases. Nothing of it is committed to Git.

**Size and bandwidth.** GitHub Pages allows a 1 GB site and about 100 GB of traffic a month. Two phone releases are about 375 MB, with TV about 760 MB (in December 2026 the whole site was 780 MB of the 1,000). At about 45 MB per install, some 2,000 installs or updates a month use the whole bandwidth. When the run summary shows the site near the limit, or GitHub warns about the traffic, keep one release instead of two, drop the x86 ABIs, or move the repository to other hosting (the URL in the clients would change with it, so a redirect from the old address is needed).

**After a release** the `release` skill checks the published index with `python3 .github/scripts/fdroid-repo/build.py --check-live <version>` (step 5b). GitHub Pages' cache can serve the old index for a few minutes after the run: when the check fails right after a green run, try again a little later.

**Retrying by hand.** `gh workflow run pages.yml` builds the site and the repository from the current releases; it creates and moves no tag. A failed run after a release: read its summary, fix the cause (a missing APK is fixed by rerunning the failed jobs of `release.yml`), then run it again.

## Rebuilding a release

A release can be built again from its tag without the key and compared with the published APKs (#977). The signature is the only part of a published APK that a rebuild cannot make, so the check copies it over: [apksigcopier](https://github.com/obfusk/apksigcopier) takes the signature of the published APK, puts it on the rebuilt, unsigned one, and `apksigner` verifies the result. That passes only when every signed byte is the same. F-Droid does the same for `ephyra-v<version>-libre-arm64-v8a.apk`.

**In CI.** `reproduce.yml` does it for all twelve APKs of a release, one job per app, and writes a table per app in the run's summary. A difference fails the job and lists the zip entries that differ; so does an APK on the release that the build no longer makes. It publishes nothing.

```bash
gh workflow run reproduce.yml -f tag=vX.Y.Z   # without a tag: the latest release
```

It also runs on a pull request that changes the workflow itself, against the latest release.

**By hand.** JDK 21 and the Android SDK; Gradle fetches the platform and build tools it names (`Versions.kt`). No NDK: the native libraries come prebuilt from Maven. Move `keystore.properties` away and leave `KEYSTORE_FILE` unset, or the build signs with your key and is no longer comparable.

```bash
git checkout vX.Y.Z
./gradlew :app:phone:assembleLibreRelease        # or :app:phone:assembleProprietaryRelease, :app:tv:assembleLibreRelease
gh release download vX.Y.Z --repo midasvo/ephyra --dir published --pattern 'ephyra-vX.Y.Z-libre-arm64-v8a.apk'
pip install apksigcopier                          # needs apksigner from the SDK's build-tools on the PATH
apksigcopier compare --unsigned published/ephyra-vX.Y.Z-libre-arm64-v8a.apk \
  app/phone/build/outputs/apk/libre/release/ephyra-vX.Y.Z-libre-arm64-v8a.apk
```

`compare` says nothing and exits 0 when the two match. The rebuilt APK has the published name, because the build names it (see "Where it is").

**What reproduces.** All three apps, every ABI: the twelve APKs of v2.9.2 rebuilt from the tag on a fresh runner matched the published ones byte for byte, apart from the signature (the first run of `reproduce.yml`, on #1070). A rebuilt APK is 4096 bytes smaller than the published one: that is the signing block. The proprietary APK reproduces too, although F-Droid never builds it. A change to the build (Gradle, a dependency that embeds a build time or a path, signing, ABI splits) can break this, and only the next release shows it: run `reproduce.yml` after each release.

## The upstream sync and the ledger

Ephyra stays 0 commits behind Findroid: every Findroid commit is in `main`'s history. That does not mean Ephyra has Findroid's code. A sync is a real merge in a PR, in which only the `strings.xml` files that Findroid's Weblate writes take the merge result; everything else stays on Ephyra's side. Each upstream commit that is not a translation gets a row in [`upstream-ledger.md`](../upstream-ledger.md) with a verdict (taken, re-implement, covered, re-implemented, skipped), and a change worth having is built again in a PR of its own. A sync never changes the version, never tags and never touches the changelog; what it brought is listed under **From Findroid** when the next release is written. The steps are in `.claude/skills/upstream-sync/SKILL.md`; [`upstream-sync.md`](../upstream-sync.md) is the short overview.

## Where it is

| Path | What |
|---|---|
| [`buildSrc/src/main/kotlin/EphyraVersion.kt`](../../buildSrc/src/main/kotlin/EphyraVersion.kt) | The version and its checks |
| [`app/phone/build.gradle.kts`](../../app/phone/build.gradle.kts), [`app/tv/build.gradle.kts`](../../app/tv/build.gradle.kts) | Flavours, build types, signing, ABI splits, the beta's version, the APK names |
| [`.github/workflows/beta.yml`](../../.github/workflows/beta.yml) | The Beta workflow; [`beta-changed.sh`](../../.github/scripts/beta-changed.sh) decides whether the daily run publishes, and its notes come from [`beta-changelog.sh`](../../.github/scripts/beta-changelog.sh) |
| [`.github/workflows/release.yml`](../../.github/workflows/release.yml) | The Release workflow |
| [`.github/workflows/play.yml`](../../.github/workflows/play.yml) | The Google Play workflow: the bundles and their upload |
| [`.github/workflows/reproduce.yml`](../../.github/workflows/reproduce.yml) | Rebuilds a release from its tag and compares every APK with the published one (see "Rebuilding a release") |
| [`.github/workflows/build.yaml`](../../.github/workflows/build.yaml) | The checks of a PR: translations, debug builds, unit tests |
| [`.github/workflows/pages.yml`](../../.github/workflows/pages.yml) | The site and Ephyra's F-Droid repository, deployed on a push to `main` that changes the site and after each successful release |
| [`.github/scripts/fdroid-repo/build.py`](../../.github/scripts/fdroid-repo/build.py) | Builds the F-Droid repository from the releases and checks the site's size (see "Ephyra's F-Droid repository") |
| [`CHANGELOG.md`](../../CHANGELOG.md) | One section per release: a paragraph, then Added, Changed, Fixed, From Findroid, Maintenance |
| [`fastlane/Fastfile`](../../fastlane/Fastfile), `fastlane/metadata/android/en-US/` | The Play lanes (`deploy` builds and uploads, `upload` only uploads); the listing and the changelog per version code |
| `.claude/skills/release/`, `.claude/skills/fdroid-update/`, `.claude/skills/upstream-sync/` | The procedures and their scripts |
| [`play-store.md`](../play-store.md), [`screenshots.md`](../screenshots.md), [`upstream-sync.md`](../upstream-sync.md), [`upstream-ledger.md`](../upstream-ledger.md) | Google Play, the screenshots, the sync |

## How to test it

Most of this area can be checked without publishing anything.

```bash
# The version literals agree (any Gradle run fails if not), and the next version
./gradlew :app:phone:compileLibreDebugKotlin
bash .claude/skills/release/scripts/next-version.sh

# What a beta builds; needs a keystore (see Signing). With the two variables the name and code are a beta's
./gradlew :app:phone:assembleLibreStaging :app:tv:assembleLibreStaging
BETA_BUILD=1 BETA_VERSION=2.13.0-beta.1 ./gradlew :app:phone:assembleLibreStaging

# The version a beta of a commit is named after
bash .claude/skills/release/scripts/next-version.sh <commit>

# What Google Play gets
./gradlew :app:phone:bundleProprietaryRelease :app:tv:bundleLibreRelease

# A beta's notes, written to a file (needs the tags and a logged-in gh)
GITHUB_REPOSITORY=midasvo/ephyra bash .github/scripts/beta-changelog.sh HEAD v0.0.0-beta.0 notes.md

# The F-Droid recipe: the diff it would push, and the pipeline's state
python3 .claude/skills/fdroid-update/scripts/update-mr.py --dry-run
python3 .claude/skills/fdroid-update/scripts/update-mr.py --status

# The F-Droid repository: unit tests, then a full build with a throwaway key (needs fdroidserver,
# a JDK and ANDROID_HOME; fdroidserver's metadata step does not work on Windows, use Linux)
python3 -m unittest discover -s .github/scripts/fdroid-repo
python3 .github/scripts/fdroid-repo/build.py /tmp/fdroid --throwaway-key

# The docs
python3 .claude/skills/start-work/scripts/check-docs.py
```

- **A change to a build file** (signing, splits, names, version codes): build the staging variant and look at the file names in `app/phone/build/outputs/apk/libre/staging/`. Both workflows copy `*.apk` from that kind of folder and one `mapping.txt`, and the publish job fails when either is missing.
- **A change to `beta.yml`:** `gh workflow run beta.yml --ref <branch>` runs the workflow file of that branch. It publishes a real prerelease, a test build, and removes the oldest of the three kept test builds, so say so first and do it once. The daily check runs without publishing: `bash .github/scripts/beta-changed.sh origin/main` prints what the next daily run would decide.
- **A change to `play.yml` or the Fastfile:** `gh workflow run play.yml --ref <branch>` runs it with that branch's files. With the Play secrets set it uploads for real, and Play refuses a versionCode it already has, so the upload of a branch that has the released version fails; the build and the artifact still say whether the rest works. Without the secrets, `bundle exec fastlane lanes` checks that the Fastfile loads.
- **A change to `.ruby-version`** needs the same version under `RUBY VERSION` in `Gemfile.lock`. Bundler runs frozen in CI, so with two versions `play.yml` stops in "Set up Ruby": the bundles are built and kept as the `play-bundles` artifact, and nothing is uploaded. The upload of v2.13.0 failed that way after a dependency update changed only `.ruby-version`.
- **A change to `reproduce.yml`** runs it on its own pull request, against the latest release; `gh workflow run reproduce.yml --ref <branch> -f tag=vX.Y.Z` runs the branch's version against another one (a manual run needs the workflow on `main` too, which it is since #1070). A change to a build file can be checked the same way only after a release, since it compares with published APKs.
- **A change to `release.yml`** has no dry run: it only starts on a release tag. Its build matrix and steps are the same as the Beta workflow's apart from the Gradle tasks and `BETA_BUILD`, so keep the two alike and test the shared part through a beta.
- **A change to the listing:** a store changelog is plain text of at most 500 characters, one file per version code. The Pages workflow builds the site on a PR that touches `docs/`, `site/` or `devsite/`.
- **Before a release**, the skill's smoke test (step 1b) plays items on the newest beta over http and https, on both player backends, and runs it on the oldest and newest Android versions the app supports.

## Before a PR

- A PR here is usually `docs/<slug>`, or `fix/` or `feat/` when it changes a build file.
- Do not change `EphyraVersion.kt` or `CHANGELOG.md` outside a release PR.
- `python3 .claude/skills/start-work/scripts/check-docs.py`, and `python3 .claude/skills/start-work/scripts/check-guides-follow.py` against `origin/main`: this guide follows the files the map lists for the area.
- A change to a build file runs the Build workflow; wait for it, and for the review bots, before merging (`AGENTS.md`).

## Decisions and history

- [TV ADR 0005](../tv-research/adr/0005-application-id.md): one application ID for phone and TV, hence `TV_CODE`. [TV ADR 0006](../tv-research/adr/0006-release-tv-apk.md): the TV APK in betas and releases, with `-tv-` in its name.
- [#626](https://github.com/midasvo/ephyra/issues/626), [#641](https://github.com/midasvo/ephyra/issues/641): the `proprietary` flavour with Cast; it is the Google Play phone bundle and a second phone APK on GitHub.
- [#172](https://github.com/midasvo/ephyra/issues/172), [#174](https://github.com/midasvo/ephyra/issues/174): the app became Ephyra and the repository `midasvo/ephyra`. The application ID stayed, so installs update.
- [#177](https://github.com/midasvo/ephyra/issues/177): Google Play. [#1058](https://github.com/midasvo/ephyra/issues/1058): the Play bundles built and uploaded in CI, in a workflow of their own.
- [#733](https://github.com/midasvo/ephyra/issues/733): merges of `refactor/` branches published no beta. ADR 0007 replaced that and the `[skip beta]` marker with the daily run.
- [ADR 0007](../architecture/adr/0007-pre-release-channels.md) ([#1461](https://github.com/midasvo/ephyra/issues/1461)), accepted on 2026-12-30: betas named after the version they lead to and at most one a day, test builds apart from betas, and release candidates that install over stable.
- [#960](https://github.com/midasvo/ephyra/issues/960): the smoke test before a release.
- [#977](https://github.com/midasvo/ephyra/issues/977): checksums and a provenance attestation on every release (#979), and `reproduce.yml` to rebuild a release and compare it.

## Pitfalls

- **A scheduled workflow runs the file on `main`**, may start late, and GitHub turns schedules off in a repository without activity for 60 days. A beta that did not come is first a question for the Actions tab.
- **The daily check must not read a git failure as "nothing changed".** `beta-changed.sh` exits 1 for no change and anything else for an error, and `beta.yml` stops on the error.
- **F-Droid must not take a candidate for a release.** A candidate's tag is on a commit whose `NAME` is already the new version. The catalogue's recipe has `UpdateCheckMode: Tags`, which needs the pattern `^v[0-9]+\.[0-9]+\.[0-9]+$` before the first candidate is tagged. `.claude/skills/release/scripts/check-fdroid-tags.sh` reads the recipe and fails without it (`release` skill, step 3b). The merge request's recipe has the pattern since 2026-12-30. Ephyra's own repository only reads releases that are no prerelease.
- **A candidate's user cannot go back** to the release before it without uninstalling: Android installs no lower versionCode over a higher one. The candidate's notes say so.
- **`release.yml` builds a candidate and a release from one job.** The difference is `RC_BUILD` and which of the two publish steps runs (`contains(github.ref_name, '-rc.')`). A change to one path is a change to the other.
- **A beta tag must never match the release pattern.** `beta.yml` stops when its tag would be a bare `vX.Y.Z`, and `release.yml` matches the whole tag. Keep both when touching either.
- **Code merged since the daily run is in no beta yet.** The smoke test checks `git log <beta tag>..origin/main` and publishes a beta first when the newest one is behind (`release` skill, step 1b).
- **2.9.0 shipped with every test done on a debug build over http** (#960). The debug build is not minified; the beta and the release are.
- **`gh pr merge --auto` merges at once**, because `main` has no required checks. Wait for the checks yourself, also on a release PR.
- **Create the GitHub release with `--notes-start-tag`.** Without it GitHub compares with Findroid's v1.0.2, inherited with the fork, and lists every PR since the fork. `release.yml` appends to the notes for the same reason and generates none.
- **The store changelogs must be in the tagged commit.** F-Droid reads them from there, so they cannot be added after the tag.
- **A pushed tag never moves.** A broken release, or a build F-Droid cannot reproduce, gets a new patch version.
- **`CODE` stays a literal on one line** (`const val CODE = <number>`): F-Droid's update check reads it with a regex.
- **The Beta workflow runs `next-version.sh` from its own revision**, not from the commit it builds: a pull request's build must not run the author's script in a job that names the release. A change to the script is tested with `gh workflow run beta.yml --ref <branch>`.
- **`BuildConfig.VERSION_NAME` is not the installed version in a beta.** The build files set a beta's name and code on the variant's output, which the manifest gets and `BuildConfig` does not. Read the version from the package manager (`AboutInfo`).
- **Minor and patch stay below 100**, or the version codes of two versions collide; `EphyraVersion` refuses such a `NAME`.
- **A change to the build can break F-Droid's reproducible build** (Gradle, NDK, signing, ABI splits; `fdroid-update` skill). The licence list is built offline from `config/aboutlibraries` because a failed download made the v2.3.0 APK differ from F-Droid's rebuild.
- **Artifacts live one day.** A failed build job rerun later than that leaves `publish` with part of the files; it then fails and asks to rerun all jobs.
- **The Play API can't create the app's first release**, and until one is live it only accepts drafts; the TV track is made by hand in the Play Console, and without it the TV upload fails after the phone bundle is already on Play (2.11.1). `phone=false` on a manual run uploads TV alone. Hence the defaults `draft` and no TV in `play.yml`; change the repository variables, not the workflow, when that changes ([`play-store.md`](../play-store.md)).
- **Google Play signing cannot be undone.** Choose the existing key on the first upload, or Play installs and GitHub or F-Droid installs can never update over each other ([`play-store.md`](../play-store.md)). The same page asks for a review of the Data safety form before the first `proprietary` upload.
- **Listing screenshots come from the Jellyfin demo server only**, never a personal server: third-party artwork risks a rejection ([`play-store.md`](../play-store.md)).
- **A sync PR is merged with a merge commit, never squashed.** A squash drops the upstream parent and the "behind" counter does not move. `git merge -s ours` marks translations as merged without taking them (`upstream-sync` skill).
- **The F-Droid repository is rebuilt on every Pages deploy.** A deploy that skips it removes the repository from the site; that is what `FDROID_REPO=off` does on purpose. Don't make the repository a step of its own that deploys separately: each Pages deployment replaces the whole site.
- **The index only has the features a manifest declares.** fdroidserver copies `uses-feature` from the manifest, and the client hides an APK whose required features the device lacks. The TV APK declares `android.software.leanback`, so phones skip it. The phone APK declares nothing (the `faketouch` that `aapt2 dump badging` prints is implied, not declared), so a TV accepts it: with the phone feed alone, F-Droid on a TV offers the phone build as an update to the TV app. With TV in the feed, the TV APK wins on a TV through its higher `versionCode` (`CODE + 1`), and phones keep the phone build (both seen with F-Droid 2.0.3 on emulators, 2026-12-18). So never drop TV from the feed once TV users may have added it.
- **Obtainium gets the TV build from the repository, on every device** ([#1321](https://github.com/midasvo/ephyra/issues/1321)). Its "F-Droid Third-Party Repo" source does not read `features`. It takes the builds with the newest `versionName`, narrows them to the device's ABI and keeps the one with the highest `versionCode` per ABI, which is the TV build (`CODE + 1`); from the older `index.xml` it takes `marketvercode`, the TV code as well. Its APK filter runs after that, so it cannot bring the phone build back. The install guide and the download page send Obtainium users to the GitHub source with an APK filter. A phone-only feed would fix it and break TVs (the pitfall above), and a second repository does not fit the Pages size limit.
- **Every ABI of one release has the same `versionCode`**, and only `nativecode` tells the APKs apart. The F-Droid client sorts by `versionCode` and takes the first compatible APK in index order (its version query orders by `manifest_versionCode DESC` only), and fdroidserver keeps the file-name order among equal codes (`sort_package_versions`). So `arm64-v8a` comes before `armeabi-v7a` and a 64-bit phone gets the 64-bit build; `check_abi_order` in `build.py` fails the build if that ever changes. An x86 device that also runs ARM code, such as an emulator, gets an ARM build.
- **Never fetch Findroid's tags** (`--no-tags`): they would clash with Ephyra's `vX.Y.Z` once Findroid reaches 2.0.0.
- **On a device, the TV beta replaces the phone beta**, and the other way round: one application ID per build type. The login stays.
