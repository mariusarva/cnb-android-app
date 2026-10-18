#!/bin/sh
set -eu

apk_path="${1:?APK path is required}"
variant="${2:?variant is required}"
expected_package="top.maimaioo.cnbapp.android"

if [ ! -f "$apk_path" ]; then
  echo "${variant} APK 不存在: $apk_path" >&2
  exit 1
fi
command -v aapt >/dev/null 2>&1 || {
  echo "aapt is required to inspect APK metadata" >&2
  exit 1
}
command -v unzip >/dev/null 2>&1 || {
  echo "unzip is required to inspect APK contents" >&2
  exit 1
}

verify_signing=false
if [ "$variant" = "release" ] || [ "${CNB_VERIFY_STABLE_SIGNING:-false}" = "true" ]; then
  verify_signing=true
fi

if [ "$verify_signing" = "true" ]; then
  command -v apksigner >/dev/null 2>&1 || {
    echo "apksigner is required to verify the ${variant} signing certificate" >&2
    exit 1
  }
  expected_cert="${CNB_SIGNING_CERT_SHA256:-}"
  expected_cert="$(printf '%s' "$expected_cert" | tr -d ':[:space:]' | tr '[:upper:]' '[:lower:]')"
  [ -n "$expected_cert" ] || {
    echo "CNB_SIGNING_CERT_SHA256 is required for stable APK signing verification" >&2
    exit 1
  }
  signing_output="$(apksigner verify --print-certs "$apk_path" 2>&1)" || {
    echo "${variant} APK 的 Android 签名校验失败" >&2
    printf '%s\n' "$signing_output" >&2
    exit 1
  }
  actual_cert="$(printf '%s\n' "$signing_output" \
    | sed -n 's/.*SHA-256 digest: //p' \
    | head -n 1 \
    | tr -d ':[:space:]' \
    | tr '[:upper:]' '[:lower:]')"
  [ -n "$actual_cert" ] || {
    echo "${variant} APK 没有可读取的签名证书" >&2
    exit 1
  }
  [ "$actual_cert" = "$expected_cert" ] || {
    echo "${variant} APK 签名证书不匹配，禁止上传可能无法覆盖安装的 APK" >&2
    echo "期望证书: $expected_cert" >&2
    echo "实际证书: $actual_cert" >&2
    exit 1
  }
  echo "Stable ${variant} signing verified: ${actual_cert}"
fi

badging_output="$(aapt dump badging "$apk_path" 2>&1)" || {
  echo "无法读取 ${variant} APK 元数据: $apk_path" >&2
  printf '%s\n' "$badging_output" >&2
  exit 1
}
package_name="$(printf '%s\n' "$badging_output" | sed -n "s/^package: name='\([^']*\)'.*/\1/p" | head -n 1)"
actual_version_code="$(printf '%s\n' "$badging_output" | sed -n "s/^package:.*versionCode='\([^']*\)'.*/\1/p" | head -n 1)"
actual_version_name="$(printf '%s\n' "$badging_output" | sed -n "s/^package:.*versionName='\([^']*\)'.*/\1/p" | head -n 1)"
if [ -z "$package_name" ]; then
  echo "无法从 ${variant} APK 元数据解析包名: $apk_path" >&2
  printf '%s\n' "$badging_output" >&2
  exit 1
fi
if [ "$package_name" != "$expected_package" ]; then
  echo "${variant} APK 包名不匹配，期望 $expected_package，实际 $package_name" >&2
  exit 1
fi

if [ "$variant" = "release" ]; then
  expected_version_code="${CNB_VERSION_CODE:-}"
  expected_version_name="${CNB_VERSION_NAME:-}"
  update_channel="${CNB_UPDATE_CHANNEL:-}"
  [ -n "$expected_version_code" ] && [ -n "$expected_version_name" ] || {
    echo "Release APK 校验需要 CNB_VERSION_CODE 和 CNB_VERSION_NAME" >&2
    exit 1
  }
  case "$update_channel" in
    alpha|release) ;;
    *) echo "CNB_UPDATE_CHANNEL 必须是 alpha 或 release" >&2; exit 1 ;;
  esac
  [ "$actual_version_code" = "$expected_version_code" ] || {
    echo "APK versionCode 不匹配，期望 $expected_version_code，实际 ${actual_version_code:-缺失}" >&2
    exit 1
  }
  [ "$actual_version_name" = "$expected_version_name" ] || {
    echo "APK versionName 不匹配，期望 $expected_version_name，实际 ${actual_version_name:-缺失}" >&2
    exit 1
  }
  if [ "$update_channel" = "alpha" ]; then
    printf '%s' "$expected_version_name" | grep -Eq '^[0-9]+\.[0-9]+\.[0-9]+-alpha\.[0-9]+$' || {
      echo "Alpha versionName 必须使用 X.Y.Z-alpha.N 格式" >&2
      exit 1
    }
  else
    printf '%s' "$expected_version_name" | grep -Eq '^[0-9]+\.[0-9]+\.[0-9]+$' || {
      echo "Release versionName 必须与 vX.Y.Z tag 对应" >&2
      exit 1
    }
  fi
fi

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

# 校验实际构建配置，并检查 APK 字节，防止旧域名以残留常量进入新版本。
service_url="$(sed -n 's/.*CNB_APP_SERVICE_BASE_URL = "\([^"]*\)".*/\1/p' "$build_config" | head -n 1)"
(
  unset APP_SERVICE_BASE_URL
  CNB_APP_SERVICE_BASE_URL="$service_url"
  . ./.cnb/resolve-app-service-url.sh
) || exit 1
if unzip -p "$apk_path" 'classes*.dex' | LC_ALL=C grep -aiF 'auth.maimaioo.top' >/dev/null; then
  echo 'APK 中残留已停用的旧服务域名，禁止发布' >&2
  exit 1
fi
echo 'App Service 地址与 APK 旧域名残留检查通过'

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

echo "Verified $variant APK: $apk_path ($package_name $actual_version_name/$actual_version_code)"
