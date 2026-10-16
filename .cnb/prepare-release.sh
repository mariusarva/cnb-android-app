#!/bin/sh
set -eu

channel="${1:?channel is required}"

case "$channel" in
  alpha)
    base_version="${CNB_ALPHA_VERSION_BASE:-}"
    printf '%s' "$base_version" | grep -Eq '^(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)$' || {
      echo "CNB_ALPHA_VERSION_BASE must be configured as X.Y.Z" >&2
      exit 1
    }
    release_line="$base_version"
    release_tag="v${base_version}-alpha"
    default_notes="${CNB_COMMIT_MESSAGE_TITLE:-}"
    prerelease=true
    latest=false
    ;;
  release)
    tag="${CNB_BRANCH:-}"
    case "$tag" in v*) release_line="${tag#v}" ;; *) echo "Release builds require a vX.Y.Z tag" >&2; exit 1 ;; esac
    printf '%s' "$release_line" | grep -Eq '^(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)$' || {
      echo "Release tag must use vX.Y.Z" >&2
      exit 1
    }
    release_tag="$tag"
    # 新建 Release 时尚无描述，优先采用附注 Tag 的完整更新内容。
    default_notes="${CNB_TAG_MESSAGE:-${CNB_TAG_RELEASE_DESC:-${CNB_COMMIT_MESSAGE_TITLE:-}}}"
    prerelease=false
    latest=true
    ;;
  *) echo "channel must be alpha or release" >&2; exit 2 ;;
esac

notes="${CNB_RELEASE_NOTES:-$default_notes}"
[ -n "$notes" ] || {
  echo "Set CNB_RELEASE_NOTES or provide a commit/tag description" >&2
  exit 1
}

command -v curl >/dev/null 2>&1 || { echo "curl is required" >&2; exit 1; }
command -v jq >/dev/null 2>&1 || { echo "jq is required" >&2; exit 1; }
: "${AUTHSERVICE_RELEASE_PUBLISH_TOKEN:?AUTHSERVICE_RELEASE_PUBLISH_TOKEN is required for version allocation}"
: "${CNB_APP_ID:?CNB_APP_ID is required}"

source_revision="${CNB_COMMIT:-${CNB_COMMIT_SHA:-}}"
if [ -z "$source_revision" ]; then
  source_revision="$(git rev-parse HEAD 2>/dev/null || true)"
fi
printf '%s' "$source_revision" | grep -Eq '^[A-Fa-f0-9]{7,64}$' || {
  echo "CNB_COMMIT must contain a 7-64 character Git commit SHA" >&2
  exit 1
}
source_revision="$(printf '%s' "$source_revision" | tr '[:upper:]' '[:lower:]')"

case "$channel" in
  alpha) idempotency_key="alpha:$release_line:$source_revision" ;;
  release) idempotency_key="release:v$release_line" ;;
esac

: "${CNB_AUTH_SERVICE_BASE_URL:?CNB_AUTH_SERVICE_BASE_URL is required}"
api_base="$CNB_AUTH_SERVICE_BASE_URL"
api_base="${api_base%/}"
request_file="$(mktemp "${TMPDIR:-/tmp}/cnb-version-request.XXXXXX")"
response_file="$(mktemp "${TMPDIR:-/tmp}/cnb-version-response.XXXXXX")"
trap 'rm -f "$request_file" "$response_file"' EXIT HUP INT TERM

jq -n \
  --arg release_line "$release_line" \
  --arg channel "$channel" \
  --arg source_revision "$source_revision" \
  --arg idempotency_key "$idempotency_key" \
  '{release_line:$release_line,channel:$channel,
    source_revision:$source_revision,idempotency_key:$idempotency_key}' > "$request_file"

allocation_status="$(curl --silent --show-error --output "$response_file" \
  --write-out '%{http_code}' \
  --request POST \
  --header "Authorization: Bearer $AUTHSERVICE_RELEASE_PUBLISH_TOKEN" \
  --header 'Content-Type: application/json' \
  --data-binary "@$request_file" \
  "$api_base/internal/admin/apps/$CNB_APP_ID/version-allocations")" || {
    echo "Auth-Service version allocation request failed" >&2
    exit 1
  }
