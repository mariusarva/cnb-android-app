#!/bin/sh
# 隔离环境验证唯一服务地址及旧域名拦截，不请求真实服务。
set -eu
script_dir="$(CDPATH='' cd -- "$(dirname -- "$0")/.." && pwd)"
test_root="$(mktemp -d "${TMPDIR:-/tmp}/cnb-build-env-test.XXXXXX")"
trap 'rm -rf "$test_root"' EXIT HUP INT TERM

resolve() {
  env -i PATH="$PATH" CNB_ENV_STAGE=build-env-test ANDROID_APP_ID=fixture-app "$@" \
    "$test_shell" -eu -c '
      cd "$2"
      . "$1"
      sh -eu -c '\''printf "%s\n" "$CNB_APP_SERVICE_BASE_URL"'\''
    ' build-env-test "$script_dir/resolve-build-env.sh" "$script_dir/.." > "$test_root/output.txt" 2>&1
}

assert_success() {
  label="$1"; expected="$2"; shift 2
  if ! resolve "$@"; then
    cat "$test_root/output.txt" >&2
    echo "FAIL: $test_shell $label" >&2; exit 1
  fi
  [ "$(cat "$test_root/output.txt")" = "$expected" ] || {
    echo "FAIL: $test_shell $label resolved unexpected address" >&2; exit 1
  }
  echo "PASS: $test_shell $label"
}

assert_failure() {
  label="$1"; diagnostic="$2"; shift 2
  if resolve "$@"; then
    echo "FAIL: $test_shell $label unexpectedly accepted invalid config" >&2; exit 1
  fi
  grep -Fq "$diagnostic" "$test_root/output.txt" || {
    cat "$test_root/output.txt" >&2
    echo "FAIL: $test_shell $label missing diagnostic" >&2; exit 1
  }
  echo "PASS: $test_shell $label"
}

for test_shell in sh dash bash; do
  command -v "$test_shell" >/dev/null 2>&1 || continue
  assert_success unified-only https://app.example/api/ APP_SERVICE_BASE_URL=https://app.example/api
  assert_success prefixed-unified https://app.example/ CNB_APP_SERVICE_BASE_URL=https://app.example/
  assert_success trailing-slashes https://app.example/ APP_SERVICE_BASE_URL=https://app.example///
  assert_success ignores-legacy https://app.example/ APP_SERVICE_BASE_URL=https://app.example \
    AUTH_SERVICE_BASE_URL=https://auth.maimaioo.top UPDATE_API_BASE_URL=https://auth.maimaioo.top \
    CNB_AUTH_SERVICE_BASE_URL=https://auth.maimaioo.top CNB_UPDATE_API_BASE_URL=https://auth.maimaioo.top
  assert_success shared-config-priority https://app.example/ \
    APP_SERVICE_BASE_URL=https://app.example CNB_APP_SERVICE_BASE_URL=https://stale.example
  assert_success public-unified https://app.example/ OAUTH_MODE=public_client \
    OAUTH_CLIENT_ID=fixture-public-client APP_SERVICE_BASE_URL=https://app.example
  assert_failure missing-address 'APP_SERVICE_BASE_URL is required'
  assert_failure legacy-no-fallback 'APP_SERVICE_BASE_URL is required' \
    AUTH_SERVICE_BASE_URL=https://auth.example UPDATE_API_BASE_URL=https://update.example
  assert_failure prefixed-legacy-no-fallback 'APP_SERVICE_BASE_URL is required' \
    CNB_AUTH_SERVICE_BASE_URL=https://auth.example CNB_UPDATE_API_BASE_URL=https://update.example
  assert_failure public-no-fallback 'APP_SERVICE_BASE_URL is required' OAUTH_MODE=public_client \
    OAUTH_CLIENT_ID=fixture-public-client UPDATE_API_BASE_URL=https://update.example
  assert_failure invalid-unified 'APP_SERVICE_BASE_URL 必须使用 HTTPS' APP_SERVICE_BASE_URL=http://invalid.example
  assert_failure retired-domain '已停用的旧域名' APP_SERVICE_BASE_URL=https://auth.maimaioo.top
  assert_failure retired-domain-case-port '已停用的旧域名' APP_SERVICE_BASE_URL=https://AUTH.maimaioo.top.:443/api
  assert_failure retired-prefixed '已停用的旧域名' CNB_APP_SERVICE_BASE_URL=https://auth.maimaioo.top
  assert_failure credentials '不能包含凭据' APP_SERVICE_BASE_URL=https://user:password@app.example
  assert_failure query '不含空白、查询或片段' APP_SERVICE_BASE_URL=https://app.example/?query
  assert_failure fragment '不含空白、查询或片段' APP_SERVICE_BASE_URL=https://app.example/#fragment
  assert_failure build-placeholder '不能使用依赖预热占位地址' APP_SERVICE_BASE_URL=https://build-cache.invalid/
done

# 用真实 ZIP/Dex 字节 fixture 验证发布闸口；只有 aapt 元数据使用本地替身。
mkdir -p "$test_root/.cnb" "$test_root/bin" "$test_root/payload" \
  "$test_root/app/build/generated/source/buildConfig/debug/top/maimaioo/cnbapp/android"
cp "$script_dir/verify-apk.sh" "$script_dir/resolve-app-service-url.sh" "$test_root/.cnb/"
cat > "$test_root/bin/aapt" <<'SH'
#!/bin/sh
printf "package: name='top.maimaioo.cnbapp.android' versionCode='123' versionName='1.2.3'\n"
SH
chmod +x "$test_root/bin/aapt"

assert_apk() {
  label="$1"; url="$2"; dex_url="$3"; diagnostic="${4:-}"
  cat > "$test_root/app/build/generated/source/buildConfig/debug/top/maimaioo/cnbapp/android/BuildConfig.java" <<JAVA
public static final String CNB_OAUTH_MODE = "broker";
public static final String CNB_APP_ID = "fixture-app";
public static final String CNB_OAUTH_CLIENT_ID = "";
public static final String CNB_APP_SERVICE_BASE_URL = "$url";
JAVA
  printf 'fixture-dex\000%s\000' "$dex_url" > "$test_root/payload/classes.dex"
  jar --create --no-manifest --file "$test_root/fixture.apk" -C "$test_root/payload" classes.dex
  result=success
  (cd "$test_root" && PATH="$test_root/bin:$PATH" CNB_VERIFY_STABLE_SIGNING=false \
    sh .cnb/verify-apk.sh fixture.apk debug) > "$test_root/output.txt" 2>&1 || result=failure
  if [ -z "$diagnostic" ]; then
    [ "$result" = success ] || {
      cat "$test_root/output.txt" >&2; echo "FAIL: APK $label" >&2; exit 1;
    }
  else
    [ "$result" = failure ] && grep -Fq "$diagnostic" "$test_root/output.txt" || {
      cat "$test_root/output.txt" >&2; echo "FAIL: APK $label" >&2; exit 1;
    }
  fi
  echo "PASS: APK $label"
}
assert_apk new-domain https://app.example/ https://app.example/
assert_apk retired-config https://auth.maimaioo.top/ https://app.example/ '已停用的旧域名'
assert_apk retired-dex https://app.example/ https://auth.maimaioo.top/ 'APK 中残留已停用的旧服务域名'
assert_apk missing-config '' https://app.example/ 'APP_SERVICE_BASE_URL is required'
assert_apk placeholder https://build-cache.invalid/ https://app.example/ '不能使用依赖预热占位地址'
