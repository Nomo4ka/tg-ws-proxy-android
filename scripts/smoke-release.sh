#!/usr/bin/env bash
# Only for disposable Linux CI runners. Never install on a user's connected phone.
set -euo pipefail
[[ ${GITHUB_ACTIONS:-} == true && ${RUNNER_OS:-} == Linux ]]
apk=${1:?Supply unsigned release APK}
code=${2:?Supply release version code}
tools="$ANDROID_HOME/build-tools/$BUILD_TOOLS_VERSION"
work=$(mktemp -d "$RUNNER_TEMP/launch-XXXXXXXX")
export ANDROID_AVD_HOME="$work/avd"
mkdir "$ANDROID_AVD_HOME"
image='system-images;android-31;google_apis;x86_64'
serial=emulator-5554
adb_ci() { timeout 60 "$ANDROID_HOME/platform-tools/adb" -s "$serial" "$@"; }
skip() {
  echo "::warning::Android launch check skipped. $1"
  echo "Android launch check skipped. $1" >> "$GITHUB_STEP_SUMMARY"
  exit 0
}

# Report unavailable test infrastructure separately from application failures.
[[ -c /dev/kvm ]] || skip 'KVM is unavailable'
if [[ ! -w /dev/kvm ]]; then
  sudo -n setfacl -m "u:$(id -un):rw" /dev/kvm || {
    sudo -n chgrp "$(id -gn)" /dev/kvm && sudo -n chmod g+rw /dev/kvm
  } || skip 'KVM is inaccessible'
fi
timeout 240 sdkmanager --install emulator "$image" || skip 'SDK image installation failed'
timeout 45 avdmanager create avd --name tgws_ci --package "$image" --device pixel <<< no ||
  skip 'Could not create the virtual device'
"$ANDROID_HOME/emulator/emulator" -avd tgws_ci -port 5554 -no-window -no-snapshot \
  -no-boot-anim -no-audio -gpu swiftshader_indirect -no-metrics >"$work/emulator.log" 2>&1 &
vm=$!
trap 'kill "$vm" 2>/dev/null || true' EXIT
deadline=$((SECONDS + 180))
until [[ $(adb_ci shell getprop sys.boot_completed 2>/dev/null | tr -d '\r') == 1 ]]; do
  if ! kill -0 "$vm" 2>/dev/null || (( SECONDS >= deadline )); then
    tail -n 12 "$work/emulator.log"
    skip 'Emulator did not boot'
  fi
  sleep 3
done
abis=$(adb_ci shell getprop ro.product.cpu.abilist)
[[ $abis == *arm64-v8a* || $abis == *armeabi-v7a* ]] || skip "No ARM translation in $abis"
adb_ci shell wm dismiss-keyguard

# These temporary copies never leave the build job. Publishing signs the untouched
# unsigned artifact in a separate job with no repository code checked out.
keytool -genkeypair -keystore "$work/test.p12" -storetype PKCS12 -storepass disposable \
  -alias test -keyalg RSA -keysize 2048 -validity 2 -dname 'CN=CI test only' -noprompt
sign_copy() {
  "$tools/apksigner" sign --ks "$work/test.p12" --ks-pass pass:disposable \
    --v4-signing-enabled false --out "$2" "$1"
}
sign_copy "$apk" "$work/current.apk"

# A fixed known-good baseline makes the update exercise repeatable across tags.
url=https://github.com/Nomo4ka/tg-ws-proxy-android/releases/download/v1.2.6-local/tg-ws-proxy-local-1.2.6-universal.apk
digest=da309b797ceadbd5ee62c308adf7a63e3e712eec13f9a4fac858322eb7715b3e
args=()
if curl -fsSL --proto '=https' --max-time 30 "$url" -o "$work/base.apk"; then
  echo "$digest  $work/base.apk" | sha256sum --check
  sign_copy "$work/base.apk" "$work/previous.apk"
  args+=("$work/previous.apk")
else
  echo '::warning::1.2.6 unavailable. Only a fresh install will be tested.'
fi
node scripts/launch-check.mjs "$serial" "$work/current.apk" "$code" "${args[@]}"
