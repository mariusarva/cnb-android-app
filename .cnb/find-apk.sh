#!/bin/sh
set -eu

variant="${1:?variant is required}"
workspace="${CNB_BUILD_WORKSPACE:-/workspace}"
output_dir="$workspace/app/build/outputs/apk/$variant"

if [ ! -d "$output_dir" ]; then
  echo "${variant} APK 输出目录不存在: $output_dir" >&2
  exit 1
fi

candidate_count=0
apk_path=""
for candidate in "$output_dir"/app-"$variant"*.apk; do
  if [ -f "$candidate" ]; then
    candidate_count=$((candidate_count + 1))
    apk_path="$candidate"
  fi
done

if [ "$candidate_count" -eq 0 ]; then
  echo "${variant} APK 未找到，输出目录内容如下: $output_dir" >&2
  find "$output_dir" -maxdepth 1 -type f -print >&2 || true
  exit 1
fi

if [ "$candidate_count" -ne 1 ]; then
  echo "${variant} APK 匹配到 $candidate_count 个候选文件，拒绝猜测产物:" >&2
  for candidate in "$output_dir"/app-"$variant"*.apk; do
    if [ -f "$candidate" ]; then
      echo "- $candidate" >&2
    fi
  done
  exit 1
fi

printf '%s\n' "$apk_path"
