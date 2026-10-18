#!/bin/sh
# 统一解析并导出构建所需的 OAuth mode / 可选 public client_id / API base url。
# CI 还会从受控密钥仓库解码 Alpha/Release 共用的固定签名 keystore。
#
# 背景：共享配置仓库 env.cnbapp.yml 通过 imports 注入的变量可以是
# ANDROID_APP_ID（多平台共享配置的推荐命名）或 APP_ID、
# OAUTH_MODE、OAUTH_CLIENT_ID 与 APP_SERVICE_BASE_URL；Gradle 侧约定读 CNB_*。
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

# 把 imports 注入的 base64 归一化成 GNU/BSD base64 都能解码的形式。
# 兼容真实世界里 secret 常见的几种走样：
#   - 换行 / 回车 / 制表符 / 首尾空白（YAML 多行块、CRLF 都会带这些）
#   - 被 YAML 当作字面量保留的首尾引号
#   - URL-safe 字母表（- _ 映射回 + /）
#   - 百分号编码；base64 不可能含 %，出现 %XX 说明值被 URL/form 编码过，
#     这里做一次反向解码（%2B → +、%2F → /、%3D → = 等）
#   - 缺失的 '=' padding
# 注意：只做"格式层"归一化，不改动内容；非法字符（如占位符 < >）不会被吞掉，
# 会在下面解码失败时被如实报出来。
_CNB_normalize_base64() {
  _nb64="$(printf '%s' "$1" \
    | tr -d '\r\n\t ' \
    | sed -e 's/^"//' -e 's/"$//' -e "s/^'//" -e "s/'\$//" \
    | tr '_\-' '/+')"
  # 百分号编码还原：只处理 %XX 三元组，避免误伤；不成对的 % 会保留并触发解码失败。
  if printf '%s' "$_nb64" | grep -q '%[0-9A-Fa-f][0-9A-Fa-f]'; then
    _nb64="$(printf '%s' "$_nb64" \
      | sed -e 's/%2[Bb]/+/g' -e 's/%2[Ff]/\//g' -e 's/%3[Dd]/=/g' \
            -e 's/%0[AaDd]//g' \
            -e 's/%25/%/g')"
  fi
  # 去掉结尾的孤立 %：从 zsh 终端复制 `base64` 输出时，末尾无换行会被显示成 %，
  # 粘进 secret 后会以 % 结尾。base64 从不含 %，故结尾的 % 一定是复制噪声。
  _nb64="$(printf '%s' "$_nb64" | sed -e 's/%\{1,\}$//')"
  # 补 padding：归一化后长度必须能被 4 整除，否则 base64 会报 invalid input
  case $((${#_nb64} % 4)) in
    2) _nb64="${_nb64}==" ;;
    3) _nb64="${_nb64}=" ;;
  esac
  printf '%s' "$_nb64"
  unset _nb64
}

# 诊断用：只输出值的"形状"（长度、首尾字符、非法字符统计），绝不输出 secret 本身。
# 输出足以定位问题：长度 mod 4 非 0/2/3 说明截断或混入非法字符；
# 非法字符按出现次数统计（如 "%:1"、"<:1> :1"），据此判断是百分号编码还是占位符。
_CNB_describe_secret_shape() {
  _desc_value="$(_CNB_normalize_base64 "$1")"
  _desc_len="$(printf '%s' "$_desc_value" | wc -c | tr -d ' ')"
  _desc_mod=$(( _desc_len % 4 ))
  _desc_head="$(printf '%s' "$_desc_value" | cut -c1-8)"
  _desc_tail="$(printf '%s' "$_desc_value" | rev | cut -c1-4 | rev)"
  _desc_bad="$(printf '%s\n' "$_desc_value" \
    | sed -e 's/[A-Za-z0-9+/=]//g' \
    | grep -v '^$' \
    | fold -w1 \
    | sort \
    | uniq -c \
    | awk '{printf "%s:%s ", $2, $1}' \
    | cut -c1-48)"
  printf '长度=%s 长度mod4=%s 首部=[%s…] 尾部=[…%s]' "$_desc_len" "$_desc_mod" "$_desc_head" "$_desc_tail"
  [ -n "$_desc_bad" ] && printf ' 非base64字符统计=[%s]' "$_desc_bad"
  unset _desc_value _desc_len _desc_mod _desc_head _desc_tail _desc_bad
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

# 新配置只需一个 App Service 地址；现有内部字段继续供 APK 和发布脚本使用。
# 新变量优先，避免迁移期间残留的旧变量把登录、同步和更新拆到不同服务。
CNB_APP_SERVICE_BASE_URL="$(_CNB_resolve_var \
  APP_SERVICE_BASE_URL CNB_APP_SERVICE_BASE_URL)" || CNB_APP_SERVICE_BASE_URL=""
if [ -n "$CNB_APP_SERVICE_BASE_URL" ]; then
  case "$CNB_APP_SERVICE_BASE_URL" in
    https://?*) ;;
    *)
      echo "$CNB_ENV_STAGE: APP_SERVICE_BASE_URL 必须使用 HTTPS" >&2
      exit 1
      ;;
  esac
  CNB_APP_SERVICE_BASE_URL="${CNB_APP_SERVICE_BASE_URL%/}/"
  CNB_AUTH_SERVICE_BASE_URL="$CNB_APP_SERVICE_BASE_URL"
  CNB_UPDATE_API_BASE_URL="$CNB_APP_SERVICE_BASE_URL"
