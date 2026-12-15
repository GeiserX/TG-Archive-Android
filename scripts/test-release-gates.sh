#!/usr/bin/env bash
# Negative controls for the release gates, run in CI on every pull request.
#
#   scripts/test-release-gates.sh
#
# check-release-version.sh and release-notes.sh otherwise run only on a real tag,
# where a gate that always passes would go unnoticed. Each case below runs a gate
# on a throwaway input and states whether it must pass or fail.
set -uo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
tmp=$(mktemp -d) && trap 'rm -rf "$tmp"' EXIT
bad=0

expect() { # expect pass|fail "description" command...
  local want=$1 what=$2 got
  shift 2
  if "$@" > /dev/null 2>&1; then got=pass; else got=fail; fi
  if [ "$got" = "$want" ]; then echo "ok   $what: $got"; else echo "FAIL $what: want $want, got $got"; bad=1; fi
}

props() { printf '%b' "$1" > "$tmp/gradle.properties"; echo "$tmp/gradle.properties"; }
version() { "$here/check-release-version.sh" "$1" "$(props "$2")"; }

expect pass "matching name and code" version v0.2.0 'VERSION_NAME=0.2.0\nVERSION_CODE=200\n'
expect pass "boundary v0.1.99" version v0.1.99 'VERSION_NAME=0.1.99\nVERSION_CODE=199\n'
expect fail "wrong VERSION_CODE" version v0.2.0 'VERSION_NAME=0.2.0\nVERSION_CODE=201\n'
expect fail "wrong VERSION_NAME" version v0.2.0 'VERSION_NAME=0.2.1\nVERSION_CODE=200\n'
expect fail "patch above 99" version v0.1.101 'VERSION_NAME=0.1.101\nVERSION_CODE=201\n'
expect fail "minor above 99" version v0.100.0 'VERSION_NAME=0.100.0\nVERSION_CODE=10000\n'
expect fail "second declaration with a blank" version v0.1.0 'VERSION_NAME=0.1.0\nVERSION_CODE=100\nVERSION_NAME 0.2.0\n'
expect fail "second declaration with a colon" version v0.1.0 'VERSION_NAME=0.1.0\nVERSION_CODE=100\nVERSION_NAME:0.2.0\n'
expect fail "line continuation" version v0.1.0 'VERSION_NAME=0.1.0\\\nVERSION_CODE=100\n'
expect fail "leading zero in the tag" version v0.01.0 'VERSION_NAME=0.1.0\nVERSION_CODE=100\n'

# check-apk-signer.sh reads apksigner's output; APKSIGNER_OUTPUT stands in for it.
# Build-tools 37 prints one "V2 Signer:" line per scheme, older ones "Signer #1".
k1=$(printf 'a%.0s' {1..64}) k2=$(printf 'b%.0s' {1..64})
apk() { printf '%b' "$2" > "$tmp/apksigner.txt"; APKSIGNER_OUTPUT="$tmp/apksigner.txt" "$here/check-apk-signer.sh" x.apk "$1"; }
expect pass "APK, build-tools 37 output" apk "$k1" "Verified using v2 scheme (APK Signature Scheme v2): true\nNumber of signers: 1\nV2 Signer: certificate DN: CN=x\nV2 Signer: certificate SHA-256 digest: $k1\n"
expect pass "APK, v2 and v3 lines for one key" apk "$k1" "V2 Signer: certificate SHA-256 digest: $k1\nV3 Signer: certificate SHA-256 digest: $k1\n"
expect pass "APK, older output, pin in upper case with colons" apk "$(sed 's/../&:/g; s/:$//' <<<"$k1" | tr a-f A-F)" "Signer #1 certificate SHA-256 digest: $k1\n"
expect pass "APK, source stamp ignored" apk "$k1" "V2 Signer: certificate SHA-256 digest: $k1\nSource Stamp Signer: certificate SHA-256 digest: $k2\n"
expect fail "APK signed by another key" apk "$k1" "V2 Signer: certificate SHA-256 digest: $k2\n"
expect fail "APK with two signers" apk "$k1" "V2 Signer #1: certificate SHA-256 digest: $k1\nV2 Signer #2: certificate SHA-256 digest: $k2\n"
expect fail "APK with no signer line" apk "$k1" "Verified using v2 scheme (APK Signature Scheme v2): true\n"

