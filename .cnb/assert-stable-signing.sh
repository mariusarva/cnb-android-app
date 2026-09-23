#!/bin/sh
set -eu

stage="${1:-CI 构建}"

if [ "${CNB_REQUIRE_STABLE_SIGNING:-false}" != "true" ]; then
  echo "$stage: 未启用固定 Android 签名，拒绝生成可分发 APK" >&2
  exit 1
fi

if [ -z "${CNB_SIGNING_KEYSTORE_PATH:-}" ] || [ ! -s "$CNB_SIGNING_KEYSTORE_PATH" ]; then
  echo "$stage: 固定签名 keystore 未注入或为空" >&2
  exit 1
fi

for variable in \
  CNB_SIGNING_STORE_PASSWORD \
  CNB_SIGNING_KEY_ALIAS \
  CNB_SIGNING_KEY_PASSWORD; do
  eval "value=\${$variable:-}"
  if [ -z "$value" ]; then
    echo "$stage: 固定签名变量不完整" >&2
    exit 1
  fi
done

unset value variable
