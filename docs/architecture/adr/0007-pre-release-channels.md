# ADR 0007: Betas, test builds and release candidates

**Status:** Accepted (2026-12-30, #1461). Built in four pull requests, as in "Order of work"; the
releases guide describes the result. Amended on 2026-12-31: the daily beta of D3 is gone and a
beta comes only on request (see "What the owner decided").

## Context

### What a beta is today

- A push to `main` that changes the apps publishes a beta through `.github/workflows/beta.yml`,
  unless the merge commit has `/release/v`, `/refactor/` or `[skip beta]`.
- A beta is the `staging` build type: another app (`nl.midasvo.findroid.ce.staging`, "Ephyra
  Beta") that installs next to the stable one and has its own data. It is minified and signed like
  a release.
- Its name is `v<next patch>-beta.<run number>` (`EphyraVersion.NEXT_PATCH`), its `versionCode`
  is `1_000_000 + <run number>`.
- The newest three are kept (`KEEP_BETAS`); older ones are deleted with their tags.
- `gh workflow run beta.yml -f pr=<number>` publishes the build of a pull request in the same
  channel, under the same kind of name.
- A stable release is a tag `vX.Y.Z` on the merge of a release PR. The release skill's smoke test
  runs on the newest beta.

### How betas are used (29 November to 29 December 2026)

| | |
|---|---|
| Runs of the Beta workflow | 207: 123 published, 67 skipped by a marker, 14 cancelled by hand, 3 failed |
| Manual runs | 2 |
| Most betas on one day | 24 (26 December) |
| Downloads per APK of the three betas that exist | 2 each, the x86 ones too (one has 3) |
| Downloads of v2.12.0 | 66 libre arm64, 37 proprietary arm64, 17 TV 32-bit |
| Releases after 2.0.0 | 20: 12 minor, 8 patch |

Read together:

- **Almost nobody but the maintainer installs betas.** Two downloads of every file, whatever the
  ABI, is what automated fetches look like. The count is a lower bound, since a beta lives for
  hours, but a follower with Obtainium would show up in one ABI.
- **The maintainer uses a beta for three things:** to check a series of fixes on a real device in
  a minified build, to let a reporter confirm a fix ("try the newest beta"), and as the build the
  smoke test runs on before a release.
- **One beta per fix is not wanted.** The skip markers, the 14 cancelled runs and the habit of
  "one beta at the end of a series" all work against the trigger.

### What does not fit

1. **The version in the name is usually wrong.** "Next patch" holds only when the next release is
   a patch: 8 of 20 times. Today's betas are `2.12.1-beta.N` while `main` has features, so they
   lead to 2.13.0. `.claude/skills/release/scripts/next-version.sh` already knows that.
2. **The trigger needs exceptions to be usable.** Three markers, a condition that is written twice
   in the workflow (a pitfall in the releases guide), and code that is in no beta until another
   pull request publishes one.
3. **A beta is gone before a report about it arrives.** With three kept and up to 24 a day, the
   tag and the R8 mapping are deleted within hours. A report that names an old beta can still be
   traced to its commit through the workflow run of that number, but its stack trace cannot be
   read without building that commit again.
4. **A pull request's build is offered to every follower** as the newest beta, and pushes a real
   beta out of the three.
5. **Nothing tests the update over an installed stable app.** The beta is another package, and
   the release APK does not exist before the tag. A Room migration or a changed setting first
   runs on users' devices (#1054 was a report of that kind). The release skill names this gap.
6. **There is no step between "every merge" and "stable".** The release candidate is whatever
   beta happens to be newest.
7. **Google Play has no pre-release.** A stable tag goes to the closed test today. Once the app
   is in production, Play testers get a release when everyone does, and Play cannot take a
   release back: a bad one needs a new version and a new review.

### What is coming

- Fewer stable releases: more changes per release, and a longer time in which only betas have
  them.
- Play production, the Amazon Appstore and the F-Droid catalogue: slower channels with a wider
  audience, where a bad release costs days.
- More contributors and agents merging to `main`, so more merges per day.

## Options

**A. Keep it, fix the name.** Cheap, and solves 1 only.

**B. Rename the per-merge build to a "nightly" or "dev" build and make "beta" a curated build.**
Honest names, but it breaks the app name, the Obtainium filters and every doc for a channel that
has no audience to curate for. A curated beta that installs next to stable still does not solve 5.

**C. One beta per day at most, named after its real target, plus a release candidate that is the
real app.** Solves 1 to 7 with three kinds of build that each have one job. More to build than A,
in steps that each stand alone.

**D. Put the beta on the stable application ID** (one app, as most Play apps do). It would test
the update path all the time, but a beta user could never go back to stable without losing the
data (a newer Room schema), and the maintainer could no longer keep both on one device. Rejected.

**Chosen: C.**

## Decision

### D1. Three kinds of pre-release, each with one job

| | Beta | Test build | Release candidate |
|---|---|---|---|
| Built from | `main` | a pull request or a branch | the commit that is to become the release |
| For | following `main`; confirming a fix | trying one change before it is merged | the last check before stable: the update over stable, the stores |
| App | Ephyra Beta (`.staging`), next to stable | Ephyra Beta (`.staging`) | Ephyra itself, installs over stable |
| When | on request (first: once a day when `main` changed, and on request) | on request | by a tag, before a minor or major release |
| GitHub | prerelease "Beta …" | prerelease "Test build …" | prerelease "Release candidate …" |
| Google Play | never | never | the testing track, once production exists |
| F-Droid | never | never | never |

The word "beta" and the app "Ephyra Beta" stay: the docs, the site and the Obtainium filters
(`^Beta`, `-beta\.\d+-…`) keep working.

### D2. A pre-release is named after the version it leads to

| Build | `versionName` and tag | Example |
|---|---|---|
| Beta | `<next version>-beta.<run>` | `2.13.0-beta.728` |
| Test build | `<next version>-pr<number>.<run>`, or `-test.<run>` for a branch | `2.13.0-pr1460.729` |
| Release candidate | `<version>-rc.<n>` | `2.13.0-rc.1` |
| Stable | `<version>` | `2.13.0` |

- `<next version>` comes from `next-version.sh`: the conventional commits since the last stable
  tag. The first beta after 2.12.0 is `2.12.1-beta.N`; once a `feat` is merged it is
  `2.13.0-beta.N`. `EphyraVersion.NEXT_PATCH` goes away. The workflow computes the name and
  passes it to Gradle; a local staging build without it stays `<NAME>-staging`.
- Semver order holds: `2.12.0 < 2.12.1-beta.5 < 2.13.0-beta.6 < 2.13.0-rc.1 < 2.13.0`.
- The name is the best estimate. When the maintainer decides otherwise at the release (a `feat`
  that no user gets), the betas before it carry the higher name; nothing depends on it.
- `<run>` stays the workflow's run number: unique without any state, and it is what
  `versionCode` already counts on. A counter per version would look better and needs tags that
  are not deleted.
- The `versionName` stays the tag without its `v`, as it was. The proposal had it end in
  `+<short sha>`, so that a report names its commit. That was dropped in review (#1471): Obtainium
  compares the installed version with the release's, and a name that never equals its tag could
  make it offer the same beta again. The run number already leads to the commit: the workflow
  run of that number has it, long after the beta and its tag are deleted.

### D3. A beta on request

Amended on 2026-12-31. As accepted, this decision was "At most one beta a day, and one on
request": `beta.yml` also ran on a schedule, once a day, and published when the apps' paths had
changed since the newest beta's commit. The owner took that part back after its first run.

- `gh workflow run beta.yml` publishes one: after a series of fixes, or when a reporter is
  waiting.
- A push to `main` no longer publishes. The markers `/release/v`, `/refactor/` and
  `[skip beta]`, the doubled condition and the rule "merge a tests-only PR with `[skip beta]`"
  go away, and so does cancelling runs by hand.
- Seven betas are kept: enough to find in which beta something broke, and a report about an
  earlier beta still has its mapping.

What is given up: a fix is not in a beta the minute it is merged. Whoever needs it starts a run.

### D4. A test build is not a beta

- `gh workflow run beta.yml -f pr=<number>` (or `--ref <branch>`) stays, with a title that
  starts with "Test build" and a name from D2, so no Obtainium filter for betas matches it.
- Test builds are counted apart: the newest three are kept. They never push out a beta.
- It installs over the beta on a device, as now (one application ID, a higher `versionCode`).
- A pull request from a fork is still refused.

### D5. A release candidate is the release, with another name

- The release PR is merged as now (`NAME`, `CODE`, the changelog). Then a tag
  `vX.Y.Z-rc.<n>` on that commit builds the `release` build type: the real application ID and
  key, `versionName` `X.Y.Z-rc.<n>`.
- It is a GitHub prerelease, so `releases/latest`, Ephyra's F-Droid repository and Obtainium
  without "Include prereleases" do not see it.
- The smoke test runs on it, and gains the check it cannot do today: install the candidate over
  the last stable release, with a login, downloads and changed settings.
- A fix after `rc.1` is merged to `main` and gets `rc.2`. The stable tag `vX.Y.Z` goes on a
  commit that was a candidate, never on one that was not.
- A patch release may skip the candidate. A minor or major one has at least one.
- On Play, a candidate goes to the testing track once the app is in production, and the stable
  tag to production. Until then the stable tag goes to the closed test as now, and a candidate
  stays off Play.

**Version codes.** A candidate must sort above the last stable release and below its own:

| | Phone | TV |
|---|---|---|
| Stable X.Y.Z | `CODE` | `CODE + 1` |
| Candidate n of X.Y.Z (1 to 49) | `CODE - 100 + 2n` | `CODE - 100 + 2n + 1` |

For 2.13.0 (`2130000`): `rc.1` is `2129902` and `2129903`. For a patch, 2.12.1 (`2120100`):
`rc.1` is `2120002` and `2120003`, just above 2.12.0's `2120000` and `2120001`. The steps of 100
per patch were left for this. `EphyraVersion` keeps its literals; the candidate's code is
computed in the build files from an environment variable, like the beta's.

**Before the first candidate:**

- The F-Droid recipe has `UpdateCheckMode: Tags` (the `fdroid-update` skill). A candidate's tag
  is on a commit whose `NAME` is already the new version, so without a pattern F-Droid would take
  it for the release. Check the recipe, and give it `^v[0-9]+\.[0-9]+\.[0-9]+$` if it has none.
- `release.yml` and `play.yml` match `v[0-9]+.[0-9]+.[0-9]+` against the whole tag, so a
  candidate starts neither. Keep that, and give the candidate its own trigger.
- A beta built while a candidate is out reads its version from the tags, not from `NAME`, so it
  stays `X.Y.Z-beta.N`.

### D6. What does not change

- The stable version, its codes and `EphyraVersion`'s checks.
- The beta's application ID, its key, its `versionCode` (`1_000_000 + run`).
- F-Droid, the Amazon Appstore and Ephyra's F-Droid repository get stable releases only.

## Consequences

- A beta's name says which release it leads to, and its run number leads to its commit.
- A follower of the betas gets an update only when a beta was asked for. As accepted this read
  "at most one update a day".
- `beta.yml` loses its markers and runs on request only. As accepted it also gained a schedule
  and a "did anything change" check, both removed on 2026-12-31 (see D3).
- `AGENTS.md`, the releases guide, the overseer and release skills, the user guide's beta page and
  the site describe the trigger and the name, and change with it.
- The update path is tested before a release that needs it, at the price of a second tag and a
  wait before stable.
- A candidate's user cannot go back to the stable release before it once a migration ran. The
  candidate's notes say so.
- Three kinds of prerelease share the releases page. Their titles tell them apart.

## Order of work

Each step is a pull request that stands alone.

1. **Names** (D2): the workflow computes the version and passes it to Gradle; `NEXT_PATCH`
   removed. `fix/`, because the About screen changes.
2. **Cadence and retention** (D3): schedule, change check, no markers, seven kept. Docs and skills
   in the same pull request. The schedule and the change check went again in #1488.
3. **Test builds** (D4): title, name and retention of their own.
4. **Release candidates** (D5): the tag trigger, the codes, the release skill and its smoke test,
   the F-Droid recipe's pattern. The Play track follows when production exists.

## What the owner decided

On 2026-12-30 the owner agreed with all four proposals:

1. **Cadence.** One beta a day when `main` changed, plus one on request. A merge no longer
   publishes.
2. **Release candidates.** Built now and used from the next minor release, without waiting for
   Play production.
3. **Kept betas.** Seven.
4. **The time of the daily beta.** 03:00 UTC: after an evening of merges in Europe, before the
   morning.

On 2026-12-31 the owner took the daily beta back. Its first run started at 10:15 UTC, more than
seven hours late, and published a beta nobody was waiting for. The schedule and the "did anything
change" check (`beta-changed.sh`) were removed: a beta is published when someone asks for one
with `gh workflow run beta.yml`. The rest of D3 stands: a merge publishes nothing and no marker
exists.
