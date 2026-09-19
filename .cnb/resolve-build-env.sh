#!/bin/sh
# 统一解析并导出构建所需的 client_id / update API base url。
#
# 背景：密钥仓库 env.cnbapp.yml 通过 imports 注入的变量是 OAUTH_CLIENT_ID
# 与 UPDATE_API_BASE_URL；Gradle 侧约定读 CNB_OAUTH_CLIENT_ID 与
# CNB_UPDATE_API_BASE_URL（CNB_ 是系统内置变量前缀，因此密钥文件里不带前缀）。
# 这里做一次显式映射，并保证：
#   - 解析脚本自己必须真的被 source 到（不要再用 `VAR=$(fn ...)` 子 shell，
#     子 shell 里 export 不会传回父 shell —— 之前 cd-debug-build 就是这么被坑的）
#   - 解析失败立即退出，并打印当前 stage 真实可见的变量名（只打印名字，不外泄值），
#     便于照此修正密钥仓库里的变量命名。
#
# 用法：. ./.cnb/resolve-build-env.sh <stage 名，用于报错定位>

CNB_ENV_STAGE="${1:-pipeline}"

_CNB_resolve_var() {
  for _candidate in "$@"; do
    eval "_value=\${$_candidate:-}"
    if [ -n "$_value" ]; then
      printf '%s' "$_value"
      return 0
    fi
  done
  return 1
}

_CNB_dump_env_names() {
  env | sed -n 's/=.*//p' | sort >&2
}

CNB_OAUTH_CLIENT_ID="$(_CNB_resolve_var \
  OAUTH_CLIENT_ID CNB_OAUTH_CLIENT_ID APP_OAUTH_CLIENT_ID)" || {
  echo "$CNB_ENV_STAGE: 未找到 client_id" >&2
  echo "$CNB_ENV_STAGE: 已尝试 OAUTH_CLIENT_ID / CNB_OAUTH_CLIENT_ID / APP_OAUTH_CLIENT_ID" >&2
  echo "$CNB_ENV_STAGE: 密钥文件未注入时请检查 imports 的引用鉴权/文件路径；当前可见变量名：" >&2
  _CNB_dump_env_names
  exit 1
}

CNB_UPDATE_API_BASE_URL="$(_CNB_resolve_var \
  UPDATE_API_BASE_URL CNB_UPDATE_API_BASE_URL APP_UPDATE_API_BASE_URL)" || {
  echo "$CNB_ENV_STAGE: 未找到 UPDATE_API_BASE_URL" >&2
  echo "$CNB_ENV_STAGE: 已尝试 UPDATE_API_BASE_URL / CNB_UPDATE_API_BASE_URL / APP_UPDATE_API_BASE_URL" >&2
  echo "$CNB_ENV_STAGE: 当前可见变量名：" >&2
  _CNB_dump_env_names
  exit 1
}

export CNB_OAUTH_CLIENT_ID
export CNB_UPDATE_API_BASE_URL

# 只打印长度与指纹，不外泄值；用于确认「拿到的到底是真值还是占位符」。
# client_id 是 public client 的公开标识，不是 secret，但保持脱敏习惯。
_fp() {
  printf '%s' "$1" | wc -c | tr -d ' '
}
echo "$CNB_ENV_STAGE: client_id resolved (len=$(_fp "$CNB_OAUTH_CLIENT_ID")" \
  ", placeholder=$([ "$CNB_OAUTH_CLIENT_ID" = "YOUR_CLIENT_ID" ] && echo yes || echo no)" \
  ", update_api=$CNB_UPDATE_API_BASE_URL)" >&2

unset _candidate _value