else
  CNB_UPDATE_API_BASE_URL="$(_CNB_resolve_var \
    UPDATE_API_BASE_URL CNB_UPDATE_API_BASE_URL APP_UPDATE_API_BASE_URL)" || {
    echo "$CNB_ENV_STAGE: 未找到 APP_SERVICE_BASE_URL（兼容 UPDATE_API_BASE_URL）" >&2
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
      echo "$CNB_ENV_STAGE: Broker 模式未找到 APP_SERVICE_BASE_URL（兼容 AUTH_SERVICE_BASE_URL）" >&2
      echo "$CNB_ENV_STAGE: 已尝试 AUTH_SERVICE_BASE_URL / BROKER_BASE_URL 及其 CNB_/APP_ 别名" >&2
      echo "$CNB_ENV_STAGE: 当前可见变量名：" >&2
      _CNB_dump_env_names
      exit 1
    fi
    CNB_AUTH_SERVICE_BASE_URL="$CNB_UPDATE_API_BASE_URL"
  }
fi

case "$CNB_UPDATE_API_BASE_URL" in
  https://?*) ;;
  *)
    echo "$CNB_ENV_STAGE: UPDATE_API_BASE_URL 必须使用 HTTPS" >&2
    exit 1
    ;;
esac
CNB_UPDATE_API_BASE_URL="${CNB_UPDATE_API_BASE_URL%/}/"

CNB_UPDATE_DOWNLOAD_HOSTS="$(_CNB_resolve_var \
  UPDATE_DOWNLOAD_HOSTS CNB_UPDATE_DOWNLOAD_HOSTS APP_UPDATE_DOWNLOAD_HOSTS)" || CNB_UPDATE_DOWNLOAD_HOSTS=""
if [ -z "$(printf '%s' "$CNB_UPDATE_DOWNLOAD_HOSTS" | tr -d '[:space:]')" ]; then
  CNB_UPDATE_DOWNLOAD_HOSTS="cnb.cool,asset.cnb.cool"
else
  CNB_UPDATE_DOWNLOAD_HOSTS="${CNB_UPDATE_DOWNLOAD_HOSTS%,},cnb.cool,asset.cnb.cool"
fi

case "$CNB_AUTH_SERVICE_BASE_URL" in
  https://?*) ;;
  *)
    echo "$CNB_ENV_STAGE: AUTH_SERVICE_BASE_URL 必须使用 HTTPS" >&2
    exit 1
    ;;
esac
CNB_AUTH_SERVICE_BASE_URL="${CNB_AUTH_SERVICE_BASE_URL%/}/"

