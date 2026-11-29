#!/usr/bin/env bash
# Publish this project as a public, open-source GitHub repository (run once, on the development PC).
#
#   DRY_RUN=1 bash tools/publish_github.sh   # safety checks + list of files to publish; changes nothing
#   bash tools/publish_github.sh             # checks, asks for confirmation, then creates and pushes
#                                            # github.com/<you>/SasyaMetric (public)
#   REPO=OtherName OWNER=my-org bash tools/publish_github.sh
#
# With the GitHub CLI (gh) installed and logged in, the script creates the repository, pushes, tags the release
# and sets the description and topics. Without gh it commits locally and prints the three steps to finish on
# github.com. It refuses to publish signing keys, local settings, scans/data, built binaries or files > 50 MB.
# Log: data/build_logs/publish_github.log
set -uo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT" || exit 1
mkdir -p data/build_logs
LOG="data/build_logs/publish_github.log"
exec > >(tee "$LOG") 2>&1

REPO="${REPO:-SasyaMetric}"
OWNER="${OWNER:-}"
DRY_RUN="${DRY_RUN:-0}"
MAX_MB="${MAX_MB:-50}"
VERSION="$(sed -n 's/.*versionName = "\([^"]*\)".*/\1/p' android/app/build.gradle.kts 2>/dev/null | head -1)"
VERSION="${VERSION:-0.0.0}"
DESC="On-device 3D Gaussian splatting for plant phenotyping on Android: capture, reconstruct, scale, segment and measure potted plants, offline."
TOPICS="gaussian-splatting,3dgs,plant-phenotyping,android,arcore,kotlin,jetpack-compose,rust,wgpu,3d-reconstruction,plant-science,agriculture,meta-quest,mixed-reality"
SELF="tools/publish_github.sh"
TMP_GIT=""

die()  { echo; echo "STOPPED: $*"; cleanup; exit 1; }
step() { echo; echo "=================== $* ==================="; }
ask()  { local a=""; echo "$1" >&2; read -r a </dev/tty || a=""; printf '%s' "$a"; }   # prompt on screen, answer on stdout
cleanup() { [[ -n "$TMP_GIT" ]] && { unset GIT_DIR GIT_WORK_TREE; rm -rf "$TMP_GIT"; TMP_GIT=""; }; }

echo "SasyaMetric -> GitHub   $(date)   app version $VERSION   $([[ $DRY_RUN == 1 ]] && echo '(DRY RUN)')"

# ------------------------------------------------------------------------------------------------ 1. tools
step "1/6 Tools"
command -v git >/dev/null 2>&1 || die "git is not installed (sudo apt install git)"
git --version
HAVE_GH=0
if command -v gh >/dev/null 2>&1; then
  if gh auth status >/dev/null 2>&1; then
    HAVE_GH=1; echo "GitHub CLI: logged in"
  else
    echo "GitHub CLI is installed but not logged in."
    if [[ $DRY_RUN != 1 ]]; then
      ans="$(ask "Log in now with 'gh auth login' (opens your browser)? [y/N]")"
      if [[ "$ans" =~ ^[Yy] ]]; then gh auth login --hostname github.com --git-protocol https --web </dev/tty && HAVE_GH=1; fi
    fi
  fi
else
  echo "GitHub CLI (gh) not found: the script will commit locally and print the steps to push."
  echo "  Optional, makes it one step: sudo apt install gh && gh auth login"
fi

if [[ -z "$OWNER" && $HAVE_GH == 1 ]]; then OWNER="$(gh api user --jq .login 2>/dev/null)"; fi
if [[ -z "$OWNER" ]]; then OWNER="$(ask "Your GitHub user name (or organization) for the repository:")"; fi
[[ "$OWNER" =~ ^[A-Za-z0-9]([A-Za-z0-9-]*[A-Za-z0-9])?$ ]] || die "'$OWNER' is not a valid GitHub user or organization name"
[[ "$REPO" =~ ^[A-Za-z0-9._-]+$ ]] || die "'$REPO' is not a valid repository name"
echo "Target: https://github.com/$OWNER/$REPO  (public)"

# ------------------------------------------------------------------------------------------------ 2. index
step "2/6 Files that would be published"
if [[ $DRY_RUN == 1 ]]; then
  # Use a throw-away git directory so a dry run leaves the project untouched.
  TMP_GIT="$(mktemp -d)"
  export GIT_DIR="$TMP_GIT/.git" GIT_WORK_TREE="$ROOT"
  git init -q
else
  if [[ ! -d .git ]]; then
    git init -q -b main 2>/dev/null || { git init -q && git checkout -q -b main; }
    echo "created a new git repository (branch main)"
  fi
  # GitHub issue and pull-request templates are kept in tools/github_templates/ and copied into .github/ here.
  if [[ -d tools/github_templates && ! -e .github/pull_request_template.md ]]; then
    mkdir -p .github && cp -r tools/github_templates/. .github/ && echo "added .github/ issue and pull-request templates"
  fi
fi
git add -A || die "git add failed"
mapfile -t FILES < <(git ls-files)
[[ ${#FILES[@]} -gt 0 ]] || die "no files to publish"
echo "${#FILES[@]} files"
[[ $DRY_RUN == 1 && ! -d .github ]] && echo "(the real run also adds .github/ issue and pull-request templates from tools/github_templates/)"

# ------------------------------------------------------------------------------------------------ 3. checks
step "3/6 Safety checks"
PROBLEMS=0
bad_paths="$(printf '%s\n' "${FILES[@]}" | grep -E \
  '(^|/)(keystore|local)\.properties$|\.(jks|keystore|apk|aab|so)$|(^|/)android_env\.sh$|^target/|^third_party/(brush|brush-desktop|bin)/|(^|/)build/|(^|/)\.env$' || true)"
data_paths="$(printf '%s\n' "${FILES[@]}" | grep -E '^data/' | grep -v -x 'data/README.md' || true)"
if [[ -n "$bad_paths$data_paths" ]]; then
  echo "Files that must not be published (keys, local settings, builds, scans):"
  printf '%s\n%s\n' "$bad_paths" "$data_paths" | sed '/^$/d; s/^/  /' | head -40
  PROBLEMS=1
else
  echo "OK  no signing keys, local settings, built binaries, third-party sources or data files"
fi

secrets="$(git grep --cached -I -n -E \
  'BEGIN [A-Z ]*PRIVATE KEY|ghp_[A-Za-z0-9]{36}|gho_[A-Za-z0-9]{36}|github_pat_[A-Za-z0-9_]{40,}|AKIA[0-9A-Z]{16}|AIza[0-9A-Za-z_-]{35}|xox[abprs]-[A-Za-z0-9-]{10,}|sk-[A-Za-z0-9]{32,}' \
  -- . ":(exclude)$SELF" 2>/dev/null || true)"
pw_lines="$(git grep --cached -n -E '^[[:space:]]*(storePassword|keyPassword)[[:space:]]*=' -- '*.properties' 2>/dev/null || true)"
if [[ -n "$secrets$pw_lines" ]]; then
  echo "Possible secrets (passwords, tokens or private keys) in these lines:"
  printf '%s\n%s\n' "$secrets" "$pw_lines" | sed '/^$/d' | cut -c1-160 | sed 's/^/  /' | head -20
  PROBLEMS=1
else
  echo "OK  no passwords, tokens or private keys found"
fi

SIZES="$(printf '%s\0' "${FILES[@]}" | xargs -0 stat -c $'%s\t%n' 2>/dev/null | sort -rn)"
TOTAL_MB="$(awk -F'\t' '{s+=$1} END {printf "%.1f", s/1e6}' <<<"$SIZES")"
too_big="$(awk -F'\t' -v m="$MAX_MB" '$1 > m*1e6 {printf "  %.1f MB  %s\n", $1/1e6, $2}' <<<"$SIZES")"
if [[ -n "$too_big" ]]; then
  echo "Files larger than $MAX_MB MB (GitHub rejects files over 100 MB):"; echo "$too_big"; PROBLEMS=1
else
  echo "OK  no file larger than $MAX_MB MB"
fi
echo "Total: ${#FILES[@]} files, $TOTAL_MB MB. Largest:"
head -8 <<<"$SIZES" | awk -F'\t' '{printf "  %7.1f MB  %s\n", $1/1e6, $2}'
echo "Top-level folders: $(printf '%s\n' "${FILES[@]}" | awk -F/ 'NF>1{print $1}' | sort -u | tr '\n' ' ')"

if [[ $PROBLEMS != 0 ]]; then
  [[ $DRY_RUN != 1 ]] && git reset -q
  die "fix the items above (add them to .gitignore or remove them), then run the script again"
fi
if [[ $DRY_RUN == 1 ]]; then
  echo; echo "Dry run finished: all checks passed and nothing was changed."
  echo "To publish: bash tools/publish_github.sh"
  cleanup; exit 0
fi

# ------------------------------------------------------------------------------------------------ 4. confirm
step "4/6 Confirm"
echo "This makes the code above PUBLIC at https://github.com/$OWNER/$REPO under the Apache-2.0 license."
ans="$(ask "Type 'yes' to continue:")"
[[ "$ans" == "yes" ]] || { git reset -q; die "cancelled, nothing was published"; }

# ------------------------------------------------------------------------------------------------ 5. commit
step "5/6 Commit"
for f in README.md CITATION.cff CONTRIBUTING.md; do
  [[ -f "$f" ]] && sed -i "s/__GITHUB_OWNER__/$OWNER/g; s/__RELEASE_DATE__/$(date +%F)/g" "$f"
done
left="$(grep -rl --exclude-dir=.git --exclude-dir=data --exclude-dir=third_party --exclude-dir=target --exclude="$(basename "$SELF")" -e '__GITHUB_OWNER__' -e '__RELEASE_DATE__' . 2>/dev/null || true)"
[[ -n "$left" ]] && echo "note: placeholders left in: $left"
if [[ -z "$(git config user.name)" ]]; then
  n="$(ask "Name for the commit author (e.g. Joe Johnson):")"; git config user.name "$n"
fi
if [[ -z "$(git config user.email)" ]]; then
  e="$(ask "E-mail for the commit author (it becomes public):")"; git config user.email "$e"
fi
git add -A
if git diff --cached --quiet; then
  echo "nothing new to commit"
else
  git commit -q -m "SasyaMetric $VERSION: first public release" -m "On-device 3D Gaussian splatting for plant phenotyping on Android (Apache-2.0)." \
    || die "git commit failed"
  echo "committed: $(git log -1 --format='%h %s')"
fi
TAG="v$VERSION"
git rev-parse -q --verify "refs/tags/$TAG" >/dev/null || git tag -a "$TAG" -m "SasyaMetric $VERSION"
BRANCH="$(git symbolic-ref --short HEAD)"

# ------------------------------------------------------------------------------------------------ 6. GitHub
step "6/6 GitHub"
URL="https://github.com/$OWNER/$REPO"
if [[ $HAVE_GH == 1 ]]; then
  gh auth setup-git >/dev/null 2>&1 || true   # let git push use the gh login
  if gh repo view "$OWNER/$REPO" >/dev/null 2>&1; then
    echo "$URL already exists: pushing to it"
    git remote get-url origin >/dev/null 2>&1 || git remote add origin "$URL.git"
    git push -u origin "$BRANCH" || die "push failed (if the repository on GitHub already has commits, e.g. a README made on the website, delete and re-create it empty, or pull first)"
  else
    if git remote get-url origin >/dev/null 2>&1; then
      gh repo create "$OWNER/$REPO" --public --description "$DESC" || die "gh repo create failed"
      git push -u origin "$BRANCH" || die "push failed"
    else
      gh repo create "$OWNER/$REPO" --public --description "$DESC" --source . --remote origin --push \
        || die "gh repo create failed"
    fi
  fi
  git push -q origin "$TAG" && echo "pushed tag $TAG"
  gh repo edit "$OWNER/$REPO" --description "$DESC" --add-topic "$TOPICS" --enable-issues >/dev/null \
    && echo "description and topics set"
  echo
  echo "Done: $URL"
else
  git remote get-url origin >/dev/null 2>&1 || git remote add origin "$URL.git"
  cat <<EOM

Committed locally (branch $BRANCH, tag $TAG). Three steps to publish:

  1. Open https://github.com/new
       Owner: $OWNER   Repository name: $REPO   Visibility: Public
       Leave "Add a README file", ".gitignore" and "license" UNTICKED (they are already in this project).
       Click "Create repository".

  2. Push from this folder:
       git push -u origin $BRANCH && git push origin $TAG
     When asked, use your GitHub user name and a personal access token as the password
     (github.com > Settings > Developer settings > Personal access tokens), or install gh and run gh auth login.

  3. On $URL click the gear next to "About" and add the description and topics:
       $DESC
       $TOPICS
EOM
fi
cat <<EOM

Next (optional):
  - Zenodo DOI for the paper's Data availability statement: sign in at zenodo.org with GitHub, switch on
    $OWNER/$REPO under GitHub > Repositories, then create a GitHub release from tag $TAG.
  - Add an APK to that release (tools/build_release.sh --apk) so people can try the app without building it.
EOM
