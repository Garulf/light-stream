#!/usr/bin/env bats

setup() {
  release="$BATS_TEST_DIRNAME/../release.sh"
  cd "$BATS_TEST_TMPDIR" || return 1
  export PATH="$PWD:$PATH" GITHUB_ACTIONS=true GITHUB_EVENT_NAME=push
  export ANDROID_HOME="$PWD/sdk" ANDROID_USER_HOME="$PWD/android"
  export TV_SIGNING_SHA256
  TV_SIGNING_SHA256="$(printf 'a%.0s' {1..64})"
  mkdir -p app android sdk/build-tools/36
  echo keystore >android/debug.keystore
  sed 's/^val releaseVersion = "[^"]*"/val releaseVersion = "0.1.0"/' \
    "$BATS_TEST_DIRNAME/../../app/build.gradle.kts" >app/build.gradle.kts
  cat >git <<'SCRIPT'
#!/usr/bin/env bash
echo "git $*" >>calls
case $1 in
  describe) [[ -n ${LAST_TAG:-} ]] && echo "$LAST_TAG" ;;
  rev-list) echo "${COUNT:-5}" ;;
  rev-parse) echo abc123 ;;
esac
SCRIPT
  cat >gradlew <<'SCRIPT'
#!/usr/bin/env bash
echo "gradlew $*" >>calls
dir=app/build/outputs/apk/release
mkdir -p "$dir"
echo apk >"$dir/app-release.apk"
name=0.1.0
if [[ $2 == -PpreviewNumber=* ]]; then name+="-rc.${2#*=}"; fi
jq -n --arg name "${APK_VERSION:-$name}" '{
  applicationId: "com.garulf.lightstream",
  elements: [{outputFile: "app-release.apk", versionName: $name}]
}' >"$dir/output-metadata.json"
SCRIPT
  cat >sdk/build-tools/36/apksigner <<'SCRIPT'
#!/usr/bin/env bash
echo "${LABEL:-Signer #1} certificate SHA-256 digest: ${SIGNER:-$TV_SIGNING_SHA256}"
SCRIPT
  cat >gh <<'SCRIPT'
#!/usr/bin/env bash
echo "gh $*" >>calls
case "$2 $4" in
  'view --json')
    if [[ $5 == isDraft ]]; then
      echo "${DRAFT:-true}"
    else
      [[ $5 == isDraft,assets && -f uploads ]] || exit 1
      jq -s '{isDraft:true, assets:.}' uploads
    fi
    ;;
  'upload '*)
    for asset in "$4" "$5"; do
      digest="$(sha256sum "$asset")"
      jq -n --arg file "${asset##*/}" --arg hash "${HASH:-${digest%% *}}" \
        '{name:$file,state:"uploaded",digest:("sha256:" + $hash)}' >>uploads
    done
    ;;
esac
SCRIPT
  chmod +x git gh gradlew sdk/build-tools/36/apksigner
}

@test "publishes a verified stable draft, then retires the preview" {
  run "$release" 0.1.0
  [ "$status" -eq 0 ]
  grep -q 'gh release edit v0.1.0 --draft=false --latest$' calls
  grep -q 'gh release delete release-preview' calls
  (cd build/release/0.1.0 && sha256sum -c SHA256SUMS)
}

@test "first preview can be built before the first tag" {
  LABEL='V3.0 Signer:' run "$release" --preview
  [ "$status" -eq 0 ]
  grep -q 'git rev-list --count HEAD$' calls
  grep -q 'gh release create release-preview --draft --prerelease' calls
  grep -q 'gh release edit release-preview --draft=false --latest=false' calls
  grep -q 'light-stream-0.1.0-rc.5.apk' build/release/0.1.0-rc.5/SHA256SUMS
}

@test "subsequent previews count commits since the last stable tag" {
  LAST_TAG=v0.0.9 run "$release" --preview
  [ "$status" -eq 0 ]
  grep -q 'git rev-list --count v0.0.9..HEAD' calls
  COUNT=1000 run "$release" --preview
  [ "$status" -ne 0 ]
}

@test "rejects an unexpected version and refuses to overwrite published releases" {
  run "$release" 0.2.0
  [ "$status" -ne 0 ]
  DRAFT=false run "$release" 0.1.0
  [ "$status" -ne 0 ]
  ! grep -q gradlew calls
}

@test "fails closed on a missing key, wrong signer or wrong APK version" {
  ANDROID_USER_HOME='' run "$release" 0.1.0
  [ "$status" -ne 0 ]
  SIGNER=bad run "$release" 0.1.0
  [ "$status" -ne 0 ]
  APK_VERSION=1.0.0 run "$release" 0.1.0
  [ "$status" -ne 0 ]
  ! grep -q 'gh release upload' calls
}

@test "keeps the draft unpublished when an uploaded asset differs" {
  HASH=bad run "$release" 0.1.0
  [ "$status" -ne 0 ]
  grep -q 'gh release upload' calls
  ! grep -q 'gh release edit' calls
}