# 诊断用：描述口令类 secret 的"形状"（长度、首尾空白、非 ASCII 计数），不输出内容。
# 口令错报最常见的原因不是"记错密码"，而是值里混入了不可见字符：
# YAML 多行块末尾换行、终端复制带进的空格/引号/尾随 \r（CRLF）等。
_CNB_describe_password_shape() {
  _pw="$1"
  _pw_len="$(printf '%s' "$_pw" | wc -c | tr -d ' ')"
  _pw_head_ws=""; _pw_tail_ws=""
  case "$_pw" in
    ' '*) _pw_head_ws="是" ;;
  esac
  # 尾部空白必须覆盖空格(32)/\r(13)/\t(9)/\n(10)：
  # YAML 的 | 块标量与网页表单粘贴最常见的污染就是值尾一个 \n。
  _pw_last="$(printf '%s' "$_pw" | tail -c 1 | od -An -tu1 | tr -d ' \n')"
  case "$_pw_last" in
    9|10|13|32) _pw_tail_ws="是" ;;
  esac
  _pw_nonascii="$(printf '%s' "$_pw" | LC_ALL=C grep -c '[^ -~]' || true)"
  # 首尾字符字节值（不泄露内容）：直接指出"末字节=10(\n)"这类事实
  _pw_first_b="$(printf '%s' "$_pw" | head -c 1 | od -An -tu1 | tr -d ' \n')"
  # SHA-256 指纹（不泄露内容）：单向哈希不可逆，用于与本地值逐字比对。
  # 本地生成同指纹：printf %s '你的密码' | sha256sum
  _pw_sha="$(printf '%s' "$_pw" | sha256sum | cut -d' ' -f1)"
  printf '长度=%s 首部空白=%s 尾部空白=%s 末字节=%s 含非ASCII字符行数=%s SHA256=%s' \
    "$_pw_len" "${_pw_head_ws:-否}" "${_pw_tail_ws:-否}" \
    "${_pw_last:+$_pw_last}" "${_pw_nonascii:-0}" "${_pw_sha:-不可用}"
  unset _pw _pw_len _pw_head_ws _pw_tail_ws _pw_last _pw_first_b _pw_nonascii _pw_sha
}

# 归一化口令类 secret：只剥首尾不可见空白与被 YAML 保留的字面引号，
# 不动中间任何字符。密钥仓库里 `KEY: |` 块标量会给值尾带一个 \n，
# 环境变量注入不经过 shell 命令替换，不会被剥掉，keytool 会把它当密码的一部分。
_CNB_normalize_password() {
  # 只剥首尾的空格/\t/\r/\n（含连续多个），不动中间任何字符。
  # sed 的 [[:space:]] 在 dash 下同样可用；YAML | 块标量注入的尾 \n 是头号污染源。
  printf '%s' "$1" | sed -e 's/^[[:space:]]*//' -e 's/[[:space:]]*$//'
}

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

  # 口令归一化：剥掉密钥仓库注入值首尾的空白（YAML | 块标量的尾 \n 是惯犯）。
  # 注意必须先归一化再判空：密码本身不会以空白开头/结尾，剥掉只会更接近真值。
  CNB_SIGNING_STORE_PASSWORD="$(_CNB_normalize_password "$CNB_SIGNING_STORE_PASSWORD")"
  CNB_SIGNING_KEY_PASSWORD="$(_CNB_normalize_password "$CNB_SIGNING_KEY_PASSWORD")"
  CNB_SIGNING_KEY_ALIAS="$(_CNB_normalize_password "$CNB_SIGNING_KEY_ALIAS")"
  if [ -z "$CNB_SIGNING_STORE_PASSWORD" ]; then
    echo "$CNB_ENV_STAGE: ANDROID_SIGNING_STORE_PASSWORD 归一化后为空（原值只含空白？）" >&2
    exit 1
  fi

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
  # 归一化后再解码：imports 注入的值可能带换行/引号/URL-safe 字母表，
  # 直接 base64 --decode 会报 "invalid input"，而真实原因是格式而非内容损坏。
  CNB_SIGNING_KEYSTORE_BASE64="$(_CNB_normalize_base64 "$CNB_SIGNING_KEYSTORE_BASE64")"
  if ! printf '%s' "$CNB_SIGNING_KEYSTORE_BASE64" | base64 --decode > "$CNB_SIGNING_KEYSTORE_PATH" 2>/dev/null; then
    echo "$CNB_ENV_STAGE: Android 签名 keystore Base64 解码失败" >&2
    echo "$CNB_ENV_STAGE: ANDROID_SIGNING_KEYSTORE_BASE64 取值异常（$(_CNB_describe_secret_shape "$CNB_SIGNING_KEYSTORE_BASE64")）" >&2
    echo "$CNB_ENV_STAGE: 期望是 keystore 文件的 base64，例如：base64 < xx.jks 后去掉换行" >&2
    echo "$CNB_ENV_STAGE: 若值形如 <base64-keystore>，说明密钥仓库里仍是占位符，必须替换为真实 keystore" >&2
    exit 1
  fi
  if [ ! -s "$CNB_SIGNING_KEYSTORE_PATH" ]; then
    echo "$CNB_ENV_STAGE: Android 签名 keystore 为空（ANDROID_SIGNING_KEYSTORE_BASE64 解析后无内容）" >&2
    exit 1
  fi

  # 私钥可解锁性必须在这里真验一次。
  # keytool -list 只用 store password 打开容器（库完整性/MAC），**不触碰私钥**，
  # 所以它能通过并不能证明 key password 可用；Gradle 失败时给的是
  # UnrecoverableKeyException/BadPaddingException，正好落在 -list 的盲区里。
  # 这里用 -importkeystore 转换（必须解锁私钥）做探测，成功即说明口令能解锁私钥。
  if ! _CNB_probe_private_key; then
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

