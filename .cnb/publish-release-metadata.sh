#!/bin/sh
set -eu

workspace="${CNB_BUILD_WORKSPACE:-/workspace}"
cd "$workspace"
. ./.cnb/release.env

apk_path="${1:-}"
if [ -z "$apk_path" ] || [ ! -f "$apk_path" ]; then
  apk_candidates="$(find "$workspace" -maxdepth 2 -type f \
    -name "cnb-android-app-v*-${CNB_UPDATE_CHANNEL}-*.apk" -print)"
  candidate_count="$(printf '%s\n' "$apk_candidates" | sed '/^$/d' | wc -l | tr -d '[:space:]')"
  [ "$candidate_count" = "1" ] || {
    echo "Expected exactly one renamed ${CNB_UPDATE_CHANNEL} APK in the workspace" >&2
    exit 1
  }
  apk_path="$apk_candidates"
fi
command -v jq >/dev/null 2>&1 || { echo "jq is required" >&2; exit 1; }
command -v aapt >/dev/null 2>&1 || { echo "aapt is required" >&2; exit 1; }
command -v apksigner >/dev/null 2>&1 || { echo "apksigner is required" >&2; exit 1; }

temp_dir="$(mktemp -d "${TMPDIR:-/tmp}/cnb-release-metadata.XXXXXX")"
trap 'rm -rf "$temp_dir"' EXIT HUP INT TERM

actual_size="$(wc -c < "$apk_path" | tr -d '[:space:]')"
actual_sha256="$(sha256sum "$apk_path" | cut -d' ' -f1 | tr '[:upper:]' '[:lower:]')"
badging="$(aapt dump badging "$apk_path" 2>/dev/null)" || {
  echo "Unable to read APK package metadata" >&2
  exit 1
}
actual_package="$(printf '%s\n' "$badging" | sed -n "s/^package: name='\([^']*\)'.*/\1/p" | head -n 1)"
actual_code="$(printf '%s\n' "$badging" | sed -n "s/^package:.*versionCode='\([^']*\)'.*/\1/p" | head -n 1)"
actual_name="$(printf '%s\n' "$badging" | sed -n "s/^package:.*versionName='\([^']*\)'.*/\1/p" | head -n 1)"
[ "$actual_package" = "top.maimaioo.cnbapp.android" ] || {
  echo "APK package name does not match the registered Android package" >&2
  exit 1
}
[ "$actual_code" = "$CNB_VERSION_CODE" ] && [ "$actual_name" = "$CNB_VERSION_NAME" ] || {
  echo "APK version metadata does not match the build inputs" >&2
  exit 1
}

signing_output="$(apksigner verify --print-certs "$apk_path" 2>/dev/null)" || {
  echo "APK signing verification failed" >&2
  exit 1
}
certificate_sha256="$(printf '%s\n' "$signing_output" \
  | sed -n 's/.*SHA-256 digest: //p' \
  | head -n 1 \
  | tr -d ':[:space:]' \
  | tr '[:upper:]' '[:lower:]')"
[ -n "$certificate_sha256" ] && [ "$certificate_sha256" = "${CNB_SIGNING_CERT_SHA256:-}" ] || {
  echo "APK signing certificate does not match the configured stable certificate" >&2
  exit 1
}

: "${AUTHSERVICE_RELEASE_PUBLISH_TOKEN:?AUTHSERVICE_RELEASE_PUBLISH_TOKEN is required}"
: "${CNB_TOKEN:?CNB_TOKEN is required for CNB Release API reads}"
: "${CNB_REPO_SLUG:?CNB_REPO_SLUG is required}"
: "${CNB_UPDATE_DOWNLOAD_HOSTS:?CNB_UPDATE_DOWNLOAD_HOSTS must explicitly allow the CNB download host}"

api_endpoint="${CNB_API_ENDPOINT:-https://api.cnb.cool}"
api_endpoint="${api_endpoint%/}"
./.cnb/release-by-tag.sh "$CNB_RELEASE_TAG" > "$temp_dir/release-list-item.json"
CNB_PLATFORM_RELEASE_ID="$(jq -er '(.id // .release_id) | select(type == "string" or type == "number")' "$temp_dir/release-list-item.json")" || {
  echo "The CNB Release API returned no Release ID for $CNB_RELEASE_TAG" >&2
  exit 1
}
case "$CNB_PLATFORM_RELEASE_ID" in
  ''|*[!A-Za-z0-9._-]*) echo "CNB Release ID contains unsupported characters" >&2; exit 1 ;;
esac
release_status="$(curl --silent --show-error --output "$temp_dir/release.json" \
  --write-out '%{http_code}' \
  --header "Authorization: Bearer $CNB_TOKEN" \
  --header 'Accept: application/json' \
  "$api_endpoint/$CNB_REPO_SLUG/-/releases/$CNB_PLATFORM_RELEASE_ID")" || {
  echo "Unable to query CNB Release details" >&2
  exit 1
}
case "$release_status" in
  2*) ;;
  *) echo "CNB Release detail request failed (HTTP $release_status)" >&2; exit 1 ;;
esac

