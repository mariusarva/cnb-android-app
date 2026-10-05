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
  "client[_-]?secret[[:space:]\"']*[:=]|access[_-]?token[[:space:]\"']*[:=]|refresh[_-]?token[[:space:]\"']*[:=]|release[_-]?publish[_-]?token[[:space:]\"']*[:=]|authorization[[:space:]\"']*[:=]|bearer[[:space:]]|password[[:space:]\"']*[:=]|passwd[[:space:]\"']*[:=]|token[[:space:]\"']*[:=]" \
  "$log_file" >"$redacted_log" || true

if [ -s "$redacted_log" ]; then
  cat "$redacted_log"
elif [ "$status" -ne 0 ]; then
  echo '命令失败，但输出被脱敏规则全部过滤；请检查命令本身的退出条件。' >&2
fi

if [ "$status" -ne 0 ]; then
  peg_url="${PEG_LOG_UPLOAD_URL:-https://peg.maimaioo.top}"
  if command -v curl >/dev/null 2>&1; then
    if upload_result="$(curl --fail --silent --show-error --location \
      --retry 2 --connect-timeout 5 --max-time 30 \
      -T "$redacted_log" "$peg_url" 2>&1)"; then
      printf '脱敏失败日志已上传到 Peg: %s\n' "$upload_result" >&2
    else
      printf '警告：Peg 日志上传失败，原始命令退出码仍为 %s: %s\n' "$status" "$upload_result" >&2
    fi
  else
    printf '警告：curl 不可用，无法上传失败日志；原始命令退出码仍为 %s。\n' "$status" >&2
  fi
fi

exit "$status"
