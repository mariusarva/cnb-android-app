#!/usr/bin/env bash
# 仅收集本应用 CNBDebug 标签；不清空手机日志，不读取其他 App、凭据或系统 bugreport。
set -euo pipefail

usage() {
  cat <<'HELP'
用法：bash .cnb/collect-app-logs.sh [--device 序列号] [--output 文件.log] [--follow]
默认导出当前 logcat 缓冲；--follow 从当前缓冲开始持续记录，Ctrl+C 停止。
重启前的持久化历史请在 App「诊断日志 → 导出完整日志」保存。
HELP
}

device=""
output="cnbapp-logcat-$(date +%Y%m%d-%H%M%S).log"
follow=false
while (($#)); do
  case "$1" in
    --device|--output)
      if (($# < 2)); then usage >&2; exit 2; fi
      if [[ "$1" == --device ]]; then device="$2"; else output="$2"; fi
      shift 2
      ;;
    --follow) follow=true; shift ;;
    --help|-h) usage; exit 0 ;;
    *) usage >&2; exit 2 ;;
  esac
done

if ! command -v adb >/dev/null 2>&1; then
  echo '未找到 adb，请先安装 Android platform-tools。' >&2
  exit 1
fi
if [[ -e "$output" ]]; then
  echo '目标文件已存在，请指定新的 --output 文件名。' >&2
  exit 1
fi
adb_command=(adb)
if [[ -n "$device" ]]; then adb_command+=(-s "$device"); fi
if [[ "$follow" == true ]]; then
  echo '正在持续记录，Ctrl+C 停止。' >&2
  trap 'printf "日志保存在：%s\n" "$output" >&2' EXIT
  "${adb_command[@]}" logcat -v threadtime -s 'CNBDebug:*' > "$output"
else
  "${adb_command[@]}" logcat -d -v threadtime -s 'CNBDebug:*' > "$output"
  printf '日志保存在：%s\n' "$output"
fi
