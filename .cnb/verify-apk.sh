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
command -v unzip >/dev/null 2>&1 || {
  echo "unzip is required to inspect APK contents" >&2
  exit 1
}

if [ "$variant" = "debug" ] && [ "${CNB_VERIFY_STABLE_SIGNING:-false}" = "true" ]; then
  command -v apksigner >/dev/null 2>&1 || {
    echo "apksigner is required to verify the stable Debug signing certificate" >&2
    exit 1
  }
  expected_cert="${CNB_SIGNING_CERT_SHA256:-}"
  expected_cert="$(printf '%s' "$expected_cert" | tr -d ':[:space:]' | tr '[:upper:]' '[:lower:]')"
  [ -n "$expected_cert" ] || {
    echo "CNB_SIGNING_CERT_SHA256 is required for stable Debug signing verification" >&2
    exit 1
  }
  actual_cert="$(apksigner verify --print-certs "$apk_path" 2>&1 \
    | sed -n 's/.*SHA-256 digest: //p' \
    | head -n 1 \
    | tr -d ':[:space:]' \
    | tr '[:upper:]' '[:lower:]')"
  [ -n "$actual_cert" ] || {
    echo "Debug APK 没有可读取的签名证书" >&2
    exit 1
  }
  [ "$actual_cert" = "$expected_cert" ] || {
    echo "Debug APK 签名证书不匹配，禁止上传可能无法覆盖安装的 APK" >&2
    exit 1
  }
  echo "Stable Debug signing verified: ${actual_cert}"
fi

package_name="$(aapt dump badging "$apk_path" | sed -n "s/^package: name='\([^']*\)'.*/\1/p" | head -n 1)"
test "$package_name" = "$expected_package"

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

assert_oauth_configuration() {
  build_config="$(generated_build_config)" || {
    echo "找不到 BuildConfig.java，无法校验 OAuth 模式" >&2
    echo "请在打包 stage 保留 app/build/generated 产物" >&2
    exit 1
  }

  mode="$(sed -n 's/.*CNB_OAUTH_MODE = "\([^"]*\)".*/\1/p' "$build_config" | head -n 1)"
  app_id="$(sed -n 's/.*CNB_APP_ID = "\([^"]*\)".*/\1/p' "$build_config" | head -n 1)"
  actual="$(sed -n 's/.*CNB_OAUTH_CLIENT_ID = "\([^"]*\)".*/\1/p' "$build_config" | head -n 1)"
  if [ -z "$mode" ] || [ -z "$app_id" ] || ! grep -q 'CNB_OAUTH_CLIENT_ID' "$build_config"; then
    echo "BuildConfig.java 中缺少 OAuth 配置字段: $build_config" >&2
    exit 1
  fi
  case "$app_id" in
    build-cache-placeholder|*[!A-Za-z0-9._-]*)
      echo "BuildConfig.java 中的 CNB_APP_ID 无效: $build_config" >&2
      exit 1
      ;;
  esac
  if grep -q 'CNB_OAUTH_CLIENT_SECRET' "$build_config"; then
    echo "BuildConfig.java 不得包含 CNB_OAUTH_CLIENT_SECRET" >&2
    exit 1
  fi

  case "$mode" in
    broker)
      if [ -n "$actual" ]; then
        echo "Broker APK 不得包含 CNB_OAUTH_CLIENT_ID" >&2
        exit 1
      fi
      echo "OAuth mode=broker；CNB client_id 未进入 APK"
      ;;
    public_client)
      if [ -z "$actual" ]; then
        echo "public_client APK 缺少公开 CNB_OAUTH_CLIENT_ID" >&2
        exit 1
      fi
      echo "OAuth mode=public_client；公开 client_id 已注入（长度 ${#actual}）"
      ;;
    *)
      echo "不支持的 BuildConfig.CNB_OAUTH_MODE=$mode" >&2
      exit 1
      ;;
  esac
}
assert_oauth_configuration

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
