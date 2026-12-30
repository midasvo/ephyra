#!/usr/bin/env bash
# Says whether F-Droid's recipe for Ephyra tells a release from a release candidate.
#
#   .claude/skills/release/scripts/check-fdroid-tags.sh
#
# Run it before the first candidate of a release is tagged. A candidate's tag (vX.Y.Z-rc.N) is on
# a commit whose EphyraVersion.NAME is already X.Y.Z. With `UpdateCheckMode: Tags` and no
# pattern, F-Droid's update check would take that tag for the release. The recipe has to say
# `UpdateCheckMode: Tags ^v[0-9]+\.[0-9]+\.[0-9]+$` (any pattern that ends the tag after the
# third number does).
#
# It reads the recipe from F-Droid's catalogue (fdroiddata, master). While the recipe is not
# merged there, it reads the branch of the inclusion merge request, and says which it read.
# Exit 0: the pattern is there. Exit 1: it is not. Exit 2: the recipe could not be read.
# Needs curl; reads public pages only.
set -euo pipefail

recipe="metadata/nl.midasvo.findroid.ce.yml"
api="https://gitlab.com/api/v4/projects"
mr=56048

fetch() { curl --silent --show-error --fail --location "$1"; }

if text=$(fetch "https://gitlab.com/fdroid/fdroiddata/-/raw/master/${recipe}" 2> /dev/null); then
  where="F-Droid's catalogue (master)"
else
  info=$(fetch "${api}/fdroid%2Ffdroiddata/merge_requests/${mr}") || { echo "error: could not read merge request ${mr}" >&2; exit 2; }
  project=$(sed -nE 's/.*"source_project_id":([0-9]+).*/\1/p' <<< "$info")
  branch=$(sed -nE 's/.*"source_branch":"([^"]+)".*/\1/p' <<< "$info")
  [ -n "$project" ] && [ -n "$branch" ] || { echo "error: merge request ${mr} names no source branch" >&2; exit 2; }
  text=$(fetch "${api}/${project}/repository/files/${recipe//\//%2F}/raw?ref=${branch}") || { echo "error: could not read the recipe on ${branch}" >&2; exit 2; }
  where="the merge request's branch (${branch}); the recipe is not in the catalogue yet"
fi

line=$(grep -E '^UpdateCheckMode:' <<< "$text" || true)
[ -n "$line" ] || { echo "error: no UpdateCheckMode line in the recipe from ${where}" >&2; exit 2; }
echo "Read from ${where}: ${line}"

mode=${line#UpdateCheckMode:}
mode=${mode# }
case "$mode" in
  Tags\ *)
    pattern=${mode#Tags }
    # F-Droid's patterns are Python's; the ones a recipe uses for tags read the same in grep -E
    # once \d is written out.
    pattern=${pattern//\\d/[0-9]}
    if grep -Eq -- "$pattern" <<< "v2.13.0" && ! grep -Eq -- "$pattern" <<< "v2.13.0-rc.1"; then
      echo "The pattern takes v2.13.0 and passes v2.13.0-rc.1 by: a candidate can be tagged."
      exit 0
    fi
    echo "The pattern does not tell v2.13.0 from v2.13.0-rc.1: do not tag a candidate." >&2
    exit 1
    ;;
  Tags)
    echo "No tag pattern: F-Droid would take a candidate's tag for the release. Do not tag a candidate." >&2
    exit 1
    ;;
  *)
    echo "The update check is not by tags, so a candidate's tag does not matter to it."
    exit 0
    ;;
esac
