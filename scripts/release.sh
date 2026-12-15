#!/usr/bin/env bash
set -euo pipefail

fail() {
  echo "release: $*" >&2
  exit 1
}

[[ ${GITHUB_ACTIONS:-} == true ]] || fail "releases run only in GitHub Actions"
[[ $# == 1 ]] || fail "usage: scripts/release.sh <version>|--preview"
[[ -n ${ANDROID_USER_HOME:-} && -s $ANDROID_USER_HOME/debug.keystore ]] || fail "missing signing keystore"
[[ ${TV_SIGNING_SHA256:-} =~ ^[[:xdigit:]]{64}$ ]] || fail "set TV_SIGNING_SHA256 to the signing certificate's SHA-256 hex digest"

version="$(sed -n 's/^val releaseVersion = "\([^"]*\)".*/\1/p' app/build.gradle.kts)"
[[ $version =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || fail "invalid Gradle releaseVersion"
preview="release-preview"
args=(:app:assembleRelease)
if [[ $1 == --preview ]]; then
  last="$(git describe --tags --abbrev=0 --match 'v[0-9]*' HEAD 2>/dev/null || true)"
  number="$(git rev-list --count "${last:+$last..}HEAD")"
  ((number >= 1 && number <= 999)) || fail "preview number $number outside 1..999"
  args+=("-PpreviewNumber=$number")
  name="$version-rc.$number"
  tag=$preview
else
  [[ $1 == "$version" ]] || fail "expected $1 but checkout declares $version"
  name=$version
  tag="v$version"
  [[ "$(gh release view "$tag" --json isDraft --jq .isDraft)" == true ]] || fail "$tag must be a draft"
fi

env -u GH_TOKEN ./gradlew "${args[@]}"
output=app/build/outputs/apk/release
apk=$output/app-release.apk
[[ -s $apk ]] || fail "missing signed release APK"
jq -e --arg name "$name" '
  .applicationId == "com.garulf.lightstream" and
  any(.elements[]; .outputFile == "app-release.apk" and .versionName == $name)
' "$output/output-metadata.json" >/dev/null || fail "unexpected APK identity"

signer="$(find "$ANDROID_HOME/build-tools" -name apksigner -type f | sort -V | tail -n1)"
[[ -x $signer ]] || fail "missing apksigner"
digest="$("$signer" verify --print-certs "$apk" |
  sed -nE 's/^(Signer #[0-9]+|V(1|2|3\.0) Signer:) certificate SHA-256 digest: //p')"
[[ ${digest,,} == "${TV_SIGNING_SHA256,,}" ]] || fail "unexpected APK signer"

dir="build/release/$name"
file="light-stream-$name.apk"
mkdir -p "$dir"
cp "$apk" "$dir/$file"
(cd "$dir" && sha256sum "$file" >SHA256SUMS)

retire_preview() {
  if gh release view "$preview" >/dev/null 2>&1; then
    gh release delete "$preview" --cleanup-tag --yes
  fi
}

if [[ $tag == "$preview" ]]; then
  retire_preview
  gh release create "$preview" --draft --prerelease --target "$(git rev-parse HEAD)" \
    --title "Light Stream $name (preview)" --notes "Preview of $version at $(git rev-parse --short HEAD)."
fi
gh release upload "$tag" "$dir/$file" "$dir/SHA256SUMS" --clobber
release="$(gh release view "$tag" --json isDraft,assets)"
for asset in "$file" SHA256SUMS; do
  checksum="$(sha256sum "$dir/$asset")"
  jq -e --arg name "$asset" --arg digest "sha256:${checksum%% *}" '
    .isDraft and any(.assets[]; .name == $name and .state == "uploaded" and .digest == $digest)
  ' <<<"$release" >/dev/null || fail "failed to verify $asset on $tag"
done

if [[ $tag == "$preview" ]]; then
  gh release edit "$tag" --draft=false --latest=false
else
  gh release edit "$tag" --draft=false --latest
  if [[ ${GITHUB_EVENT_NAME:-} == push ]]; then retire_preview; fi
fi