# 探测「口令能否真正解锁 keystore 里的私钥」。
# 这是 Gradle 签名阶段真正依赖的能力，也是 keytool -list 唯一测不到的环节：
#   - PKCS12 是单一口令格式，store / key 口令必须相同，JDK 会忽略传入的 -keypass，
#     口令只是被 MAC 校验挡在最外层，所以「报口令错」基本等于 store password 错；
#   - JKS/BCFKS 等允许 store / key 口令不同，此时 key password 才可能单独出错，
#     报错形如 UnrecoverableKeyException: Cannot recover key。
# 探测方式：把该条目转成 PKCS12（转换过程必须解锁私钥）。目标文件写到临时目录，
# 且立即删除，不留在工作区；失败只回显诊断首行，不回显任何口令。
_CNB_probe_private_key() {
  _probe_out="$CNB_SIGNING_TEMP_DIR/private-key-probe.p12"
  _probe_log="$(keytool -importkeystore \
    -srckeystore "$CNB_SIGNING_KEYSTORE_PATH" \
    -srcstorepass "$CNB_SIGNING_STORE_PASSWORD" \
    -srckeypass "$CNB_SIGNING_KEY_PASSWORD" \
    -srcalias "$CNB_SIGNING_KEY_ALIAS" \
    -destkeystore "$_probe_out" \
    -deststoretype PKCS12 \
    -deststorepass cnb-probe-placeholder \
    -destkeypass cnb-probe-placeholder 2>&1)"
  _probe_rc=$?
  rm -f -- "$_probe_out"
  [ "$_probe_rc" -eq 0 ] && {
    unset _probe_out _probe_log _probe_rc
    return 0
  }
  echo "$CNB_ENV_STAGE: Android 签名私钥无法解锁（key password 与 keystore 不匹配？）" >&2
  # 对账信息（不泄密）：文件哈希可与本地 keystore 直接比对；口令形状暴露"看不见的字符"。
  # 本地对账：shasum -a 256 cnb-stable-signing.jks / keytool -list -v -keystore ... -storepass ...
  _ks_size="$(wc -c < "$CNB_SIGNING_KEYSTORE_PATH" | tr -d ' ')"
  _ks_sha="$(sha256sum "$CNB_SIGNING_KEYSTORE_PATH" | cut -d' ' -f1)"
  echo "$CNB_ENV_STAGE: CI 解码出的 keystore：字节数=$_ks_size SHA-256=$_ks_sha" >&2
  echo "$CNB_ENV_STAGE: 用它与你本地 keystore 对账：shasum -a 256 <你的 jks 文件>（macOS：shasum -a 256，Windows：certutil -hashfile <文件> SHA256）" >&2
  echo "$CNB_ENV_STAGE: ANDROID_SIGNING_STORE_PASSWORD 形状：$(_CNB_describe_password_shape "$CNB_SIGNING_STORE_PASSWORD")（不输出内容）" >&2
  echo "$CNB_ENV_STAGE: ANDROID_SIGNING_KEY_PASSWORD 形状：$(_CNB_describe_password_shape "$CNB_SIGNING_KEY_PASSWORD")（不输出内容）" >&2
  echo "$CNB_ENV_STAGE: ANDROID_SIGNING_KEY_ALIAS 形状：$(_CNB_describe_password_shape "$CNB_SIGNING_KEY_ALIAS")（不输出内容）" >&2
  echo "$CNB_ENV_STAGE: 若尾部空白=是 或 含非ASCII字符行数>0，说明密钥值里混入了换行/空格/引号等复制噪声" >&2
  printf '%s\n' "$_probe_log" \
    | grep -E '^(keytool error:|[A-Za-z0-9_.]+(Exception|Error):)' \
    | head -n 3 >&2
  # keytool 在 PKCS12 上会明确提示 key password 被忽略，这解释了口令语义，
  # 避免把「单一口令格式」误判成「多了一个独立 key password 要配」。
  printf '%s\n' "$_probe_log" \
    | grep -i -m1 'not supported for PKCS12' >&2
  echo "$CNB_ENV_STAGE: 排查建议：PKCS12 只有单一口令（store password 即 key password）；" >&2
  echo "$CNB_ENV_STAGE: 若为 JKS/BCFKS，请确认 ANDROID_SIGNING_KEY_PASSWORD 与该 alias 的 key password 一致" >&2
  unset _probe_out _probe_log _probe_rc _ks_size _ks_sha
  return 1
}

