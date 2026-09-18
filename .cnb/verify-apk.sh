#!/bin/sh
set -eu

apk_path="${1:?APK path is required}"
variant="${2:?variant is required}"
expected_package="top.maimaioo.cnbapp.android"

test -f "$apk_path"
command -v aapt >/dev/null 2>&1 || {
  echo "aapt is required to inspect APK metadata" >&2
  exit 1
}

package_name="$(aapt dump badging "$apk_path" | sed -n "s/^package: name='\([^']*\)'.*/\1/p" | head -n 1)"
test "$package_name" = "$expected_package"

# 构建环境注入失败时 BuildConfig 会保留占位符，产出无法登录的 APK
if unzip -p "$apk_path" 'classes*.dex' | grep -a -q 'YOUR_CLIENT_ID'; then
  echo "APK contains placeholder CNB_OAUTH_CLIENT_ID; check .cnb/build-env/env.sh injection" >&2
  exit 1
fi

if [ "$variant" = "release" ]; then
  if unzip -l "$apk_path" | grep -q 'top/maimaioo/cnbapp/android/debug/ScreenshotActivity'; then
    echo "ScreenshotActivity must not be packaged in Release" >&2
    exit 1
  fi
  if aapt dump xmltree "$apk_path" AndroidManifest.xml | grep -q 'ScreenshotActivity'; then
    echo "ScreenshotActivity must not be declared in Release Manifest" >&2
    exit 1
  fi
fi

echo "Verified $variant APK: $apk_path ($package_name)"
