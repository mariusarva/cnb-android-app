#!/bin/sh
# 统一解析并导出构建所需的 OAuth mode / 可选 public client_id / API base url。
# CI 还会从受控密钥仓库解码 Debug/Release 共用的固定签名 keystore。
#
# 背景：共享配置仓库 env.cnbapp.yml 通过 imports 注入的变量可以是
# ANDROID_APP_ID（多平台共享配置的推荐命名）或 APP_ID、
# OAUTH_MODE、OAUTH_CLIENT_ID 与 UPDATE_API_BASE_URL；Gradle 侧约定读 CNB_*。
# 这里做一次显式映射，并保证：
#   - 解析脚本自己必须真的被 source 到（不要再用 `VAR=$(fn ...)` 子 shell，
#     子 shell 里 export 不会传回父 shell —— 之前 cd-debug-build 就是这么被坑的）
#   - 解析失败立即退出，并打印当前 stage 真实可见的变量名（只打印名字，不外泄值），
#     便于照此修正密钥仓库里的变量命名。
#
# ⚠️ 调用方式：`. ./.cnb/resolve-build-env.sh <stage>` 或
#   `set -- <stage>` + `. ./.cnb/resolve-build-env.sh "$@"` 都可以。
#   背景：Debian/Ubuntu 的 /bin/sh 是 dash，POSIX 没有规定 `.` 内建命令支持位置
#   参数，dash 会把 `. ./script <stage>` 里的 `<stage>` 静默丢弃，脚本内 `$1` 为空。
#   bash 支持，所以本机用 bash 验证无法复现，只有生产 runner（dash）会命中。
#   这里提供 CNB_ENV_STAGE 显式兜底（调用方在 `.` 之前赋值即可，`set --` 写法同样兼容），
#   不再依赖 `.` 传参，也就不存在"参数被静默丢弃"的坑。
#
# 用法（任选其一）：
#   . ./.cnb/resolve-build-env.sh <stage 名，用于报错定位>
#   CNB_ENV_STAGE=<stage 名>; . ./.cnb/resolve-build-env.sh

# 优先取显式赋值的 CNB_ENV_STAGE（`.` 之前由调用方设置），其次取位置参数 $1。
# 注意：不要在这里写 `CNB_ENV_STAGE="${1:-}"`，那会覆盖调用方预设的值。
_selected_stage="${1:-}"
if [ -z "$_selected_stage" ] && [ -n "${CNB_ENV_STAGE:-}" ]; then
  _selected_stage="$CNB_ENV_STAGE"
fi
CNB_ENV_STAGE="${_selected_stage:-pipeline}"
export CNB_ENV_STAGE
unset _selected_stage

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

CNB_APP_ID="$(_CNB_resolve_var \
  ANDROID_APP_ID APP_ID CNB_APP_ID APP_CNB_APP_ID)" || {
  echo "$CNB_ENV_STAGE: 未找到 ANDROID_APP_ID/APP_ID" >&2
  echo "$CNB_ENV_STAGE: 已尝试 ANDROID_APP_ID / APP_ID / CNB_APP_ID / APP_CNB_APP_ID" >&2
  echo "$CNB_ENV_STAGE: 当前可见变量名：" >&2
  _CNB_dump_env_names
  exit 1
}
case "$CNB_APP_ID" in
  ''|*[!A-Za-z0-9._-]*)
    echo "$CNB_ENV_STAGE: APP_ID 只能包含字母、数字、点、下划线和连字符" >&2
    exit 1
    ;;
esac

CNB_OAUTH_MODE="$(_CNB_resolve_var \
  OAUTH_MODE CNB_OAUTH_MODE APP_OAUTH_MODE \
  OAUTH_AUTH_STYLE CNB_OAUTH_AUTH_STYLE APP_OAUTH_AUTH_STYLE)" || CNB_OAUTH_MODE="broker"
case "$CNB_OAUTH_MODE" in
  broker|auth_service|authservice|basic|body)
    CNB_OAUTH_MODE="broker"
    CNB_OAUTH_CLIENT_ID=""
    ;;
  public|public_client|none)
    CNB_OAUTH_MODE="public_client"
    CNB_OAUTH_CLIENT_ID="$(_CNB_resolve_var \
      OAUTH_CLIENT_ID CNB_OAUTH_CLIENT_ID APP_OAUTH_CLIENT_ID)" || {
      echo "$CNB_ENV_STAGE: public_client 模式未找到公开 client_id" >&2
      echo "$CNB_ENV_STAGE: 已尝试 OAUTH_CLIENT_ID / CNB_OAUTH_CLIENT_ID / APP_OAUTH_CLIENT_ID" >&2
      echo "$CNB_ENV_STAGE: 当前可见变量名：" >&2
      _CNB_dump_env_names
      exit 1
    }
    ;;
  *)
    echo "$CNB_ENV_STAGE: 不支持的 OAUTH_MODE=$CNB_OAUTH_MODE（只能 broker 或 public_client）" >&2
    exit 1
    ;;
