#!/bin/sh
# 离线执行真实分配/发布脚本，验证凭据兼容、请求鉴权及错误前零网络调用。
set -eu

script_dir="$(CDPATH='' cd -- "$(dirname -- "$0")/.." && pwd)"
test_root="$(mktemp -d "${TMPDIR:-/tmp}/cnb-app-service-test.XXXXXX")"
trap 'rm -rf "$test_root"' EXIT HUP INT TERM
mkdir -p "$test_root/.cnb" "$test_root/bin"
cp "$script_dir/prepare-release.sh" "$script_dir/publish-release-metadata.sh" \
  "$script_dir/release-by-tag.sh" "$script_dir/resolve-app-service-token.sh" "$script_dir/resolve-app-service-url.sh" "$test_root/.cnb/"

cat > "$test_root/bin/curl" <<'SH'
#!/bin/sh
set -eu
output=''
url=''
authorization=''
while [ "$#" -gt 0 ]; do
  case "$1" in
    --output) output="$2"; shift 2 ;;
    --header)
      case "$2" in Authorization:*) authorization="$2" ;; esac
      shift 2 ;;
    --write-out|--request|--data-binary) shift 2 ;;
    --silent|--show-error) shift ;;
    https://*) url="$1"; shift ;;
    *) echo 'Unexpected curl argument' >&2; exit 1 ;;
  esac
done
printf '%s\n' "$url" >> "$APP_SERVICE_TEST_ROOT/requests.txt"
case "$url" in
  https://auth.example/internal/admin/apps/cnb-android-app/*)
    [ "$authorization" = "Authorization: Bearer $APP_SERVICE_TEST_TOKEN" ] || {
      echo 'Incorrect App Service authorization' >&2; exit 1;
    } ;;
  https://api.example/*)
    [ "$authorization" = 'Authorization: Bearer fixture-cnb-token' ] || {
      echo 'Incorrect CNB authorization' >&2; exit 1;
    } ;;
esac
case "$url" in
  https://auth.example/internal/admin/apps/cnb-android-app/version-allocations)
    cp "$APP_SERVICE_TEST_ROOT/allocation.json" "$output" ;;
  https://auth.example/internal/admin/apps/cnb-android-app/releases)
    printf '{}\n' > "$output" ;;
  'https://api.example/example/repo/-/releases?per_page=100')
    printf '[{"id":"fixture-release","tag_name":"v1.2.3"}]\n' > "$output" ;;
  https://api.example/example/repo/-/releases/fixture-release)
    printf '{"assets":[{"id":"fixture-asset","name":"fixture.apk"}]}\n' > "$output" ;;
  https://api.example/example/repo/-/releases/fixture-release/assets/fixture-asset)
    cp "$APP_SERVICE_TEST_ROOT/asset.json" "$output" ;;
  *) echo 'Unexpected fixture endpoint' >&2; exit 1 ;;
esac
printf '200'
SH

cat > "$test_root/bin/aapt" <<'SH'
#!/bin/sh
printf "package: name='top.maimaioo.cnbapp.android' versionCode='123' versionName='1.2.3'\n"
SH
cat > "$test_root/bin/apksigner" <<'SH'
#!/bin/sh
printf 'Signer #1 certificate SHA-256 digest: %s\n' "$CNB_SIGNING_CERT_SHA256"
SH
chmod +x "$test_root/bin/curl" "$test_root/bin/aapt" "$test_root/bin/apksigner"
cd "$test_root"
export PATH="$test_root/bin:$PATH"
export APP_SERVICE_TEST_ROOT="$test_root"
export CNB_BUILD_WORKSPACE="$test_root"
export CNB_APP_ID=cnb-android-app
export APP_SERVICE_BASE_URL=https://auth.example
export CNB_API_ENDPOINT=https://api.example
export CNB_TOKEN=fixture-cnb-token
export CNB_REPO_SLUG=example/repo
export CNB_COMMIT=0123456789abcdef0123456789abcdef01234567
export CNB_BRANCH=v1.2.3
export CNB_TAG_MESSAGE='Fixture release notes'
export CNB_SIGNING_CERT_SHA256=0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef
export CNB_UPDATE_DOWNLOAD_HOSTS=downloads.example
unset CNB_RELEASE_NOTES
printf 'Fixture APK bytes\n' > fixture.apk
jq -n '{allocation_id:"fixture-allocation-000001",release_line:"1.2.3",
  channel:"release",version_name:"1.2.3",version_code:123}' > allocation.json
