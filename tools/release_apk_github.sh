#!/usr/bin/env bash
# Build the test APK of the current version and publish it as a GitHub Release (run on the development PC).
#
#   bash tools/release_apk_github.sh             # build data/release/SasyaMetric-<version>-<code>-test.apk if it
#                                                # is missing, then create (or update) release v<version>
#   REBUILD=1 bash tools/release_apk_github.sh   # always rebuild the APK first
#
# The APK is attached to the release, not committed: GitHub refuses files over 100 MB in a repository, while
# release files may be up to 2 GB. The script also pushes the README's Download section if it is not on GitHub yet.
# Needs the GitHub CLI logged in (gh auth login); without it, it prints the steps to do on github.com.
# Log: data/build_logs/release_apk_github.log
set -uo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT" || exit 1
mkdir -p data/build_logs data/release
LOG="data/build_logs/release_apk_github.log"
exec > >(tee "$LOG") 2>&1

GRADLE_FILE="android/app/build.gradle.kts"
VERSION="$(sed -n 's/.*versionName = "\([^"]*\)".*/\1/p' "$GRADLE_FILE" | head -1)"
CODE="$(sed -n 's/.*versionCode = \([0-9][0-9]*\).*/\1/p' "$GRADLE_FILE" | head -1)"
TAG="v$VERSION"
APK="data/release/SasyaMetric-$VERSION-$CODE-test.apk"
NOTES="data/release/RELEASE_NOTES_$VERSION.md"

die()  { echo; echo "STOPPED: $*"; exit 1; }
step() { echo; echo "=================== $* ==================="; }

echo "SasyaMetric APK -> GitHub Release   $(date)   version $VERSION (code $CODE), tag $TAG"
[[ -n "$VERSION" && -n "$CODE" ]] || die "could not read versionName/versionCode from $GRADLE_FILE"

# ------------------------------------------------------------------------------------------------ 1. repository
step "1/5 Repository"
[[ -d .git ]] && git remote get-url origin >/dev/null 2>&1 || die "no GitHub repository here yet: run tools/publish_github.sh first"
HAVE_GH=0
if command -v gh >/dev/null 2>&1 && gh auth status >/dev/null 2>&1; then HAVE_GH=1; fi
if [[ $HAVE_GH == 1 ]]; then
  SLUG="$(gh repo view --json nameWithOwner --jq .nameWithOwner 2>/dev/null)"
else
  SLUG="$(git remote get-url origin | sed -E 's#(git@github\.com:|https://github\.com/)##; s#\.git$##')"
  echo "GitHub CLI not logged in: the release will have to be created on github.com (steps at the end)."
fi
[[ -n "$SLUG" ]] || die "could not work out the GitHub repository from 'origin'"
echo "repository: https://github.com/$SLUG"
git rev-parse -q --verify "refs/tags/$TAG" >/dev/null || die "tag $TAG not found: is $GRADLE_FILE at the version that was published?"
if ! git diff --quiet "$TAG" -- android native; then
  echo "android/ or native/ differ from tag $TAG, so an APK built now would not match the published source:"
  git diff --stat "$TAG" -- android native | sed 's/^/  /'
  RELEASED=0
  if [[ $HAVE_GH == 1 ]] && gh release view "$TAG" >/dev/null 2>&1; then RELEASED=1; fi
  if [[ $RELEASED == 1 ]]; then
    die "release $TAG already exists: commit the change and raise versionName/versionCode for a new release instead"
  fi
  echo "No GitHub release exists for $TAG yet, so the tag can still be moved to include these changes."
  echo "Commit them and move tag $TAG to the new commit? [y/N]"
  read -r ans </dev/tty
  [[ "$ans" =~ ^[Yy] ]] || die "nothing changed: undo the edits or answer y"
  git add -A -- android native
  git commit -q -m "${COMMIT_MSG:-Build fixes for the $TAG release}" -- android native || die "git commit failed"
  git tag -f -a "$TAG" -m "SasyaMetric $VERSION" >/dev/null || die "could not move tag $TAG"
  git push -q origin HEAD || die "git push failed"
  git push -q -f origin "refs/tags/$TAG" || die "could not push the moved tag $TAG"
  echo "committed $(git log -1 --format='%h %s') and moved $TAG to it"
fi

# ------------------------------------------------------------------------------------------------ 2. APK
step "2/5 APK"
if [[ ! -f "$APK" || "${REBUILD:-0}" == 1 ]]; then
  echo "building $APK with tools/build_release.sh --apk (a few minutes) ..."
  bash tools/build_release.sh --apk || die "APK build failed: see data/build_logs/latest_release.log"
fi
[[ -f "$APK" ]] || die "$APK was not created"
SIZE_MB="$(du -m "$APK" | cut -f1)"
SHA="$(sha256sum "$APK" | cut -d' ' -f1)"
echo "$SHA  $(basename "$APK")" > "$APK.sha256"
CERT="$(grep -m1 -F "apk: $ROOT/$APK" -A3 data/build_logs/latest_release.log 2>/dev/null | sed -n 's/.*SHA-256 \([0-9a-f]\{64\}\).*/\1/p' | head -1)"
echo "apk:      $APK  (${SIZE_MB} MB, built $(date -r "$APK" '+%Y-%m-%d %H:%M'))"
echo "sha256:   $SHA"
echo "cert:     ${CERT:-(not in the last build log; run with REBUILD=1 to include it)}"

# ------------------------------------------------------------------------------------------------ 3. notes
step "3/5 Release notes"
{
cat <<EOF
On-device 3D Gaussian splatting for plant phenotyping. Capture a potted plant, train its 3D model **on the phone**, crop it, scale it from a reference you measure, segment plants or organs into categories, and measure height, volume, surface area, convex hull and leaf area. Everything runs offline.

## Install on your phone

**File:** \`$(basename "$APK")\` (about ${SIZE_MB} MB). It installs as **SasyaMetric (test)**, package \`com.sasyametric.app.test\`, so it can sit next to a future Google Play version.

1. **Check the phone:** Android 11 or later, listed as [ARCore-supported](https://developers.google.com/ar/devices), about 1 GB free. Developed and tested on a Google Pixel 9; other phones are untested, so reports are welcome.
2. **Download** the .apk below on the phone and **open** it. If Android asks, allow your browser or Files app to install unknown apps, then tap **Install**. If Google Play Protect warns about an unknown developer, tap *More details* › *Install anyway*.
3. **Open SasyaMetric (test)**, allow the camera, and accept *Google Play Services for AR* if asked.
4. **Watch the tutorial** on the Help tab, then scan a plant next to a ruler. Training the 3D model takes about 26 min on a Pixel 9 (Standard profile); keep the phone charging.

## What's new in $VERSION

- **Save 3D model:** after cropping and scaling, copies the model to \`Download/PLY_SasyaMetric/\` on the phone, where file managers, cloud drives and headset viewers can open it (no storage permission needed).
- Help text and privacy policy updated for the new button.
- First public release of the source code under the Apache-2.0 license.

## Verify the download

- SHA-256 of the APK: \`$SHA\` (also in the attached \`.sha256\` file; check with \`sha256sum -c\`)
EOF
[[ -n "$CERT" ]] && echo "- Signing certificate SHA-256: \`$CERT\`"
cat <<EOF

## Notes

- Research software: validation of the traits against hand measurements is in progress. Read the measurement notes on the app's About tab.
- The app has no internet permission; scans stay on the phone unless you export them.
- Source code of this build: tag [\`$TAG\`](https://github.com/$SLUG/tree/$TAG). Build instructions are in the README.
EOF
} > "$NOTES"
echo "written: $NOTES"

# ------------------------------------------------------------------------------------------------ 4. README
step "4/5 README"
git add README.md tools/release_apk_github.sh
if git diff --cached --quiet -- README.md tools/release_apk_github.sh; then
  echo "README.md and this script are already committed"
else
  git commit -q -m "README: download the $VERSION APK from Releases" -m "Adds tools/release_apk_github.sh." \
    -- README.md tools/release_apk_github.sh && echo "committed README.md and tools/release_apk_github.sh"
fi
if [[ $HAVE_GH == 1 ]] || git ls-remote --exit-code origin >/dev/null 2>&1; then
  git push -q origin HEAD && echo "pushed $(git rev-parse --abbrev-ref HEAD)"
fi

# ------------------------------------------------------------------------------------------------ 5. release
step "5/5 GitHub Release $TAG"
echo "Zenodo note: Zenodo archives only releases published AFTER you switch the repository on at"
echo "  https://zenodo.org/account/settings/github/   (sign in with GitHub, flip the switch for $SLUG)."
echo "If you want a DOI for $TAG, do that now. Press Enter to continue, or Ctrl+C to stop."
read -r _ </dev/tty

if [[ $HAVE_GH == 1 ]]; then
  if gh release view "$TAG" >/dev/null 2>&1; then
    gh release upload "$TAG" "$APK" "$APK.sha256" --clobber || die "upload failed"
    gh release edit "$TAG" --title "SasyaMetric $VERSION" --notes-file "$NOTES" >/dev/null || die "could not update the notes"
    echo "updated the existing release $TAG"
  else
    gh release create "$TAG" "$APK" "$APK.sha256" --verify-tag --latest \
      --title "SasyaMetric $VERSION" --notes-file "$NOTES" || die "gh release create failed"
  fi
  echo
  echo "Done: https://github.com/$SLUG/releases/tag/$TAG"
  echo "README link (always the newest APK): https://github.com/$SLUG/releases/latest"
else
  cat <<EOM

To publish the release on github.com:
  1. Open https://github.com/$SLUG/releases/new?tag=$TAG
  2. Title: SasyaMetric $VERSION. Paste the text of $NOTES into the description.
  3. Drag in $APK and $APK.sha256, wait for the upload to finish, then click "Publish release".
EOM
fi