esac

CNB_UPDATE_API_BASE_URL="$(_CNB_resolve_var \
  UPDATE_API_BASE_URL CNB_UPDATE_API_BASE_URL APP_UPDATE_API_BASE_URL)" || {
  echo "$CNB_ENV_STAGE: 未找到 UPDATE_API_BASE_URL" >&2
  echo "$CNB_ENV_STAGE: 已尝试 UPDATE_API_BASE_URL / CNB_UPDATE_API_BASE_URL / APP_UPDATE_API_BASE_URL" >&2
  echo "$CNB_ENV_STAGE: 当前可见变量名：" >&2
  _CNB_dump_env_names
  exit 1
}

CNB_AUTH_SERVICE_BASE_URL="$(_CNB_resolve_var \
  AUTH_SERVICE_BASE_URL BROKER_BASE_URL \
  CNB_AUTH_SERVICE_BASE_URL CNB_BROKER_BASE_URL \
  APP_AUTH_SERVICE_BASE_URL APP_BROKER_BASE_URL)" || {
  if [ "$CNB_OAUTH_MODE" = "broker" ]; then
    echo "$CNB_ENV_STAGE: Broker 模式未找到 AUTH_SERVICE_BASE_URL" >&2
    echo "$CNB_ENV_STAGE: 已尝试 AUTH_SERVICE_BASE_URL / BROKER_BASE_URL 及其 CNB_/APP_ 别名" >&2
    echo "$CNB_ENV_STAGE: 当前可见变量名：" >&2
    _CNB_dump_env_names
    exit 1
  fi
  CNB_AUTH_SERVICE_BASE_URL="$CNB_UPDATE_API_BASE_URL"
}

case "$CNB_UPDATE_API_BASE_URL" in
  https://?*) ;;
  *)
    echo "$CNB_ENV_STAGE: UPDATE_API_BASE_URL 必须使用 HTTPS" >&2
    exit 1
    ;;
esac
CNB_UPDATE_API_BASE_URL="${CNB_UPDATE_API_BASE_URL%/}/"

case "$CNB_AUTH_SERVICE_BASE_URL" in
  https://?*) ;;
  *)
    echo "$CNB_ENV_STAGE: AUTH_SERVICE_BASE_URL 必须使用 HTTPS" >&2
    exit 1
    ;;
esac
CNB_AUTH_SERVICE_BASE_URL="${CNB_AUTH_SERVICE_BASE_URL%/}/"

