#!/usr/bin/env bash
# Says whether a commit changed the apps since the last beta or release, for the daily Beta run.
#
#   beta-changed.sh <sha>
#
# Exit 0: something changed, publish a beta. Exit 1: nothing changed. Either way one line on
# stdout says why. Any other exit is a failure of git, and the caller must not read it as "no".
#
# Needs full history and tags, with <sha> fetched. The base is the nearest beta (vX.Y.Z-beta.N)
# or stable release (vX.Y.Z, X >= 2) in <sha>'s history: after a release the release itself is
# the base, so the day after it brings no beta of the same code. A test build's tag is not a
# beta, and the tag of a pull request's build is not in the history of main.
#
# What counts as the apps: everything except the paths below, which no APK contains. The first
# part is the list build.yaml skips its build for; the tests and the workflows are added here,
# because a beta of the same app with other tests is the same beta.
set -euo pipefail

sha=${1:?usage: beta-changed.sh <sha>}

unchanged_paths=(
  ':(exclude,glob)docs/**'
  ':(exclude,glob)site/**'
  ':(exclude,glob)devsite/**'
  ':(exclude,glob)**/*.md'
  ':(exclude,glob)images/**'
  ':(exclude,glob)fastlane/**'
  ':(exclude,glob)src/libre/fastlane/**'
  ':(exclude,glob).claude/**'
  ':(exclude,glob).agents/**'
  ':(exclude,glob).github/**'
  ':(exclude,glob)LICENSE'
  ':(exclude,glob)**/src/test/**'
  ':(exclude,glob)**/src/androidTest/**'
  ':(exclude,glob)**/src/test*/**'
)

git rev-parse --verify --quiet "${sha}^{commit}" > /dev/null || { echo "unknown commit ${sha}" >&2; exit 2; }

# Listed first, so that a failure of git stops here and is not read as "no tags".
tags=$(git tag --list 'v*' --merged "$sha") || exit 2

base=
distance=
while read -r tag; do
  [[ "$tag" =~ ^v([2-9]|[1-9][0-9]+)\.[0-9]+\.[0-9]+(-beta\.[0-9]+)?$ ]] || continue
  n=$(git rev-list --count "${tag}..${sha}") || exit 2
  if [ -z "$distance" ] || [ "$n" -lt "$distance" ]; then
    base=$tag
    distance=$n
  fi
done <<< "$tags"

if [ -z "$base" ]; then
  echo "no earlier beta or release in the history of ${sha::7}"
  exit 0
fi

changed=$(git diff-tree -r --name-only --no-renames "$base" "$sha" -- . "${unchanged_paths[@]}") || exit 2
if [ -z "$changed" ]; then
  echo "nothing in the apps changed since ${base} (${distance} commits)"
  exit 1
fi
count=$(wc -l <<< "$changed" | tr -d ' ')
echo "${count} files of the apps changed since ${base}, such as $(head -1 <<< "$changed")"
