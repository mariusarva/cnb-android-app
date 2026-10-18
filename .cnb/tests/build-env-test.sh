#!/bin/sh
# 隔离环境，验证统一服务地址、旧配置兼容和无效输入；不请求真实服务。
set -eu

script_dir="$(CDPATH='' cd -- "$(dirname -- "$0")/.." && pwd)"
test_root="$(mktemp -d "${TMPDIR:-/tmp}/cnb-build-env-test.XXXXXX")"
trap 'rm -rf "$test_root"' EXIT HUP INT TERM

resolve() {
  env -i PATH="$PATH" CNB_ENV_STAGE=build-env-test ANDROID_APP_ID=fixture-app "$@" \
    "$test_shell" -eu -c '
      . "$1"
      sh -eu -c '\''printf "%s\n" "$CNB_AUTH_SERVICE_BASE_URL" "$CNB_UPDATE_API_BASE_URL" "${CNB_APP_SERVICE_BASE_URL:-}"'\''
    ' build-env-test "$script_dir/resolve-build-env.sh" > "$test_root/output.txt" 2>&1
}

assert_success() {
  label="$1"; expected_auth="$2"; expected_update="$3"; expected_shared="$4"
  shift 4
  if ! resolve "$@"; then
    cat "$test_root/output.txt" >&2
    echo "FAIL: $test_shell $label" >&2
    exit 1
  fi
  expected="$(printf '%s\n' "$expected_auth" "$expected_update" "$expected_shared")"
  actual="$(cat "$test_root/output.txt")"
  [ "$actual" = "$expected" ] || {
    echo "FAIL: $test_shell $label resolved unexpected addresses" >&2
    exit 1
  }
  echo "PASS: $test_shell $label"
}

assert_failure() {
  label="$1"; diagnostic="$2"; shift 2
  if resolve "$@"; then
    echo "FAIL: $test_shell $label unexpectedly accepted invalid config" >&2
    exit 1
  fi
  grep -Fq "$diagnostic" "$test_root/output.txt" || {
    cat "$test_root/output.txt" >&2
    echo "FAIL: $test_shell $label missing diagnostic" >&2
    exit 1
  }
  echo "PASS: $test_shell $label"
}

for test_shell in sh dash bash; do
  command -v "$test_shell" >/dev/null 2>&1 || continue
  assert_success unified-only https://app.example/api/ https://app.example/api/ https://app.example/api/ \
    APP_SERVICE_BASE_URL=https://app.example/api
  assert_success prefixed-unified https://app.example/ https://app.example/ https://app.example/ \
    CNB_APP_SERVICE_BASE_URL=https://app.example/
  assert_success unified-overrides-legacy https://app.example/ https://app.example/ https://app.example/ \
    APP_SERVICE_BASE_URL=https://app.example \
    AUTH_SERVICE_BASE_URL=https://old-auth.example UPDATE_API_BASE_URL=https://old-update.example \
    CNB_AUTH_SERVICE_BASE_URL=https://stale-auth.example CNB_UPDATE_API_BASE_URL=https://stale-update.example
  assert_success shared-config-priority https://app.example/ https://app.example/ https://app.example/ \
    APP_SERVICE_BASE_URL=https://app.example CNB_APP_SERVICE_BASE_URL=https://stale.example
  assert_success legacy-pair https://auth.example/ https://update.example/ '' \
    AUTH_SERVICE_BASE_URL=https://auth.example UPDATE_API_BASE_URL=https://update.example
  assert_success legacy-prefixed https://auth.example/ https://update.example/ '' \
    CNB_AUTH_SERVICE_BASE_URL=https://auth.example CNB_UPDATE_API_BASE_URL=https://update.example
  assert_success legacy-broker-alias https://auth.example/ https://update.example/ '' \
    BROKER_BASE_URL=https://auth.example UPDATE_API_BASE_URL=https://update.example
  assert_success empty-unified-fallback https://auth.example/ https://update.example/ '' \
    APP_SERVICE_BASE_URL='' AUTH_SERVICE_BASE_URL=https://auth.example UPDATE_API_BASE_URL=https://update.example
  assert_success public-unified https://app.example/ https://app.example/ https://app.example/ \
    OAUTH_MODE=public_client OAUTH_CLIENT_ID=fixture-public-client APP_SERVICE_BASE_URL=https://app.example
  assert_success public-legacy https://update.example/ https://update.example/ '' \
    OAUTH_MODE=public_client OAUTH_CLIENT_ID=fixture-public-client UPDATE_API_BASE_URL=https://update.example
  assert_failure invalid-unified 'APP_SERVICE_BASE_URL 必须使用 HTTPS' \
    APP_SERVICE_BASE_URL=http://invalid.example \
    AUTH_SERVICE_BASE_URL=https://auth.example UPDATE_API_BASE_URL=https://update.example
  assert_failure missing-address '未找到 APP_SERVICE_BASE_URL'
  assert_failure missing-legacy-broker 'Broker 模式未找到 APP_SERVICE_BASE_URL' \
    UPDATE_API_BASE_URL=https://update.example
  assert_failure invalid-legacy 'UPDATE_API_BASE_URL 必须使用 HTTPS' \
    AUTH_SERVICE_BASE_URL=https://auth.example UPDATE_API_BASE_URL=http://invalid.example
done
