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

# 校验「BuildConfig 里真正内联的 client_id 不是占位符」。
#
# 为什么不 grep dex：OAuthManager.kt 里有一处
#   config.clientId == PLACEHOLDER_CLIENT_ID
# 的哨兵比较，那个 "YOUR_CLIENT_ID" 常量**无论注入成功与否都会合法地留在 dex
# 字符串表里**。所以「dex 里出现 YOUR_CLIENT_ID」永远为真，用它做判据必然误报
# —— 之前的实现就是这样把已经注入成功的包判成了失败。
#
# 改为读打包产物里真正的 BuildConfig.java（AGP 生成的最终值），
# 直接比对字段的值。这是唯一能区分「真值」与「占位符」的位置。
generated_build_config() {
  for candidate in \
    "app/build/generated/source/buildConfig/${variant}/top/maimaioo/cnbapp/android/BuildConfig.java" \
    "app/build/generated/source/buildConfig/debug/top/maimaioo/cnbapp/android/BuildConfig.java"; do
    if [ -f "$candidate" ]; then
      printf '%s' "$candidate"
      return 0
    fi
  done
  return 1
}

assert_client_id_injected() {
  build_config="$(generated_build_config)" || {
    echo "找不到 BuildConfig.java，无法校验 client_id 注入情况" >&2
    echo "请在打包 stage 保留 app/build/generated 产物" >&2
    exit 1
  }

  actual="$(sed -n 's/.*CNB_OAUTH_CLIENT_ID = "\([^"]*\)".*/\1/p' "$build_config" | head -n 1)"

  if [ -z "$actual" ]; then
    echo "BuildConfig.java 中没有 CNB_OAUTH_CLIENT_ID 字段: $build_config" >&2
    exit 1
  fi

  if [ "$actual" = "$placeholder_client_id" ]; then
    cat >&2 <<'MSG'
BuildConfig.CNB_OAUTH_CLIENT_ID is still the placeholder YOUR_CLIENT_ID.
打包阶段没有拿到真实 client_id，checklist：
  1. .cnb.yml 的打包 stage 是否先 source 了 ./.cnb/resolve-build-env.sh
  2. 密钥仓库 env.cnbapp.yml 是否声明了 allow_slugs 允许本仓库引用
     （未声明时代码只认密钥仓库管理员/负责人触发的流水线）
  3. imports 的引用路径是否可解析（先看 ci-tests 日志里打印的可见变量名）
MSG
    exit 1
  fi

  # 只打印长度，不外泄值
  echo "BuildConfig.CNB_OAUTH_CLIENT_ID 已注入（长度 ${#actual}）"
}
assert_client_id_injected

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
