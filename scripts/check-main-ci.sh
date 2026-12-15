#!/usr/bin/env bash
# Fail unless a commit is on main and CI passed on main for that exact commit.
#
#   GH_TOKEN=... scripts/check-main-ci.sh <commit-sha> [owner/repo]
#
# release.yml runs it before anything is signed, so a tag on a commit whose
# main CI run failed, is still running, or never ran (a branch commit, or a
# commit in the middle of a landed batch) publishes nothing. Tag the commit
# that main's own green push run tested.
set -euo pipefail
sha=${1:?usage: $0 <commit-sha> [owner/repo]}
repo=${2:-${GITHUB_REPOSITORY:-GeiserX/Archive-TG-Android}}

# "identical" or "behind": the commit is main's head or one of its ancestors.
status=$(gh api "repos/$repo/compare/main...$sha" --jq .status 2>/dev/null) || status=unknown
case "$status" in
  identical|behind) ;;
  *)
    echo "::error::$sha is not on main (compare says: $status). Tag a commit that landed on main." >&2
    exit 1
    ;;
esac

runs=$(gh api "repos/$repo/actions/workflows/ci.yml/runs?head_sha=$sha&event=push&branch=main&per_page=100" \
  --jq '[.workflow_runs[] | "\(.status)/\(.conclusion)"] | join(" ")')
if ! grep -qw 'completed/success' <<<"$runs"; then
  echo "::error::CI on main has not passed for $sha (runs: ${runs:-none}). Wait for main's push run, or tag a commit it tested." >&2
  exit 1
fi
echo "$sha is on main and its CI run on main passed"