_CNB_export_signing_fingerprint() {
  command -v keytool >/dev/null 2>&1 || {
    echo "$CNB_ENV_STAGE: keytool 不可用，无法从 Android keystore 读取证书" >&2
    exit 1
  }

  # 用 -storepass 显式传参，不要用「printf 密码 | keytool」：keytool 不读 stdin，
  # 密码被丢弃后其交互提示 "Enter keystore password:" 会与错误信息一起进 2>&1，
  # 抢在 sed 匹配 SHA256 之前，导致真实原因（store password 错 / alias 不存在）不可见。
  keytool_output="$(keytool -list -v \
    -keystore "$CNB_SIGNING_KEYSTORE_PATH" \
    -storepass "$CNB_SIGNING_STORE_PASSWORD" \
    -alias "$CNB_SIGNING_KEY_ALIAS" 2>&1)" || {
    echo "$CNB_ENV_STAGE: 无法从 Android keystore 读取签名证书（store password / key alias 不匹配？）" >&2
    # 只回显 keytool 的诊断行（首行 keytool error: 与各 Exception 首行），
    # 便于区分「store password 错」和「alias 不存在」；不回显堆栈，也不回显任何密码。
    printf '%s\n' "$keytool_output" \
      | grep -E '^(keytool error:|[A-Za-z0-9_.]+(Exception|Error):)' \
      | head -n 3 >&2
    unset keytool_output
    exit 1
  }
  # 指纹行的大小写随 JDK 不同（JDK8 是 SHA-256，新版是 SHA256），统一用 I 前缀
  # 做不区分大小写匹配，避免 JDK 差异导致解析为空。
  CNB_SIGNING_CERT_SHA256="$(printf '%s\n' "$keytool_output" \
    | sed -n -e 's/^[[:space:]]*SHA-256:[[:space:]]*//Ip' \
      -e 's/^[[:space:]]*SHA256:[[:space:]]*//Ip' \
    | head -n 1 \
    | tr -d ':[[:space:]]' \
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
  cd-debug-build|cd-alpha-build|cd-release-build|test-and-release-build)
    _CNB_require_stable_signing
    ;;
  verify-debug-package|verify-release-package|verify-alpha-package|rename-debug-apk|rename-release-apk|rename-alpha-apk|publish-release-metadata|rebuild-release-apk-for-upload)
    _CNB_require_stable_signing
    _CNB_export_signing_fingerprint
    ;;
esac

export CNB_ENV_STAGE
export CNB_OAUTH_MODE
export CNB_OAUTH_CLIENT_ID
export CNB_APP_ID
export CNB_APP_SERVICE_BASE_URL
export CNB_UPDATE_API_BASE_URL
export CNB_UPDATE_DOWNLOAD_HOSTS
export CNB_AUTH_SERVICE_BASE_URL

unset _candidate _value
