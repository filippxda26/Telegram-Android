#!/usr/bin/env bash
set -euo pipefail

case "$GITHUB_REPOSITORY" in
  filippxda26/Telegram-Android) upstream=TelegramMessenger/Telegram-Android ;;
  filippxda26/Telegram-Desktop) upstream=telegramdesktop/tdesktop ;;
  *) exit 1 ;;
esac
git fetch --no-tags origin upstream integration
base=$(git rev-parse origin/integration)
current=$(git rev-parse origin/upstream)
printf 'changed=false\n' >> "$GITHUB_OUTPUT"

choose_android() {
  read_property() {
    sed -n "s/^$1=//p" | tr -d '\r'
  }
  current_properties=$(git show "$current:gradle.properties")
  current_version=$(read_property APP_VERSION_CODE <<< "$current_properties")
  version=$(read_property APP_VERSION_NAME <<< "$current_properties")
  candidate=$current
  git fetch --no-tags "https://github.com/$upstream.git" master
  official_head=$(git rev-parse FETCH_HEAD)
  [[ "$current" != "$official_head" ]] || return 0
  git merge-base --is-ancestor "$current" "$official_head"
  head_properties=$(git show "$official_head:gradle.properties")
  head_version=$(read_property APP_VERSION_CODE <<< "$head_properties")
  [[ "$current_version" =~ ^[0-9]{1,8}$ && "$head_version" =~ ^[0-9]{1,8}$ ]]
  (( head_version > current_version )) || return 0

  tools=$(find "$ANDROID_HOME/build-tools" -type f -name apksigner -printf '%h\n' | sort -V | tail -1)
  [[ -x "$tools/apksigner" && -x "$tools/aapt2" ]]
  apk=$(mktemp "$RUNNER_TEMP/telegram-upstream.XXXXXX")
  trap 'rm -f -- "$apk"' EXIT
  curl --proto =https --proto-redir =https --location --fail --silent --show-error \
    --max-time 180 --output "$apk" https://telegram.org/dl/android/apk
  cert=$("$tools/apksigner" verify --print-certs "$apk")
  grep -Fxq 'Signer #1 certificate SHA-256 digest: 49c1522548ebacd46ce322b6fd47f6092bb745d0f88082145caf35e14dcc38e1' <<< "$cert"
  ! grep -Fq 'Signer #2 certificate' <<< "$cert"
  badging=$("$tools/aapt2" dump badging "$apk")
  package_line=$(sed -n '/^package: /p' <<< "$badging")
  package_pattern="^package: name='org[.]telegram[.]messenger[.]web' versionCode='([0-9]{1,8})9' versionName='([0-9]+[.][0-9]+[.][0-9]+)' "
  [[ "$package_line" =~ $package_pattern ]]
  app_code=${BASH_REMATCH[1]}
  app_version=${BASH_REMATCH[2]}
  (( app_code > current_version )) || return 0
  stable_sha=$(git log --first-parent --fixed-strings --grep="update to $app_version ($app_code)" \
    -n 1 --format=%H "$current..$official_head")
  if [[ -z "$stable_sha" ]]; then
    echo 'Stable Android APK is available; matching source has not been published.'
    return 0
  fi
  properties=$(git show "$stable_sha:gradle.properties")
  [[ $(read_property APP_VERSION_CODE <<< "$properties") == "$app_code" ]]
  [[ $(read_property APP_VERSION_NAME <<< "$properties") == "$app_version" ]]
  candidate=$stable_sha
  version=$app_version
}

if [[ "$GITHUB_REPOSITORY" == *-Android ]]; then
  choose_android
else
  tag=$(gh api "repos/$upstream/releases/latest" --jq '.tag_name')
  [[ "$tag" =~ ^v[0-9]+\.[0-9]+\.[0-9]+$ ]]
  version=${tag#v}
  git fetch --no-tags "https://github.com/$upstream.git" "refs/tags/$tag"
  candidate=$(git rev-parse 'FETCH_HEAD^{commit}')
  git show "$candidate:Telegram/build/version" | awk -v expected="$version" '
    $1 == "AppVersionStrSmall" { correct = ($2 == expected) }
    $1 == "BetaChannel" { stable = ($2 == 0) }
    $1 == "AlphaVersion" { alpha = ($2 != 0) }
    END { exit !(correct && stable && !alpha) }
  '
fi

git merge-base --is-ancestor "$current" "$candidate"
if [[ "$candidate" != "$current" ]]; then
  git push origin "$candidate:refs/heads/upstream"
fi
if git merge-base --is-ancestor "$candidate" "$base"; then
  exit 0
fi
git -c advice.detachedHead=false checkout --detach "$base"
git config user.name 'github-actions[bot]'
git config user.email '41898282+github-actions[bot]@users.noreply.github.com'
if ! git -c core.hooksPath=/dev/null merge --no-ff --no-edit "$candidate"; then
  conflicts=$(git -c core.quotePath=true diff --name-only --diff-filter=U)
  if [[ -n "$conflicts" ]]; then
    title="Upstream merge conflict: $version (${candidate:0:12})"
    existing=$(gh api --paginate "repos/$GITHUB_REPOSITORY/issues?state=all&per_page=100" \
      --jq '.[] | select(.pull_request == null) | .title' | grep -Fx "$title" || true)
    if [[ -z "$existing" ]]; then
      {
        printf 'Integration commit `%s` and upstream commit `%s` (%s).\n\n' "$base" "$candidate" "$version"
        printf 'Conflicting paths\n\n```text\n%s\n```\n' "$conflicts"
      } | gh issue create --repo "$GITHUB_REPOSITORY" --title "$title" --body-file -
    fi
  fi
  exit 1
fi
git merge-base --is-ancestor "$base" HEAD
git merge-base --is-ancestor "$candidate" HEAD
git push origin HEAD:refs/heads/integration
printf 'changed=true\nref=%s\n' "$(git rev-parse HEAD)" >> "$GITHUB_OUTPUT"