# release-notes.sh reads CHANGELOG.md and UPGRADING.md from the repo root above
# its own folder, so each case gets a copy of the script in a scratch tree.
notes() { # notes <tag> <changelog> [upgrading]
  rm -rf "$tmp/repo" && mkdir -p "$tmp/repo/scripts"
  cp "$here/release-notes.sh" "$tmp/repo/scripts/"
  printf '%b' "$2" > "$tmp/repo/CHANGELOG.md"
  [ -n "${3:-}" ] && printf '%b' "$3" > "$tmp/repo/UPGRADING.md"
  GITHUB_REPOSITORY=GeiserX/Archive-TG-Android "$tmp/repo/scripts/release-notes.sh" "$1"
}
log='# Changelog\n\n## [0.2.0] - 2027-01-01\n\n- Read [API](docs/API.md "API reference").\n\n## [0.1.0] - 2026-12-12\n\n- First.\n'
expect pass "entry present" notes v0.2.0 "$log"
expect fail "no entry for the tag" notes v0.3.0 "$log"
expect fail "empty entry" notes v0.2.0 '# Changelog\n\n## [0.2.0] - 2027-01-01\n\n## [0.1.0] - 2026-12-12\n\n- First.\n'
expect fail "major without an upgrade section" notes v1.0.0 '## [1.0.0] - 2027-02-01\n\n- Big.\n'
expect fail "major with the wrong upgrade section" notes v1.0.0 '## [1.0.0] - 2027-02-01\n\n- Big.\n' '## Upgrading to 2.0\n'
expect pass "major with its upgrade section" notes v1.0.0 '## [1.0.0] - 2027-02-01\n\n- Big.\n' '## Upgrading to 1.0\n'

out=$(notes v0.2.0 "$log" 2>/dev/null)
if grep -Fq '(https://github.com/GeiserX/Archive-TG-Android/blob/v0.2.0/docs/API.md "API reference")' <<<"$out"; then
  echo "ok   a titled relative link points into the tagged tree"
else
  echo "FAIL a titled relative link was not rewritten: $out"; bad=1
fi

# check-version-monotonic.sh reads the existing tags on stdin.
mono() { printf '%b' "$2" | "$here/check-version-monotonic.sh" "$1"; }
expect pass "first release" mono v0.1.0 ''
expect pass "above the newest" mono v0.2.0 'v0.1.0\nv0.1.5\n'
expect pass "re-run of the same tag" mono v0.2.0 'v0.1.0\nv0.2.0\n'
expect pass "non-release tags ignored" mono v0.1.0 'vproof-1\nv9.9\n'
expect fail "below the newest" mono v0.1.9 'v0.1.0\nv0.2.0\n'
expect fail "below a newer patch, junk tags around" mono v0.1.0 'v0.0.100x\nv0.1.0-rc\nv0.1.00\nv0.1.1\n'
expect fail "malformed tag" mono v0.1 ''

