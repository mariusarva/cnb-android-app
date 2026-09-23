#!/bin/sh
set -u

if [ "$#" -eq 0 ]; then
  echo "Usage: $0 command [args...]" >&2
  exit 2
fi

log_file="$(mktemp "${TMPDIR:-/tmp}/cnb-build-log.XXXXXX")"
redacted_log="$(mktemp "${TMPDIR:-/tmp}/cnb-build-log-redacted.XXXXXX")"

cleanup() {
  rm -f "$log_file" "$redacted_log"
}
trap cleanup EXIT

if "$@" >"$log_file" 2>&1; then
  status=0
else
  status=$?
fi

# Build logs may be visible to multiple users. Drop lines containing common
# credential fields before displaying or uploading the captured output.
grep -Eiv \
  "client[_-]?secret[[:space:]\"']*[:=]|access[_-]?token[[:space:]\"']*[:=]|refresh[_-]?token[[:space:]\"']*[:=]|authorization[[:space:]\"']*[:=]|bearer[[:space:]]|password[[:space:]\"']*[:=]|passwd[[:space:]\"']*[:=]|token[[:space:]\"']*[:=]" \
  "$log_file" >"$redacted_log" || true

cat "$redacted_log"

if [ "$status" -ne 0 ]; then
  peg_url="${PEG_LOG_UPLOAD_URL:-https://peg.maimaioo.top}"
  if command -v curl >/dev/null 2>&1; then
    if upload_result="$(curl --fail --silent --show-error --location \
      --retry 2 --connect-timeout 5 --max-time 30 \
      -T "$redacted_log" "$peg_url" 2>&1)"; then
      printf 'Build failed; redacted failure log uploaded to %s\n' "$upload_result" >&2
    else
      printf 'Build failed; failure log upload to Peg was unsuccessful: %s\n' "$upload_result" >&2
    fi
  else
    echo 'Build failed; curl is unavailable, so the failure log was not uploaded.' >&2
  fi
fi

exit "$status"