_CNB_require_stable_signing() {
  CNB_SIGNING_KEYSTORE_BASE64="$(_CNB_resolve_var \
    ANDROID_SIGNING_KEYSTORE_BASE64 CNB_ANDROID_SIGNING_KEYSTORE_BASE64)" || {
    echo "$CNB_ENV_STAGE: 未找到 Android 固定签名 keystore（ANDROID_SIGNING_KEYSTORE_BASE64）" >&2
    exit 1
  }
  CNB_SIGNING_STORE_PASSWORD="$(_CNB_resolve_var \
    ANDROID_SIGNING_STORE_PASSWORD CNB_ANDROID_SIGNING_STORE_PASSWORD)" || {
    echo "$CNB_ENV_STAGE: 未找到 Android 签名 store password" >&2
    exit 1
  }
  CNB_SIGNING_KEY_ALIAS="$(_CNB_resolve_var \
    ANDROID_SIGNING_KEY_ALIAS CNB_ANDROID_SIGNING_KEY_ALIAS)" || {
    echo "$CNB_ENV_STAGE: 未找到 Android 签名 key alias" >&2
    exit 1
  }
  CNB_SIGNING_KEY_PASSWORD="$(_CNB_resolve_var \
    ANDROID_SIGNING_KEY_PASSWORD CNB_ANDROID_SIGNING_KEY_PASSWORD)" || {
    echo "$CNB_ENV_STAGE: 未找到 Android 签名 key password" >&2
    exit 1
  }

  CNB_SIGNING_TEMP_DIR="$(mktemp -d "${TMPDIR:-/tmp}/cnb-android-signing.XXXXXX")" || {
    echo "$CNB_ENV_STAGE: 无法创建临时签名目录" >&2
    exit 1
  }
  chmod 700 "$CNB_SIGNING_TEMP_DIR"
  CNB_SIGNING_KEYSTORE_PATH="$CNB_SIGNING_TEMP_DIR/android-signing.jks"
  _CNB_cleanup_signing_temp() {
    rm -f -- "$CNB_SIGNING_KEYSTORE_PATH"
    rmdir -- "$CNB_SIGNING_TEMP_DIR" 2>/dev/null || true
  }
  trap _CNB_cleanup_signing_temp EXIT
  if ! printf '%s' "$CNB_SIGNING_KEYSTORE_BASE64" | base64 --decode > "$CNB_SIGNING_KEYSTORE_PATH"; then
    echo "$CNB_ENV_STAGE: Android 签名 keystore Base64 解码失败" >&2
    exit 1
  fi
  if [ ! -s "$CNB_SIGNING_KEYSTORE_PATH" ]; then
    echo "$CNB_ENV_STAGE: Android 签名 keystore 为空" >&2
    exit 1
  fi

  export CNB_SIGNING_KEYSTORE_PATH
  export CNB_SIGNING_STORE_PASSWORD
  export CNB_SIGNING_KEY_ALIAS
  export CNB_SIGNING_KEY_PASSWORD
  export CNB_REQUIRE_STABLE_SIGNING=true
  export CNB_VERIFY_STABLE_SIGNING=true
  unset CNB_SIGNING_KEYSTORE_BASE64
}

_CNB_export_signing_fingerprint() {
  command -v keytool >/dev/null 2>&1 || {
    echo "$CNB_ENV_STAGE: keytool 不可用，无法从 Android keystore 读取证书" >&2
    exit 1
  }

  keytool_output="$(printf '%s\n' "$CNB_SIGNING_STORE_PASSWORD" | keytool -list -v \
    -keystore "$CNB_SIGNING_KEYSTORE_PATH" \
    -alias "$CNB_SIGNING_KEY_ALIAS" 2>&1)" || {
    echo "$CNB_ENV_STAGE: 无法从 Android keystore 读取签名证书" >&2
    exit 1
  }
  CNB_SIGNING_CERT_SHA256="$(printf '%s\n' "$keytool_output" \
    | sed -n -e 's/^[[:space:]]*SHA256:[[:space:]]*//p' \
      -e 's/^[[:space:]]*SHA-256:[[:space:]]*//p' \
    | head -n 1 \
    | tr -d ':[:space:]' \
    | tr '[:upper:]' '[:lower:]')"
  unset keytool_output
  [ -n "$CNB_SIGNING_CERT_SHA256" ] || {
    echo "$CNB_ENV_STAGE: 无法从 Android keystore 解析签名证书 SHA-256" >&2
    exit 1
  }

  configured_cert="$(_CNB_resolve_var \
    ANDROID_SIGNING_CERT_SHA256 CNB_ANDROID_SIGNING_CERT_SHA256 || true)"
  configured_cert="$(printf '%s' "$configured_cert" \
    | tr -d ':[:space:]' \
    | tr '[:upper:]' '[:lower:]')"
  if [ -n "$configured_cert" ] && [ "$configured_cert" != "$CNB_SIGNING_CERT_SHA256" ]; then
    echo "$CNB_ENV_STAGE: Android 签名证书指纹与 keystore 不匹配" >&2
    exit 1
  fi
  export CNB_SIGNING_CERT_SHA256
  export CNB_VERIFY_STABLE_SIGNING=true
}

case "$CNB_ENV_STAGE" in
  cd-debug-build|test-and-release-build|rebuild-release-apk-for-upload)
    _CNB_require_stable_signing
    ;;
  verify-debug-package|verify-release-package|rename-debug-apk|rename-release-apk)
    _CNB_require_stable_signing
    _CNB_export_signing_fingerprint
    ;;
esac

export CNB_ENV_STAGE
export CNB_OAUTH_MODE
export CNB_OAUTH_CLIENT_ID
export CNB_APP_ID
export CNB_UPDATE_API_BASE_URL
export CNB_AUTH_SERVICE_BASE_URL

unset _candidate _value
