#!/bin/sh
# 发布流水线共用的新旧凭据名称解析；只输出变量名，不输出凭据。
_CNB_resolve_app_service_publish_token() {
  if [ -n "${APPSERVICE_RELEASE_PUBLISH_TOKEN:-}" ] &&
     [ -n "${AUTHSERVICE_RELEASE_PUBLISH_TOKEN:-}" ] &&
     [ "$APPSERVICE_RELEASE_PUBLISH_TOKEN" != "$AUTHSERVICE_RELEASE_PUBLISH_TOKEN" ]; then
    echo "APPSERVICE_RELEASE_PUBLISH_TOKEN and AUTHSERVICE_RELEASE_PUBLISH_TOKEN must match when both are set" >&2
    return 1
  fi

  APPSERVICE_RELEASE_PUBLISH_TOKEN="${APPSERVICE_RELEASE_PUBLISH_TOKEN:-${AUTHSERVICE_RELEASE_PUBLISH_TOKEN:-}}"
  if [ -z "$APPSERVICE_RELEASE_PUBLISH_TOKEN" ]; then
    echo "APPSERVICE_RELEASE_PUBLISH_TOKEN is required (legacy alias: AUTHSERVICE_RELEASE_PUBLISH_TOKEN)" >&2
    return 1
  fi
  export APPSERVICE_RELEASE_PUBLISH_TOKEN
}

_CNB_resolve_app_service_publish_token
