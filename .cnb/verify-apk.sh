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

# 打包时 CNB_OAUTH_CLIENT_ID 未注入的真实后果：BuildConfig 里会烙上占位符，
# 登录页会提示「应用未配置 client_id」。这里做最后一道拦截，确保不会把
# 无法登录的 APK 上传出去。
assert_no_placeholder() {
  if unzip -p "$apk_path" 'classes*.dex' | grep -a -q "$placeholder_client_id"; then
    cat >&2 <<'MSG'
APK contains placeholder YOUR_CLIENT_ID.
打包阶段没有拿到真实 client_id，checklist：
  1. .cnb.yml 的打包 stage 是否先 source 了 ./.cnb/resolve-build-env.sh
  2. 密钥仓库 env.cnbapp.yml 是否声明了 allow_slugs 允许本仓库引用
     （未声明时代码只认密钥仓库管理员/负责人触发的流水线）
  3. imports 的引用路径是否可解析（先看 ci-tests 日志里打印的可见变量名）
MSG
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