# check-main-ci.sh asks GitHub through gh; a fake gh on PATH answers instead.
mkdir -p "$tmp/gh"
cat > "$tmp/gh/gh" <<'GH'
#!/usr/bin/env bash
case "$*" in
  *compare/*) echo "$FAKE_COMPARE" ;;
  *runs*) echo "$FAKE_RUNS" ;;
  *) exit 1 ;;
esac
GH
chmod +x "$tmp/gh/gh"
mainci() { FAKE_COMPARE=$1 FAKE_RUNS=$2 PATH="$tmp/gh:$PATH" "$here/check-main-ci.sh" abc123 owner/repo; }
expect pass "main CI: main's head, run passed" mainci identical "completed/success"
expect pass "main CI: older main commit, one rerun passed" mainci behind "completed/failure completed/success"
expect fail "main CI: commit not on main" mainci diverged "completed/success"
expect fail "main CI: run failed" mainci identical "completed/failure"
expect fail "main CI: run still going" mainci identical "in_progress/"
expect fail "main CI: no run" mainci identical ""

# fold-changelog.sh works on a scratch tree (FOLD_ROOT).
fold() { # fold <version> <changelog> <fragment-name:content>...
  rm -rf "$tmp/fold" && mkdir -p "$tmp/fold/changelog.d"
  printf '%b' "$2" > "$tmp/fold/CHANGELOG.md"
  echo readme > "$tmp/fold/changelog.d/README.md"
  local v=$1; shift 2
  for f in "$@"; do printf '%b' "${f#*:}" > "$tmp/fold/changelog.d/${f%%:*}.md"; done
  FOLD_ROOT="$tmp/fold" "$here/fold-changelog.sh" "$v" 2026-12-20
}
base='# Changelog\n\n## Unreleased\n'
expect pass "fold two fragments" fold 0.1.0 "$base" 'b:- Second.\n' 'a:- First.\n\n- Also first.\n'
expect fail "fold with no fragments" fold 0.1.0 "$base"
expect fail "fold a version already there" fold 0.1.0 '# Changelog\n\n## Unreleased\n\n## [0.1.0] - 2026-12-01\n\n- Old.\n' 'a:- New.\n'
expect fail "fold a fragment with a heading" fold 0.1.0 "$base" 'a:## Oops\n- New.\n'
expect fail "fold without an Unreleased heading" fold 0.1.0 '# Changelog\n' 'a:- New.\n'
fold 0.1.0 "$base" 'b:- Second \\d.\n' 'a:- First.\n' > /dev/null 2>&1 || true
want='# Changelog\n\n## Unreleased\n\n## [0.1.0] - 2026-12-20\n\n- First.\n- Second \\d.\n'
if [ "$(cat "$tmp/fold/CHANGELOG.md")" = "$(printf '%b' "$want")" ] && [ "$(ls "$tmp/fold/changelog.d")" = README.md ]; then
  echo "ok   fold writes the entry in file order, keeps backslashes and deletes the fragments"
else
  echo "FAIL fold wrote:"; cat "$tmp/fold/CHANGELOG.md"; ls "$tmp/fold/changelog.d"; bad=1
fi
# The folded entry is what release-notes.sh publishes.
rm -rf "$tmp/repo" && mkdir -p "$tmp/repo/scripts" && cp "$here/release-notes.sh" "$tmp/repo/scripts/"
cp "$tmp/fold/CHANGELOG.md" "$tmp/repo/CHANGELOG.md"
if [ "$("$tmp/repo/scripts/release-notes.sh" v0.1.0 2>/dev/null)" = "$(printf -- '- First.\n- Second \\d.')" ]; then
  echo "ok   release-notes.sh reads the folded entry"
else
  echo "FAIL release-notes.sh did not read the folded entry"; bad=1
fi

# check-aab-signer.sh on bundles signed here with throwaway keys. Needs a JDK;
# without one the cases fail rather than pass unseen.
jbin=${JAVA_HOME:+$JAVA_HOME/bin/}
mkdir -p "$tmp/aab/x" && echo one > "$tmp/aab/x/a.txt" && echo two > "$tmp/aab/x/b.txt"
(cd "$tmp/aab/x" && zip -q ../unsigned.aab a.txt b.txt) || { echo "FAIL zip is missing"; bad=1; }
key() { "${jbin}keytool" -genkeypair -storetype PKCS12 -keystore "$tmp/aab/$1.p12" -alias k -keyalg RSA -keysize 2048 \
  -validity 365 -dname "CN=$1" -storepass gate-test -keypass gate-test > /dev/null 2>&1; }
sign() { cp "$tmp/aab/unsigned.aab" "$tmp/aab/$2"; "${jbin}jarsigner" -keystore "$tmp/aab/$1.p12" -storepass gate-test "$tmp/aab/$2" k > /dev/null 2>&1; }
fp() { "${jbin}keytool" -list -v -keystore "$tmp/aab/$1.p12" -storepass gate-test 2>/dev/null | sed -n 's/^[[:space:]]*SHA256: //p' | head -1; }
key good && key other && sign good good.aab && sign other other.aab || { echo "FAIL no JDK to make test bundles (set JAVA_HOME)"; bad=1; }
good_fp=$(fp good)
cp "$tmp/aab/good.aab" "$tmp/aab/extra.aab" && (cd "$tmp/aab/x" && echo three > c.txt && zip -q ../extra.aab c.txt)
cp "$tmp/aab/good.aab" "$tmp/aab/changed.aab" && (cd "$tmp/aab/x" && echo ONE > a.txt && zip -q ../changed.aab a.txt)
aab() { "$here/check-aab-signer.sh" "$tmp/aab/$1" "$2"; }
expect pass "AAB signed by the pinned key" aab good.aab "$good_fp"
expect pass "AAB pin without colons, lower case" aab good.aab "$(tr -d ':' <<<"$good_fp" | tr 'A-F' 'a-f')"
expect fail "AAB signed by another key" aab other.aab "$good_fp"
expect fail "AAB unsigned" aab unsigned.aab "$good_fp"
expect fail "AAB with an unsigned entry added" aab extra.aab "$good_fp"
expect fail "AAB with a changed entry" aab changed.aab "$good_fp"
expect fail "AAB with an empty pin" aab good.aab ''

[ "$bad" -eq 0 ] && echo "release gate self-test passed" || echo "release gate self-test FAILED"
exit "$bad"
