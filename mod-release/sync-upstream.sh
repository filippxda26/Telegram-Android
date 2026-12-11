#!/usr/bin/env bash
set -euo pipefail

[[ "$GITHUB_REPOSITORY" == filippxda26/Telegram-Android ]]
: "${DEFAULT_BRANCH:?Set DEFAULT_BRANCH to the repository default branch}"
[[ "$DEFAULT_BRANCH" != integration ]]
upstream=TelegramMessenger/Telegram-Android

git fetch --no-tags origin "refs/heads/$DEFAULT_BRANCH:refs/remotes/origin/$DEFAULT_BRANCH"
default_head=$(git rev-parse "refs/remotes/origin/$DEFAULT_BRANCH")
integration_ref=$(git ls-remote --heads origin refs/heads/integration)
if [[ -n "$integration_ref" ]]; then
  git fetch --no-tags origin refs/heads/integration:refs/remotes/origin/integration
  base=$(git rev-parse refs/remotes/origin/integration)
else
  base=$default_head
fi

git -c advice.detachedHead=false checkout --detach "$base"
git config user.name 'github-actions[bot]'
git config user.email '41898282+github-actions[bot]@users.noreply.github.com'

merge_or_report() {
  local target=$1 title=$2 conflicts titles
  if git merge-base --is-ancestor "$target" HEAD; then
    return 0
  fi
  if git -c core.hooksPath=/dev/null merge --no-ff --no-edit "$target"; then
    return 0
  fi
  conflicts=$(git -c core.quotePath=true diff --name-only --diff-filter=U)
  if [[ -n "$conflicts" ]]; then
    titles=$(gh api --paginate "repos/$GITHUB_REPOSITORY/issues?state=all&per_page=100" \
      --jq '.[] | select(.pull_request == null) | .title')
    if ! grep -Fxq "$title" <<< "$titles"; then
      {
        printf 'Integration base `%s`, incoming commit `%s`.\n\n' "$base" "$target"
        printf 'Conflicting paths\n\n```text\n%s\n```\n' "$conflicts"
      } | gh issue create --repo "$GITHUB_REPOSITORY" --title "$title" --body-file -
    fi
  fi
  return 1
}

# Preserve all fork changes, including changes made after integration was created.
merge_or_report "$default_head" "Default branch merge conflict: ${default_head:0:12}"
git fetch --no-tags "https://github.com/$upstream.git" master
official_head=$(git rev-parse FETCH_HEAD)
# The last actually integrated upstream commit is the baseline; no mirror branch is needed.
current=$(git merge-base --all HEAD "$official_head")
[[ "$current" =~ ^[0-9a-f]{40}$ ]]

choose_android() {
  read_property() {
    sed -n "s/^$1=//p" | tr -d '\r'
  }
  current_properties=$(git show "$current:gradle.properties")
  current_version=$(read_property APP_VERSION_CODE <<< "$current_properties")
  version=$(read_property APP_VERSION_NAME <<< "$current_properties")
  candidate=$current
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

choose_android
git merge-base --is-ancestor "$current" "$candidate"
merge_or_report "$candidate" "Upstream merge conflict: $version (${candidate:0:12})"

head=$(git rev-parse HEAD)
git merge-base --is-ancestor "$base" "$head"
git merge-base --is-ancestor "$default_head" "$head"
git merge-base --is-ancestor "$candidate" "$head"
if [[ -z "$integration_ref" || "$head" != "$base" ]]; then
  # Never overwrite concurrent changes or the default branch.
  git push origin HEAD:refs/heads/integration
  printf 'changed=true\nref=%s\n' "$head" >> "$GITHUB_OUTPUT"
elif [[ "${FORCE_VALIDATE:-false}" == true ]]; then
  # A manual run can retry validation without waiting for another Telegram release.
  printf 'changed=true\nref=%s\n' "$head" >> "$GITHUB_OUTPUT"
else
  printf 'changed=false\n' >> "$GITHUB_OUTPUT"
fi