apk_name="$(basename "$apk_path")"
asset_id="$(jq -er --arg name "$apk_name" \
  '[.assets[]? | select(.name == $name)] | if length == 1 then .[0].id else error("release asset not unique") end' \
  "$temp_dir/release.json")" || {
  echo "The uploaded APK is not present exactly once in the CNB Release" >&2
  exit 1
}
case "$asset_id" in
  ''|*[!A-Za-z0-9._-]*) echo "CNB Release asset ID contains unsupported characters" >&2; exit 1 ;;
esac
asset_url="$api_endpoint/$CNB_REPO_SLUG/-/releases/$CNB_PLATFORM_RELEASE_ID/assets/$asset_id"
asset_status="$(curl --silent --show-error --output "$temp_dir/asset.json" \
  --write-out '%{http_code}' \
  --header "Authorization: Bearer $CNB_TOKEN" \
  --header 'Accept: application/json' \
  "$asset_url")" || {
  echo "Unable to query CNB Release asset details" >&2
  exit 1
}
case "$asset_status" in 2*) ;; *) echo "CNB Release asset request failed (HTTP $asset_status)" >&2; exit 1 ;; esac

browser_download_url="$(jq -er '.browser_download_url' "$temp_dir/asset.json")" || {
  echo "CNB Release asset response has no browser_download_url" >&2
  exit 1
}
asset_hash_algo="$(jq -er '.hash_algo' "$temp_dir/asset.json" | tr '[:upper:]' '[:lower:]' | tr -d '-')"
asset_hash_value="$(jq -er '.hash_value' "$temp_dir/asset.json" | tr -d ':' | tr '[:upper:]' '[:lower:]')"
asset_size="$(jq -er '.size' "$temp_dir/asset.json")"
[ "$asset_hash_algo" = "sha256" ] && [ "$asset_hash_value" = "$actual_sha256" ] &&
  [ "$asset_size" = "$actual_size" ] || {
    echo "CNB Release asset size or SHA-256 does not match the APK" >&2
    exit 1
  }

case "$browser_download_url" in
  https://*) ;;
  *) echo "CNB returned a non-HTTPS browser_download_url" >&2; exit 1 ;;
esac
url_authority="${browser_download_url#https://}"
url_authority="${url_authority%%/*}"
url_authority="${url_authority%%\?*}"
url_authority="${url_authority%%\#*}"
case "$url_authority" in
  *:*) echo "CNB download URL must use the default HTTPS port" >&2; exit 1 ;;
esac
download_host="$(printf '%s' "$url_authority" | tr '[:upper:]' '[:lower:]')"
allowed_download_hosts=",$(printf '%s' "$CNB_UPDATE_DOWNLOAD_HOSTS" | tr -d '[:space:]' | tr '[:upper:]' '[:lower:]'),"
case "$allowed_download_hosts" in
  *,"$download_host",*) ;;
  *) echo "CNB download host is not in CNB_UPDATE_DOWNLOAD_HOSTS" >&2; exit 1 ;;
esac

: "${CNB_AUTH_SERVICE_BASE_URL:?CNB_AUTH_SERVICE_BASE_URL is required}"
auth_endpoint="$CNB_AUTH_SERVICE_BASE_URL"
auth_endpoint="${auth_endpoint%/}"

jq -n \
  --arg app_id "$CNB_APP_ID" \
  --arg allocation_id "$CNB_ALLOCATION_ID" \
  --arg release_line "$CNB_RELEASE_LINE" \
  --arg source_revision "$CNB_SOURCE_REVISION" \
  --arg channel "$CNB_UPDATE_CHANNEL" \
  --arg package_name "$actual_package" \
  --arg platform android \
  --arg version_name "$CNB_VERSION_NAME" \
  --arg release_id "$CNB_AUTH_RELEASE_ID" \
  --arg url "$browser_download_url" \
  --arg sha256 "$actual_sha256" \
  --arg content_type application/vnd.android.package-archive \
  --arg notes "$(cat .cnb/release-notes.txt)" \
  --arg certificate_sha256 "$certificate_sha256" \
  --argjson version_code "$actual_code" \
  --argjson minimum_supported_version_code 0 \
  --argjson size_bytes "$actual_size" \
  '{app_id:$app_id,allocation_id:$allocation_id,release_line:$release_line,
    source_revision:$source_revision,channel:$channel,package_name:$package_name,
    platform:$platform,abi:"universal",version_code:$version_code,
    version_name:$version_name,release_id:$release_id,
    minimum_supported_version_code:$minimum_supported_version_code,
    artifact:{url:$url,size_bytes:$size_bytes,sha256:$sha256,content_type:$content_type},
    notes:$notes,certificate_sha256:[$certificate_sha256]}' \
  > "$temp_dir/publish.json"

publish_status="$(curl --silent --show-error --output "$temp_dir/publish-response.json" \
  --write-out '%{http_code}' \
  --request POST \
  --header "Authorization: Bearer $AUTHSERVICE_RELEASE_PUBLISH_TOKEN" \
  --header 'Content-Type: application/json' \
  --data-binary "@$temp_dir/publish.json" \
  "$auth_endpoint/internal/admin/apps/$CNB_APP_ID/releases")" || {
  echo "Auth-Service release metadata request failed" >&2
  exit 1
}
case "$publish_status" in
  200|201|204) echo "Published verified $CNB_UPDATE_CHANNEL release metadata for $CNB_VERSION_NAME" ;;
  *) echo "Auth-Service release metadata request failed (HTTP $publish_status)" >&2; exit 1 ;;
esac
