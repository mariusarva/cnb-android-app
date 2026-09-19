#!/bin/sh
set -eu

apk_path="${1:?APK path is required}"
variant="${2:?variant is required}"
expected_package="top.maimaioo.cnbapp.android"
placeholder_client_id="YOUR_CLIENT_ID"

test -f "$apk_path"
command -v aapt >/dev/null 2>&1 || {
  echo "aapt is required to inspect APK metadata" >&2
  exit 1
}
command -v unzip >/dev/null 2>&1 || {
  echo "unzip is required to inspect APK contents" >&2
  exit 1
}

package_name="$(aapt dump badging "$apk_path" | sed -n "s/^package: name='\([^']*\)'.*/\1/p" | head -n 1)"
test "$package_name" = "$expected_package"

# BuildConfig 内联的常量不会留在 dex 字符串表，需要用 aapt 反汇编 dex 才能读到。
# 这里用 grep 兜底：命中占位符即说明构建环境没有注入真实 client_id。
assert_no_placeholder() {
  if unzip -p "$apk_path" 'classes*.dex' | grep -a -q "$placeholder_client_id"; then
    echo "APK contains placeholder $placeholder_client_id;" >&2
    echo "说明打包时 CNB_OAUTH_CLIENT_ID 未注入，请检查 .cnb.yml 各 stage 的环境变量映射。" >&2
    exit 1
  fi
}
assert_no_placeholder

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