case "$allocation_status" in
  2*) ;;
  *) echo "Auth-Service version allocation failed (HTTP $allocation_status)" >&2; exit 1 ;;
esac

allocation_id="$(jq -er '.allocation_id | strings | select(length >= 20 and length <= 64)' "$response_file")" || {
  echo "Auth-Service returned an invalid allocation_id" >&2
  exit 1
}
allocated_release_line="$(jq -er '.release_line | strings' "$response_file")" || {
  echo "Auth-Service response has no release_line" >&2
  exit 1
}
allocated_channel="$(jq -er '.channel | strings' "$response_file")" || {
  echo "Auth-Service response has no channel" >&2
  exit 1
}
version_name="$(jq -er '.version_name | strings | select(length > 0 and length <= 128)' "$response_file")" || {
  echo "Auth-Service returned an invalid version_name" >&2
  exit 1
}
version_code="$(jq -er '
  .version_code
  | numbers
  | select(. == floor and . > 0 and . <= 2100000000)
' "$response_file")" || {
  echo "Auth-Service returned an invalid version_code" >&2
  exit 1
}
[ "$allocated_release_line" = "$release_line" ] || {
  echo "Auth-Service allocation release_line does not match the request" >&2
  exit 1
}
[ "$allocated_channel" = "$channel" ] || {
  echo "Auth-Service allocation channel does not match the requested channel" >&2
  exit 1
}
case "$channel" in
  alpha)
    printf '%s' "$version_name" | grep -Eq "^${allocated_release_line}-alpha\.[1-9][0-9]*$" || {
      echo "Auth-Service returned a non-standard Alpha version_name" >&2
      exit 1
    }
    ;;
  release)
    [ "$version_name" = "$allocated_release_line" ] || {
      echo "Auth-Service returned a non-standard Release version_name" >&2
      exit 1
    }
    ;;
esac

auth_release_id="cnb-android-$version_name"

umask 077
printf 'export CNB_UPDATE_CHANNEL=%s\nexport CNB_RELEASE_LINE=%s\nexport CNB_SOURCE_REVISION=%s\nexport CNB_ALLOCATION_ID=%s\nexport CNB_AUTH_RELEASE_ID=%s\nexport CNB_VERSION_NAME=%s\nexport CNB_VERSION_CODE=%s\nexport CNB_RELEASE_TAG=%s\nexport CNB_RELEASE_PRERELEASE=%s\nexport CNB_RELEASE_LATEST=%s\n' \
  "$channel" "$allocated_release_line" "$source_revision" "$allocation_id" "$auth_release_id" \
  "$version_name" "$version_code" "$release_tag" "$prerelease" "$latest" \
  > .cnb/release.env
printf '%s\n' "$notes" > .cnb/release-notes.txt

release_entry="- **$version_name** $notes"
if [ "$channel" = "alpha" ]; then
  : "${CNB_TOKEN:?CNB_TOKEN is required to read the existing Alpha Release}"
  : "${CNB_REPO_SLUG:?CNB_REPO_SLUG is required}"
  old_release="$(./.cnb/release-by-tag.sh "$release_tag")"
  previous_description="$(printf '%s' "$old_release" | jq -r '.body // .description // ""')"
  if printf '%s' "$previous_description" | grep -Fq -- "**$version_name**"; then
    printf '%s\n' "$previous_description" > .cnb/release-description.md
  elif [ -n "$previous_description" ]; then
    printf '%s\n\n%s\n' "$previous_description" "$release_entry" > .cnb/release-description.md
  else
    printf '%s\n' "$release_entry" > .cnb/release-description.md
  fi
else
  # 正文展示实际版本与非官方声明，Tag 消息继续保留多行 Markdown。
  printf '# CNB Android App v%s\n\n本软件为第三方开发的非官方客户端，与 CNB 官方无关。\n\n## 更新内容\n\n%s\n' \
    "$version_name" "$notes" > .cnb/release-description.md
fi

echo "Prepared $channel metadata: $version_name (versionCode $version_code)"
