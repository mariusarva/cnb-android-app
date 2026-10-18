#!/bin/sh
# 构建、发布和 APK 校验共用唯一服务地址；新版不再回退旧地址变量。
CNB_APP_SERVICE_BASE_URL="${APP_SERVICE_BASE_URL:-${CNB_APP_SERVICE_BASE_URL:-}}"
if [ -z "$CNB_APP_SERVICE_BASE_URL" ]; then
  echo "APP_SERVICE_BASE_URL is required (Gradle: CNB_APP_SERVICE_BASE_URL)" >&2
  exit 1
fi
case "$CNB_APP_SERVICE_BASE_URL" in
  https://?*) ;;
  *) echo 'APP_SERVICE_BASE_URL 必须使用 HTTPS' >&2; exit 1 ;;
esac
case "$CNB_APP_SERVICE_BASE_URL" in
  *'?'*|*'#'*|*[[:space:]]*)
    echo 'APP_SERVICE_BASE_URL 必须是不含空白、查询或片段的 HTTPS 基础地址' >&2
    exit 1 ;;
esac
_CNB_service_authority="${CNB_APP_SERVICE_BASE_URL#https://}"
_CNB_service_authority="${_CNB_service_authority%%/*}"
case "$_CNB_service_authority" in
  ''|*@*) echo 'APP_SERVICE_BASE_URL 必须包含主机且不能包含凭据' >&2; exit 1 ;;
esac
_CNB_service_host="$(printf '%s' "${_CNB_service_authority%%:*}" | tr '[:upper:]' '[:lower:]')"
_CNB_service_host="${_CNB_service_host%.}"
case "$_CNB_service_host" in
  auth.maimaioo.top)
    echo 'APP_SERVICE_BASE_URL 使用了已停用的旧域名，请改用新服务域名' >&2
    exit 1 ;;
  build-cache.invalid)
    echo 'APP_SERVICE_BASE_URL 不能使用依赖预热占位地址' >&2
    exit 1 ;;
esac
while [ "${CNB_APP_SERVICE_BASE_URL%/}" != "$CNB_APP_SERVICE_BASE_URL" ]; do
  CNB_APP_SERVICE_BASE_URL="${CNB_APP_SERVICE_BASE_URL%/}"
done
CNB_APP_SERVICE_BASE_URL="$CNB_APP_SERVICE_BASE_URL/"
export CNB_APP_SERVICE_BASE_URL
unset _CNB_service_authority _CNB_service_host
