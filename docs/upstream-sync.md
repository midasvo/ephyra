# Upstream sync and releases

Three separate flows, each a Claude Code skill:

- **Syncing with Findroid** merges Findroid's history into Ephyra in a pull request, so Ephyra
  stays 0 commits behind. Translations come in; each code change gets a verdict in the
  [upstream ledger](upstream-ledger.md) instead of being merged. It never releases anything.
  See [`.claude/skills/upstream-sync/SKILL.md`](../.claude/skills/upstream-sync/SKILL.md).
- **Releasing** turns `main` into a stable `vX.Y.Z`, with the version picked by semver from the
  commits since the last release.
  See [`.claude/skills/release/SKILL.md`](../.claude/skills/release/SKILL.md).

- **Releasing libmpv** publishes a new `io.github.midasvo:libmpv` from our fork
  [midasvo/libmpv-android](https://github.com/midasvo/libmpv-android) and bumps Ephyra to it,
  tested on devices. See [`.claude/skills/libmpv-release/SKILL.md`](../.claude/skills/libmpv-release/SKILL.md)
  and the fork's `RELEASING.md`.

In Claude Code, say "sync with Findroid", "do a release" or "release libmpv" and the right skill
triggers.

## Publishing a beta

A merge to `main` publishes no beta. The Beta workflow runs once a day and publishes one when `main` changed the apps since the last beta or release (docs, the site, tests and workflows do not count; the list is in `.github/scripts/beta-changed.sh`). To publish one by hand:

```bash
# main, now
gh workflow run beta.yml

# A test build of an open pull request, built merged into main (no beta: followers don't get it)
gh workflow run beta.yml -f pr=<number>

# A branch as-is
gh workflow run beta.yml --ref <branch>
```
