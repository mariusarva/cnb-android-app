#!/bin/sh
set -eu

apk_path="${1:?APK path is required}"

if [ ! -f "$apk_path" ]; then
  echo "待签名 APK 不存在: $apk_path" >&2
  exit 1
fi
command -v apksigner >/dev/null 2>&1 || {
  echo "apksigner is required to sign the APK" >&2
  exit 1
}

if apksigner verify "$apk_path" >/dev/null 2>&1; then
  echo "APK 已存在有效 Android 签名: $apk_path"
  exit 0
fi

keystore_path="${CNB_SIGNING_KEYSTORE_PATH:-}"
key_alias="${CNB_SIGNING_KEY_ALIAS:-}"
if [ -z "$keystore_path" ] || [ ! -s "$keystore_path" ] || [ -z "$key_alias" ] || \
  [ -z "${CNB_SIGNING_STORE_PASSWORD:-}" ] || [ -z "${CNB_SIGNING_KEY_PASSWORD:-}" ]; then
  echo "APK 未签名且固定签名变量不完整，无法补签" >&2
  exit 1
fi

apk_dir=$(dirname -- "$apk_path")
apk_name=$(basename -- "$apk_path")
temp_dir=$(mktemp -d "$apk_dir/.cnb-apk-signing.XXXXXX")
signed_path="$temp_dir/$apk_name"

cleanup() {
  rm -f -- "$signed_path"
  rmdir -- "$temp_dir" 2>/dev/null || true
}
trap cleanup EXIT

apksigner sign \
  --ks "$keystore_path" \
  --ks-key-alias "$key_alias" \
  --ks-pass env:CNB_SIGNING_STORE_PASSWORD \
  --key-pass env:CNB_SIGNING_KEY_PASSWORD \
  --out "$signed_path" \
  "$apk_path"

mv "$signed_path" "$apk_path"
echo "APK 已使用受控固定签名完成签名: $apk_path"
