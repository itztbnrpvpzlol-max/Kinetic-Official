#!/usr/bin/env bash
set -euo pipefail

REPO="https://github.com/itztbnrpvpzlol-max/Kinetic-Official.git"
BRANCH="feature/accounts-auth"
ROOT="/opt/kinetic"
SDK="/opt/android-sdk"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

if [[ $EUID -ne 0 ]]; then echo "Run as root."; exit 1; fi
if [[ ! -f "$ROOT/server/.env" ]]; then
  echo "Missing $ROOT/server/.env. Existing Kinetic production configuration must be preserved."
  exit 1
fi

echo "== 1/8 Download Kinetic source =="
git clone --depth 1 --branch "$BRANCH" "$REPO" "$TMP/repo"

echo "== 2/8 Update server without replacing .env =="
mkdir -p "$ROOT/server"
rsync -a --exclude='.env' "$TMP/repo/server/" "$ROOT/server/"
chown -R kinetic:kinetic "$ROOT/server"
chmod 640 "$ROOT/server/.env"
cd "$ROOT/server"
runuser -u kinetic -- npm install --omit=dev

echo "== 3/8 Install Android build/runtime dependencies =="
apt-get update
DEBIAN_FRONTEND=noninteractive apt-get install -y openjdk-17-jdk-headless unzip curl wget git rsync build-essential pkg-config nasm yasm gnupg libc6 libstdc++6 libgcc-s1 libpulse0 libnss3 libx11-6 libxcb1 libxcomposite1 libxcursor1 libxi6 libxrender1 libxtst6 libxrandr2 libasound2
mkdir -p "$SDK/cmdline-tools"
if [[ ! -x "$SDK/cmdline-tools/latest/bin/sdkmanager" ]]; then
  wget -q https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip -O "$TMP/cmdline-tools.zip"
  mkdir -p "$TMP/cmdline-tools"
  unzip -q "$TMP/cmdline-tools.zip" -d "$TMP/cmdline-tools"
  rm -rf "$SDK/cmdline-tools/latest"
  mv "$TMP/cmdline-tools/cmdline-tools" "$SDK/cmdline-tools/latest"
fi
export ANDROID_HOME="$SDK"
export ANDROID_SDK_ROOT="$SDK"
export PATH="$SDK/cmdline-tools/latest/bin:$SDK/platform-tools:$SDK/emulator:$PATH"
yes | sdkmanager --licenses >/dev/null
sdkmanager "platform-tools" "platforms;android-36" "build-tools;36.0.0" "emulator" "system-images;android-35;google_apis;x86_64" "cmake;3.22.1" "ndk;26.1.10909125"

echo "== 4/8 Create headless Android device =="
if ! avdmanager list avd | grep -q "Name: KineticRender"; then
  echo "no" | avdmanager create avd --name KineticRender --package "system-images;android-35;google_apis;x86_64" --device "pixel_6" --force
fi
mkdir -p "$HOME/.android"
touch "$HOME/.android/repositories.cfg"

echo "== 5/8 Build native media and effects libraries for x86_64 =="
export ANDROID_NDK_HOME="$SDK/ndk/26.1.10909125"
export ANDROID_NDK_ROOT="$ANDROID_NDK_HOME"
export PATH="$HOME/.cargo/bin:$PATH"
cd "$TMP/repo"
bash app/src/main/cpp/build-ffmpeg-android.sh x86_64
if ! command -v rustup >/dev/null 2>&1; then
  curl --proto '=https' --tlsv1.2 -sSf https://sh.rustup.rs | sh -s -- -y --profile minimal
fi
source "$HOME/.cargo/env"
rustup toolchain install stable --profile minimal
rustup default stable
rustup target add x86_64-linux-android
command -v cargo-ndk >/dev/null 2>&1 || cargo install cargo-ndk --locked
cd "$TMP/repo/native/effectcraft-android"
cargo ndk -t x86_64 --platform 26 -o "$TMP/repo/app/src/main/jniLibs" build --release --locked
cd "$TMP/repo"
GRADLE_VERSION=8.11.1
if [[ ! -x /opt/gradle-$GRADLE_VERSION/bin/gradle ]]; then
  wget -q "https://services.gradle.org/distributions/gradle-$GRADLE_VERSION-bin.zip" -O "$TMP/gradle.zip"
  unzip -q "$TMP/gradle.zip" -d /opt
fi
export JAVA_HOME="$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")"
"/opt/gradle-$GRADLE_VERSION/bin/gradle" --no-daemon :app:assembleDebug

echo "== 6/8 Install and start the emulator =="
chmod +x "$ROOT/server/deploy/start-android-emulator.sh"
install -m 644 "$ROOT/server/deploy/kinetic-android-emulator.service" /etc/systemd/system/kinetic-android-emulator.service
systemctl daemon-reload
systemctl enable --now kinetic-android-emulator.service
for i in $(seq 1 120); do
  if "$SDK/platform-tools/adb" get-state >/dev/null 2>&1 && "$SDK/platform-tools/adb" shell getprop sys.boot_completed 2>/dev/null | grep -q 1; then break; fi
  sleep 5
done
"$SDK/platform-tools/adb" install -r "$TMP/repo/app/build/outputs/apk/debug/app-debug.apk"

echo "== 7/8 Install worker service =="
install -m 644 "$ROOT/server/deploy/kinetic-render-worker.service" /etc/systemd/system/kinetic-render-worker.service
systemctl daemon-reload
systemctl enable --now kinetic-render-worker.service
systemctl restart kinetic-api.service

echo "== 8/8 Verify =="
curl -fsS http://127.0.0.1:8091/health
echo
systemctl --no-pager --full status kinetic-android-emulator.service kinetic-render-worker.service
echo
echo "Kinetic cloud rendering deployment installed."
