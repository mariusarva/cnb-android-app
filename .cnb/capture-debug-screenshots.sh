#!/bin/sh
set -eu

device_serial="${1:?Android device serial is required}"
output_dir="${2:?Output directory is required}"
package_name="top.maimaioo.cnbapp.android"
debug_activity="top.maimaioo.cnbapp.android.debug.ScreenshotActivity"

mkdir -p "$output_dir"

capture_main() {
  adb -s "$device_serial" shell am force-stop "$package_name"
  adb -s "$device_serial" shell am start -W -n "$package_name/.MainActivity" >/dev/null
  sleep 2
  adb -s "$device_serial" exec-out screencap -p > "$output_dir/01-login.png"
}

capture_debug() {
  page="$1"
  filename="$2"
  adb -s "$device_serial" shell am force-stop "$package_name"
  adb -s "$device_serial" shell am start -W -n "$package_name/$debug_activity" --es page "$page" >/dev/null
  sleep 1
  adb -s "$device_serial" exec-out screencap -p > "$output_dir/$filename"
}

adb -s "$device_serial" shell settings put system accelerometer_rotation 0
adb -s "$device_serial" shell settings put system user_rotation 0
adb -s "$device_serial" shell input keyevent KEYCODE_WAKEUP
adb -s "$device_serial" shell wm dismiss-keyguard

capture_main
capture_debug home 02-debug-home.png
capture_debug repos 03-debug-repositories.png
capture_debug issues 04-debug-issues.png
capture_debug issue-detail 05-debug-issue-detail.png
capture_debug builds 06-debug-builds.png
capture_debug profile 07-debug-profile.png
