#!/usr/bin/env bash
set -euo pipefail
export ANDROID_HOME=/opt/android-sdk
export ANDROID_SDK_ROOT=/opt/android-sdk
export PATH="$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$ANDROID_HOME/cmdline-tools/latest/bin:$PATH"

if [[ ! -d "$ANDROID_HOME/avd/KineticRender.avd" ]]; then
  echo "KineticRender AVD is missing. Run the cloud-render installer first."
  exit 1
fi

if [[ -e /dev/kvm ]]; then
  ACCEL=(-accel on)
else
  echo "WARNING: /dev/kvm is unavailable; Android will use software CPU emulation."
  export ANDROID_I_WANT_MY_TCG=yes
  ACCEL=(-accel off)
fi

"$ANDROID_HOME/emulator/emulator" @KineticRender \
  -no-window -gpu swiftshader -no-audio -no-boot-anim \
  -no-snapshot -memory 4096 -cores 4 "${ACCEL[@]}" &
EMU_PID=$!
trap 'kill "$EMU_PID" 2>/dev/null || true; wait "$EMU_PID" 2>/dev/null || true' TERM INT

"$ANDROID_HOME/platform-tools/adb" wait-for-device
until "$ANDROID_HOME/platform-tools/adb" shell getprop sys.boot_completed 2>/dev/null | grep -q 1; do
  sleep 3
done
"$ANDROID_HOME/platform-tools/adb" shell settings put global window_animation_scale 0
"$ANDROID_HOME/platform-tools/adb" shell settings put global transition_animation_scale 0
"$ANDROID_HOME/platform-tools/adb" shell settings put global animator_duration_scale 0
wait "$EMU_PID"
