#!/bin/sh
# 离线验证发布说明来源、Markdown 原样写入，以及 Alpha 累积与重试。
set -eu

script_dir="$(CDPATH='' cd -- "$(dirname -- "$0")/.." && pwd)"
test_root="$(mktemp -d "${TMPDIR:-/tmp}/cnb-release-test.XXXXXX")"
trap 'rm -rf "$test_root"' EXIT HUP INT TERM
mkdir -p "$test_root/.cnb" "$test_root/bin"
cp "$script_dir/prepare-release.sh" "$script_dir/release-by-tag.sh" "$script_dir/resolve-app-service-token.sh" "$script_dir/resolve-app-service-url.sh" "$test_root/.cnb/"

# 所有 HTTP 请求只返回本地 fixture，意外端点直接失败。
cat > "$test_root/bin/curl" <<'SH'
#!/bin/sh
set -eu
output=''
url=''
while [ "$#" -gt 0 ]; do
  case "$1" in
    --output) output="$2"; shift 2 ;;
    *) url="$1"; shift ;;
  esac
done
printf '%s\n' "$url" >> "$CNB_RELEASE_TEST_DIR/requests.txt"
case "$url" in
  https://auth.example/internal/admin/apps/cnb-android-app/version-allocations)
    cp "$CNB_RELEASE_TEST_DIR/allocation.json" "$output" ;;
  'https://api.example/example/repo/-/releases?per_page=100')
    cp "$CNB_RELEASE_TEST_DIR/releases.json" "$output" ;;
  *) echo "Unexpected fixture endpoint" >&2; exit 1 ;;
esac
printf '200'
SH
chmod +x "$test_root/bin/curl"
cd "$test_root"
export PATH="$test_root/bin:$PATH"
export CNB_RELEASE_TEST_DIR="$test_root"
export CNB_APP_ID=cnb-android-app
unset APPSERVICE_RELEASE_PUBLISH_TOKEN
export AUTHSERVICE_RELEASE_PUBLISH_TOKEN=fixture-only
export APP_SERVICE_BASE_URL=https://auth.example
export CNB_API_ENDPOINT=https://api.example
export CNB_TOKEN=fixture-only
export CNB_REPO_SLUG=example/repo
export CNB_COMMIT=0123456789abcdef0123456789abcdef01234567
export CNB_BRANCH=v1.2.3
export CNB_ALPHA_VERSION_BASE=1.2.3
unset CNB_RELEASE_NOTES CNB_TAG_MESSAGE CNB_TAG_RELEASE_DESC CNB_COMMIT_MESSAGE_TITLE

allocation() {
  jq -n --arg channel "$1" --arg version "$2" --arg release_line "${3:-1.2.3}" \
    '{allocation_id:"fixture-allocation-000001",release_line:$release_line,
      channel:$channel,version_name:$version,version_code:123}' > allocation.json
}

prepare() {
  if ! sh .cnb/prepare-release.sh "$1" > output.txt 2>&1; then
    cat output.txt >&2
    exit 1
  fi
}

check_release() {
  printf '%s\n' "$1" > expected-notes.txt
  printf '# CNB Android App v%s\n\n本软件为第三方开发的非官方客户端，与 CNB 官方无关。\n\n## 更新内容\n\n%s\n' \
    "${2:-1.2.3}" "$1" > expected-body.md
  diff -u expected-notes.txt .cnb/release-notes.txt
  diff -u expected-body.md .cnb/release-description.md
}

allocation release 1.2.3
cat > tag-message.md <<'MD'
完善首页与仓库页

- 支持 **常用项目** 与拖拽排序。
- 保留 `代码`、链接 [说明](https://example.com) 与 100% 文本。
- 字面量不执行：$(touch unexpected-command) `touch unexpected-backtick` $HOME
MD
export CNB_TAG_MESSAGE="$(cat tag-message.md)"
export CNB_TAG_RELEASE_DESC='旧的 Release 说明'
export CNB_COMMIT_MESSAGE_TITLE='合并提交标题'
prepare release
check_release "$CNB_TAG_MESSAGE"
test ! -e unexpected-command
test ! -e unexpected-backtick
echo 'PASS: Tag 多行 Markdown 原样写入 Release 和更新说明，文本不被执行'

allocation release 2.4.6 2.4.6
export CNB_BRANCH=v2.4.6
prepare release
check_release "$CNB_TAG_MESSAGE" 2.4.6
allocation release 1.2.3
export CNB_BRANCH=v1.2.3
echo 'PASS: Release 正文含非官方声明，版本号随正式 Tag 更新，App 更新说明只含更新内容'

export CNB_RELEASE_NOTES='手动覆盖更新说明'
prepare release
check_release "$CNB_RELEASE_NOTES"
unset CNB_RELEASE_NOTES
echo 'PASS: 显式更新说明优先于 Tag 消息'

export CNB_TAG_MESSAGE=''
prepare release
check_release "$CNB_TAG_RELEASE_DESC"
echo 'PASS: 空 Tag 消息回退已有 Release 描述'

export CNB_TAG_RELEASE_DESC=''
prepare release
check_release "$CNB_COMMIT_MESSAGE_TITLE"
echo 'PASS: 无 Tag 和 Release 描述时回退提交标题'

export CNB_COMMIT_MESSAGE_TITLE=''
: > requests.txt
if sh .cnb/prepare-release.sh release > output.txt 2>&1; then
  echo 'FAIL: 空更新说明不应继续发布' >&2
  exit 1
fi
test ! -s requests.txt
echo 'PASS: 更新说明全部为空时在版本分配前失败'

allocation alpha 1.2.3-alpha.2
export CNB_TAG_MESSAGE='Alpha 不应使用这条 Tag 消息'
export CNB_COMMIT_MESSAGE_TITLE='新增常用项目'
jq -n '[{tag_name:"v1.2.3-alpha",body:"- **1.2.3-alpha.1** 上一次更新"}]' > releases.json
prepare alpha
printf '%s\n' "$CNB_COMMIT_MESSAGE_TITLE" > expected-notes.txt
printf '%s\n\n%s\n' '- **1.2.3-alpha.1** 上一次更新' \
  '- **1.2.3-alpha.2** 新增常用项目' > expected-body.md
diff -u expected-notes.txt .cnb/release-notes.txt
diff -u expected-body.md .cnb/release-description.md
echo 'PASS: Alpha 仍使用提交标题并累积历史说明'

jq -n --rawfile body .cnb/release-description.md \
  '[{tag_name:"v1.2.3-alpha",body:$body}]' > releases.json
prepare alpha
diff -u expected-body.md .cnb/release-description.md
echo 'PASS: 同一 Alpha 重试不重复追加更新说明'

printf '[]\n' > releases.json
prepare alpha
printf '%s\n' '- **1.2.3-alpha.2** 新增常用项目' > expected-body.md
diff -u expected-body.md .cnb/release-description.md
echo 'PASS: 首次 Alpha 无历史 Release 时正常生成说明'
