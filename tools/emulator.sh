#!/usr/bin/env bash
set -euo pipefail
export PATH="$ANDROID_HOME/emulator:$ANDROID_HOME/platform-tools:$ANDROID_HOME/cmdline-tools/latest/bin:$PATH"
sudo chmod 666 /dev/kvm
export ANDROID_USER_HOME="$HOME/.android"
export ANDROID_AVD_HOME="$ANDROID_USER_HOME/avd"
export ANDROID_EMULATOR_HOME="$ANDROID_USER_HOME"
mkdir -p "$ANDROID_AVD_HOME"
image="system-images;android-34;default;x86_64"
sdkmanager --install "$image" emulator > /tmp/bankai-sdk.log || { tail -20 /tmp/bankai-sdk.log; exit 1; }
echo no | avdmanager create avd -f -n bankai -k "$image" -d pixel_5 -p "$ANDROID_AVD_HOME/bankai.avd"
test -f "$ANDROID_AVD_HOME/bankai.avd/config.ini"
printf 'avd.ini.encoding=UTF-8\npath=%s\ntarget=android-34\n' "$ANDROID_AVD_HOME/bankai.avd" > "$ANDROID_AVD_HOME/bankai.ini"
emulator -list-avds
emulator -avd bankai -no-window -noaudio -no-snapshot -no-boot-anim -gpu software -memory 3072 -cores 2 > /tmp/bankai-emu.log 2>&1 &
pid=$!
trap 'adb emu kill >/dev/null 2>&1 || true' EXIT
for i in $(seq 1 120); do
  if ! kill -0 "$pid"; then tail -40 /tmp/bankai-emu.log; exit 1; fi
  if [[ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" == 1 ]]; then break; fi
  sleep 2
done
adb root
adb wait-for-device
adb shell input keyevent 82
adb shell wm size 720x1500
adb shell wm density 300
adb install -r "$APK"
python3 tools/anime_smoke.py
