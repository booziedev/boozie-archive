#!/usr/bin/env bash
# Installs the built APK on the CI emulator, launches it, and records what
# happened: screenshots, the app's log, and whether it is still alive. Fails
# on a crash at start-up — the failure a successful compile can't rule out
# (R8 stripping the native bridge, a missing class, a bad manifest).
set -u
APK="$1"
OUT="$2"
PKG=dev.boozie.archive
mkdir -p "$OUT"

adb install -r -g "$APK" || { echo "install failed"; exit 1; }
adb logcat -c
adb shell am start -W -n "$PKG/.MainActivity"
sleep 12
adb exec-out screencap -p > "$OUT/01-launch.png"
sleep 8
adb exec-out screencap -p > "$OUT/02-after-20s.png"

# Show the address field (tap "Use a different archive address" is not
# needed: the field appears on its own if the archive can't be reached).
adb logcat -d > "$OUT/logcat.txt"
adb logcat -d -s AndroidRuntime:E > "$OUT/crashes.txt"

PID=$(adb shell pidof "$PKG" | tr -d '\r')
echo "pid: ${PID:-none}"
if grep -q "FATAL EXCEPTION" "$OUT/logcat.txt" || [ -z "$PID" ]; then
  echo "::error::The app crashed or exited at start-up"
  grep -A40 "FATAL EXCEPTION" "$OUT/logcat.txt" | head -80
  exit 1
fi
echo "App is running."

# Artifacts aren't always reachable from where the build is reviewed, so the
# screenshots also go into the log, small, between markers.
for f in "$OUT"/*.png; do
  name=$(basename "$f" .png)
  convert "$f" -resize 360x -quality 70 "$OUT/$name.jpg" 2>/dev/null || continue
  echo "SHOT-BEGIN $name"; base64 -w0 "$OUT/$name.jpg"; echo; echo "SHOT-END $name"
done
echo "--- app log (warnings and errors) ---"
grep " $PID " "$OUT/logcat.txt" | grep -E " [WEF] " | grep -v "OpenGLRenderer\|EGL_emulation\|HWUI" | tail -40
