#!/bin/sh
set -eu

tag="${1:?release tag is required}"
api_base="${CNB_API_ENDPOINT:-https://api.cnb.cool}"
api_base="${api_base%/}"
: "${CNB_TOKEN:?CNB_TOKEN is required to query CNB Releases}"
: "${CNB_REPO_SLUG:?CNB_REPO_SLUG is required}"

response_file="$(mktemp "${TMPDIR:-/tmp}/cnb-releases.XXXXXX")"
trap 'rm -f "$response_file"' EXIT HUP INT TERM
status="$(curl --silent --show-error --output "$response_file" \
  --write-out '%{http_code}' \
  --header "Authorization: Bearer $CNB_TOKEN" \
  --header 'Accept: application/json' \
  "$api_base/$CNB_REPO_SLUG/-/releases?per_page=100")" || {
    echo "Unable to query CNB Releases" >&2
    exit 1
  }
case "$status" in
  2*) ;;
  *) echo "CNB Release list request failed (HTTP $status)" >&2; exit 1 ;;
esac

jq -c --arg tag "$tag" '
  (if type == "array" then .
   elif (.data | type) == "array" then .data
   elif (.releases | type) == "array" then .releases
   elif (.items | type) == "array" then .items
   else error("unexpected Release list response") end)
  | [.[] | select((.tag_name // .tag) == $tag)]
  | if length == 0 then null
    elif length == 1 then .[0]
    else error("Release tag is not unique") end
' "$response_file"