jq -n --arg hash "$(sha256sum fixture.apk | cut -d' ' -f1)" \
  --argjson size "$(wc -c < fixture.apk | tr -d '[:space:]')" \
  '{browser_download_url:"https://downloads.example/fixture.apk",hash_algo:"sha256",
    hash_value:$hash,size:$size}' > asset.json

# 发布脚本独立执行也必须有明确版本输入，不能依赖前一个测试成功。
cat > .cnb/release.env <<'SH'
export CNB_UPDATE_CHANNEL=release
export CNB_RELEASE_LINE=1.2.3
export CNB_SOURCE_REVISION=0123456789abcdef0123456789abcdef01234567
export CNB_ALLOCATION_ID=fixture-allocation-000001
export CNB_AUTH_RELEASE_ID=cnb-android-1.2.3
export CNB_VERSION_NAME=1.2.3
export CNB_VERSION_CODE=123
export CNB_RELEASE_TAG=v1.2.3
SH
printf '%s\n' "$CNB_TAG_MESSAGE" > .cnb/release-notes.txt

for command in allocation publish; do
  for scenario in new-only old-only same empty-new empty-old conflict missing; do
    unset APPSERVICE_RELEASE_PUBLISH_TOKEN AUTHSERVICE_RELEASE_PUBLISH_TOKEN
    expected=success
    APP_SERVICE_TEST_TOKEN=fixture-new-publish-secret
    case "$scenario" in
      new-only) export APPSERVICE_RELEASE_PUBLISH_TOKEN="$APP_SERVICE_TEST_TOKEN" ;;
      old-only)
        APP_SERVICE_TEST_TOKEN=fixture-old-publish-secret
        export AUTHSERVICE_RELEASE_PUBLISH_TOKEN="$APP_SERVICE_TEST_TOKEN" ;;
      same)
        export APPSERVICE_RELEASE_PUBLISH_TOKEN="$APP_SERVICE_TEST_TOKEN"
        export AUTHSERVICE_RELEASE_PUBLISH_TOKEN="$APP_SERVICE_TEST_TOKEN" ;;
      empty-new)
        APP_SERVICE_TEST_TOKEN=fixture-old-publish-secret
        export APPSERVICE_RELEASE_PUBLISH_TOKEN=''
        export AUTHSERVICE_RELEASE_PUBLISH_TOKEN="$APP_SERVICE_TEST_TOKEN" ;;
      empty-old)
        export APPSERVICE_RELEASE_PUBLISH_TOKEN="$APP_SERVICE_TEST_TOKEN"
        export AUTHSERVICE_RELEASE_PUBLISH_TOKEN='' ;;
      conflict)
        expected=failure
        export APPSERVICE_RELEASE_PUBLISH_TOKEN=fixture-new-publish-secret
        export AUTHSERVICE_RELEASE_PUBLISH_TOKEN=fixture-old-publish-secret ;;
      missing) expected=failure ;;
    esac
    export APP_SERVICE_TEST_TOKEN
    : > requests.txt
    result=success
    if [ "$command" = allocation ]; then
      sh .cnb/prepare-release.sh release > output.txt 2>&1 || result=failure
    else
      sh .cnb/publish-release-metadata.sh "$test_root/fixture.apk" > output.txt 2>&1 || result=failure
    fi
    [ "$result" = "$expected" ] || {
      cat output.txt >&2
      echo "FAIL: $command $scenario" >&2; exit 1;
    }
    if [ "$expected" = failure ]; then
      test ! -s requests.txt
      grep -Fq APPSERVICE_RELEASE_PUBLISH_TOKEN output.txt
      grep -Fq AUTHSERVICE_RELEASE_PUBLISH_TOKEN output.txt
    else
      if [ "$command" = allocation ]; then
        endpoint=version-allocations
        request_count=1
      else
        endpoint=releases
        request_count=4
      fi
      grep -Fxq "https://auth.example/internal/admin/apps/cnb-android-app/$endpoint" requests.txt
      test "$(wc -l < requests.txt | tr -d '[:space:]')" = "$request_count"
    fi
    if grep -Fq -e fixture-new-publish-secret -e fixture-old-publish-secret output.txt; then
      echo 'FAIL: publish credential leaked to output' >&2; exit 1
    fi
    echo "PASS: $command $scenario"
  done
done
