#!/usr/bin/env bash

set -euo pipefail

PROJECT_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
MANIFEST="$PROJECT_ROOT/.thinglinks-product.env"
ROOT_POM="$PROJECT_ROOT/pom.xml"
DEPENDENCIES_POM="$PROJECT_ROOT/thinglinks-dependencies-parent/pom.xml"
SDK_POM="$PROJECT_ROOT/thinglinks-sdk/pom.xml"
SWAGGER_CONFIG="$PROJECT_ROOT/docs/config/nacos/DEFAULT_GROUP/common.yml"
PRODUCT_LOCK_REF='refs/thinglinks/product-config-lock'
PRODUCT_LOCK_OWNER=''
PRODUCT_LOCK_TOKEN=''
PRODUCT_LOCK_OID=''
PRODUCT_LOCK_HELD=false

MANIFEST_KEYS=(
  THINGLINKS_PRODUCT_CODE
  THINGLINKS_PRODUCT_NAME
  THINGLINKS_PRODUCT_NAME_ZH
  THINGLINKS_COMPONENT_CODE
  THINGLINKS_COMPONENT_NAME
  THINGLINKS_COMPONENT_VERSION
  THINGLINKS_UTIL_VERSION
  THINGLINKS_MAVEN_ARTIFACT_ID
  THINGLINKS_EDITION_CODE
  THINGLINKS_EDITION_NAME_ZH
  THINGLINKS_EDITION_NAME_EN
  THINGLINKS_LICENSE_MODEL
  THINGLINKS_LICENSE_FILE
  THINGLINKS_PRODUCT_MANIFEST_VERSION
  THINGLINKS_SYNC_PROTECTED_PATHS
)

STATE_FILES=(
  "$MANIFEST"
  "$ROOT_POM"
  "$DEPENDENCIES_POM"
  "$SDK_POM"
)
# Swagger 文档的许可信息随授权模型生成；不含 Nacos 配置模板的副本（如测试夹具）跳过。
SWAGGER_STATE_INDEX=''
if [ -f "$SWAGGER_CONFIG" ]; then
  SWAGGER_STATE_INDEX="${#STATE_FILES[@]}"
  STATE_FILES+=("$SWAGGER_CONFIG")
fi

fail() {
  printf '错误：%s\n' "$1" >&2
  exit 1
}

release_product_lock() {
  [ "$PRODUCT_LOCK_HELD" = true ] || return 0

  local current_oid=''
  current_oid="$(git -C "$PROJECT_ROOT" rev-parse --verify "$PRODUCT_LOCK_REF" 2>/dev/null)" || current_oid=''
  if [ "$current_oid" != "$PRODUCT_LOCK_OID" ]; then
    printf '错误：产品配置写锁归属发生变化，保留当前锁引用。\n' >&2
    PRODUCT_LOCK_HELD=false
    return 1
  fi
  if ! git -C "$PROJECT_ROOT" update-ref -d "$PRODUCT_LOCK_REF" "$PRODUCT_LOCK_OID" 2>/dev/null; then
    printf '错误：产品配置写锁释放失败，当前锁引用未被删除。\n' >&2
    PRODUCT_LOCK_HELD=false
    return 1
  fi
  PRODUCT_LOCK_HELD=false
}

cleanup_product_lock() {
  local status=$?
  trap - EXIT HUP INT TERM
  if ! release_product_lock && [ "$status" -eq 0 ]; then
    status=1
  fi
  exit "$status"
}

assert_product_lock_owned() {
  if [ "$PRODUCT_LOCK_HELD" != true ]; then
    printf '错误：写入产品配置前必须持有仓库写锁。\n' >&2
    return 1
  fi
  local current_oid=''
  current_oid="$(git -C "$PROJECT_ROOT" rev-parse --verify "$PRODUCT_LOCK_REF" 2>/dev/null)" || current_oid=''
  if [ "$current_oid" != "$PRODUCT_LOCK_OID" ]; then
    printf '错误：产品配置写锁归属发生变化，拒绝写入受管文件。\n' >&2
    return 1
  fi
}

product_lock_is_owned() {
  [ "$PRODUCT_LOCK_HELD" = true ] || return 1
  local current_oid=''
  current_oid="$(git -C "$PROJECT_ROOT" rev-parse --verify "$PRODUCT_LOCK_REF" 2>/dev/null)" || return 1
  [ "$current_oid" = "$PRODUCT_LOCK_OID" ]
}

after_managed_file_replaced() {
  :
}

read_product_lock_owner() {
  local owner_oid="$1"
  local owner_line=''
  owner_line="$(git -C "$PROJECT_ROOT" cat-file blob "$owner_oid" 2>/dev/null)" || return 1
  [[ "$owner_line" =~ ^[1-9][0-9]*[[:space:]][A-Za-z0-9._-]+[[:space:]][0-9]+$ ]] || return 2
  printf '%s\n' "$owner_line"
}

prepare_product_lock_owner() {
  local created_at owner_pid
  created_at="$(date +%s)"
  owner_pid="${BASHPID:-$$}"
  PRODUCT_LOCK_TOKEN="${BASHPID:-$$}-${created_at}-$RANDOM-$RANDOM"
  PRODUCT_LOCK_OWNER="$owner_pid $PRODUCT_LOCK_TOKEN $created_at"
  PRODUCT_LOCK_OID="$(printf '%s\n' "$PRODUCT_LOCK_OWNER" | git -C "$PROJECT_ROOT" hash-object -w --stdin 2>/dev/null)" \
    || fail "无法创建产品配置写锁所有者对象"
  [[ "$PRODUCT_LOCK_OID" =~ ^[0-9a-f]{40}([0-9a-f]{24})?$ ]] \
    || fail "产品配置写锁所有者对象格式不正确"

  trap cleanup_product_lock EXIT
  trap 'exit 129' HUP
  trap 'exit 130' INT
  trap 'exit 143' TERM
}

acquire_product_lock() {
  local observed_oid='' observed_owner='' owner_pid='' attempt
  git -C "$PROJECT_ROOT" rev-parse --is-inside-work-tree >/dev/null 2>&1 \
    || fail "产品配置写操作必须在 Git 工作区内执行"
  prepare_product_lock_owner

  for attempt in 1 2 3 4 5 6 7 8; do
    if git -C "$PROJECT_ROOT" update-ref "$PRODUCT_LOCK_REF" "$PRODUCT_LOCK_OID" '' 2>/dev/null; then
      PRODUCT_LOCK_HELD=true
      return 0
    fi

    observed_oid="$(git -C "$PROJECT_ROOT" rev-parse --verify "$PRODUCT_LOCK_REF" 2>/dev/null)" || {
      sleep 0.02
      continue
    }
    observed_owner=''
    if ! observed_owner="$(read_product_lock_owner "$observed_oid")"; then
      fail "产品配置写锁所有者信息不完整"
    fi
    owner_pid="${observed_owner%% *}"
    if kill -0 "$owner_pid" 2>/dev/null; then
      fail "已有产品配置写操作正在执行（PID：${owner_pid}）"
    fi

    if git -C "$PROJECT_ROOT" update-ref -d "$PRODUCT_LOCK_REF" "$observed_oid" 2>/dev/null; then
      continue
    fi
    sleep 0.02
  done

  fail "无法获得产品配置写锁，请稍后重试"
}

is_allowed_key() {
  local candidate="$1"
  local allowed
  for allowed in "${MANIFEST_KEYS[@]}"; do
    [ "$candidate" = "$allowed" ] && return 0
  done
  return 1
}

load_manifest() {
  [ -f "$MANIFEST" ] || fail "缺少产品配置文件：$MANIFEST"

  local allowed
  for allowed in "${MANIFEST_KEYS[@]}"; do
    printf -v "$allowed" '%s' ''
  done

  local line key value last_character seen_keys
  seen_keys=$'\n'
  while IFS= read -r line || [ -n "$line" ]; do
    line="${line%$'\r'}"
    case "$line" in
      ''|'#'*) continue ;;
      *=*)
        key="${line%%=*}"
        value="${line#*=}"
        ;;
      *) fail "产品配置存在无法解析的行：$line" ;;
    esac

    [[ "$key" =~ ^[A-Z][A-Z0-9_]*$ ]] || fail "产品配置键格式不正确：$key"
    is_allowed_key "$key" || fail "产品配置包含未登记的键：$key"
    case "$seen_keys" in
      *$'\n'"$key"$'\n'*) fail "产品配置键重复：$key" ;;
    esac

    if [ "${value#\"}" != "$value" ]; then
      last_character="${value#${value%?}}"
      [ "$last_character" = '"' ] || fail "产品配置项 $key 的双引号未闭合"
      value="${value#\"}"
      value="${value%\"}"
      case "$value" in
        *'"'*) fail "产品配置项 $key 不支持转义双引号" ;;
      esac
    else
      case "$value" in
        *[[:space:]]*) fail "产品配置项 $key 含空格时必须使用双引号" ;;
      esac
    fi

    case "$value" in
      *'$('*|*'${'*|*'`'*|*';'*|*'|'*|*'&'*|*'<'*|*'>'*)
        fail "产品配置项 $key 含有不允许的表达式或控制字符"
        ;;
    esac

    printf -v "$key" '%s' "$value"
    seen_keys="${seen_keys}${key}"$'\n'
  done < "$MANIFEST"
}

check_manifest_comments() {
  perl -ne '
    utf8::decode($_);
    if (/^([A-Z][A-Z0-9_]*)=/) {
      if (!defined($previous) || $previous !~ /^#[^#]/ || $previous !~ /\p{Han}/) {
        print STDERR "配置项 $1 前必须紧邻一行中文注释\n";
        $invalid = 1;
      }
    }
    $previous = $_ if /\S/;
    END { exit($invalid ? 1 : 0); }
  ' "$MANIFEST" || fail "产品配置中的每个配置项都必须紧邻一行中文注释"
}

validate_version() {
  local label="$1"
  local value="$2"
  [[ "$value" =~ ^[0-9]+\.[0-9]+\.[0-9]+(\.[0-9]+)?(-[0-9A-Za-z.-]+)?$ ]] || fail "$label 版本号格式不正确：$value"
}

validate_slug() {
  local label="$1"
  local value="$2"
  [[ "$value" =~ ^[a-z][a-z0-9-]*$ ]] || fail "$label 必须是小写字母开头的稳定编码：$value"
}

validate_stable_slug() {
  local label="$1"
  local value="$2"
  validate_slug "$label" "$value"
  case "-$value-" in
    *-pro-*|*-community-*|*-commercial-*|*-enterprise-*)
      fail "$label 不得包含发行版本标识：$value"
      ;;
  esac
  case "$value" in
    *pro|*community|*commercial|*enterprise)
      fail "$label 不得包含紧凑发行版本标识：$value"
      ;;
  esac
}

validate_display_value() {
  local key="$1"
  local value="$2"
  [ -n "$value" ] || fail "产品配置项 $key 不能为空"
  case "$value" in
    *$'\n'*|*$'\r'*|*$'\t'*) fail "产品配置项 $key 不得包含控制字符" ;;
  esac
}

validate_stable_display_value() {
  local key="$1"
  local value="$2"
  local release_word flagship_word commercial_word community_word open_source_word enterprise_word pattern
  validate_display_value "$key" "$value"
  release_word='p''ro'
  flagship_word='旗''舰版'
  commercial_word='商''业版'
  community_word='社''区版'
  open_source_word='开''源版'
  enterprise_word='企''业版'
  pattern="(^|[^[:alnum:]])(${release_word}|community|commercial|enterprise)([^[:alnum:]]|$)|(^|[^[:alnum:]])(professional|open[[:space:]_-]+source)[[:space:]_-]+edition([^[:alnum:]]|$)|${flagship_word}|${commercial_word}|${community_word}|${open_source_word}|${enterprise_word}"
  if printf '%s\n' "$value" | grep -iqE "$pattern"; then
    fail "产品配置项 $key 不得包含发行版本标识"
  fi
}

split_protected_paths() {
  local old_ifs="$IFS"
  local had_noglob=false
  case "$THINGLINKS_SYNC_PROTECTED_PATHS" in
    ,*|*,|*,,*) fail "同步保护路径不能包含空项" ;;
  esac
  case "$-" in
    *f*) had_noglob=true ;;
  esac
  set -f
  IFS=','
  read -r -a PROTECTED_PATHS <<< "$THINGLINKS_SYNC_PROTECTED_PATHS" || fail "同步保护路径无法解析"
  IFS="$old_ifs"
  [ "$had_noglob" = true ] || set +f
}

has_exact_protected_path() {
  local relative_path="$1"
  local protected
  for protected in "${PROTECTED_PATHS[@]}"; do
    [ "$protected" = "$relative_path" ] && return 0
  done
  return 1
}

check_protected_paths() {
  split_protected_paths
  [ "${#PROTECTED_PATHS[@]}" -gt 0 ] || fail "同步保护路径不能为空"

  local protected seen_paths
  seen_paths=$'\n'
  for protected in "${PROTECTED_PATHS[@]}"; do
    [ -n "$protected" ] || fail "同步保护路径不能包含空项"
    case "$protected" in
      ../LICENSE) ;;
      /*|.|..|./*|*/.|*/./*|../*|*/..|*'/../'*|*//*|*/|*'*'*|*'?'*|*'['*|*']'*|*'\'*|*[[:space:]]*)
        fail "同步保护路径必须是明确的仓库相对路径：$protected"
        ;;
    esac
    [[ "$protected" =~ ^[A-Za-z0-9._/-]+$ ]] \
      || fail "同步保护路径包含不安全字符：$protected"
    case "$seen_paths" in
      *$'\n'"$protected"$'\n'*) fail "同步保护路径重复：$protected" ;;
    esac
    seen_paths="${seen_paths}${protected}"$'\n'
    [ -e "$PROJECT_ROOT/$protected" ] || fail "同步保护路径不存在：$protected"
  done

  has_exact_protected_path '.thinglinks-product.env' \
    || fail "同步保护路径必须包含产品清单：.thinglinks-product.env"
  if [ -e "$PROJECT_ROOT/LICENSE" ]; then
    has_exact_protected_path 'LICENSE' || fail "同步保护路径必须包含基础授权文件：LICENSE"
  fi
  has_exact_protected_path "$THINGLINKS_LICENSE_FILE" \
    || fail "同步保护路径必须包含附加授权文件：$THINGLINKS_LICENSE_FILE"
}

check_required_values() {
  local key
  for key in "${MANIFEST_KEYS[@]}"; do
    [ -n "${!key:-}" ] || fail "产品配置项 $key 不能为空"
  done

  validate_stable_slug "产品编码" "$THINGLINKS_PRODUCT_CODE"
  validate_stable_display_value THINGLINKS_PRODUCT_NAME "$THINGLINKS_PRODUCT_NAME"
  validate_stable_display_value THINGLINKS_PRODUCT_NAME_ZH "$THINGLINKS_PRODUCT_NAME_ZH"
  validate_stable_slug "组件编码" "$THINGLINKS_COMPONENT_CODE"
  validate_stable_display_value THINGLINKS_COMPONENT_NAME "$THINGLINKS_COMPONENT_NAME"
  validate_version "Cloud" "$THINGLINKS_COMPONENT_VERSION"
  validate_version "Util" "$THINGLINKS_UTIL_VERSION"
  validate_stable_slug "Maven artifactId" "$THINGLINKS_MAVEN_ARTIFACT_ID"
  [ "$THINGLINKS_COMPONENT_CODE" = "$THINGLINKS_MAVEN_ARTIFACT_ID" ] || fail "组件编码必须与 Maven artifactId 保持一致"
  [[ "$THINGLINKS_EDITION_CODE" =~ ^(community|commercial)$ ]] || fail "发行版本编码不在允许范围内"
  validate_display_value THINGLINKS_EDITION_NAME_ZH "$THINGLINKS_EDITION_NAME_ZH"
  validate_display_value THINGLINKS_EDITION_NAME_EN "$THINGLINKS_EDITION_NAME_EN"
  [[ "$THINGLINKS_LICENSE_MODEL" =~ ^(open-source|commercial)$ ]] \
    || fail "授权模型编码仅允许 open-source、commercial：$THINGLINKS_LICENSE_MODEL"
  case "${THINGLINKS_EDITION_CODE}:${THINGLINKS_LICENSE_MODEL}" in
    community:open-source|commercial:commercial) ;;
    *) fail "发行版本与授权模型不匹配：${THINGLINKS_EDITION_CODE}/${THINGLINKS_LICENSE_MODEL}" ;;
  esac
  case "$THINGLINKS_LICENSE_FILE" in
    LICENSE|../LICENSE) ;;
    *) fail "授权文件必须为 LICENSE：$THINGLINKS_LICENSE_FILE" ;;
  esac
  [ -f "$PROJECT_ROOT/$THINGLINKS_LICENSE_FILE" ] || fail "附加授权文件不存在：$THINGLINKS_LICENSE_FILE"
  [ "$THINGLINKS_PRODUCT_MANIFEST_VERSION" = "1" ] || fail "当前脚本仅支持清单格式版本 1"
  check_protected_paths
}

install_atomically() {
  local source_file="$1"
  local target_file="$2"
  local staged_file
  if ! assert_product_lock_owned; then
    return 1
  fi
  staged_file="$(mktemp "$(dirname "$target_file")/.thinglinks-product.XXXXXX")" || return 1
  if ! cp -p "$source_file" "$staged_file"; then
    rm -f "$staged_file"
    return 1
  fi
  if ! assert_product_lock_owned; then
    rm -f "$staged_file"
    return 1
  fi
  if ! mv -f "$staged_file" "$target_file"; then
    rm -f "$staged_file"
    return 1
  fi
  after_managed_file_replaced "$target_file"
}

backup_state() {
  local backup_dir="$1"
  local index
  for ((index = 0; index < ${#STATE_FILES[@]}; index++)); do
    cp -p "${STATE_FILES[$index]}" "$backup_dir/state-$index" || return 1
  done
}

restore_state() {
  local backup_dir="$1"
  local index
  for ((index = 0; index < ${#STATE_FILES[@]}; index++)); do
    install_atomically "$backup_dir/state-$index" "${STATE_FILES[$index]}" || return 1
  done
}

render_files() {
  local work_dir index
  work_dir="$(mktemp -d "${TMPDIR:-/tmp}/thinglinks-product-render.XXXXXX")" || fail "无法创建产品配置渲染临时目录"

  for ((index = 1; index < ${#STATE_FILES[@]}; index++)); do
    if ! cp -p "${STATE_FILES[$index]}" "$work_dir/state-$index"; then
      rm -rf "$work_dir"
      fail "无法准备产品配置渲染文件：${STATE_FILES[$index]}"
    fi
  done

  if ! THINGLINKS_ARTIFACT_ID="$THINGLINKS_MAVEN_ARTIFACT_ID" THINGLINKS_COMPONENT_NAME_VALUE="$THINGLINKS_COMPONENT_NAME" perl -0pi -e '
    $artifact = s{(</parent>\s*<artifactId>)[^<]+(</artifactId>)}{$1.$ENV{THINGLINKS_ARTIFACT_ID}.$2}ge;
    $description = s{(<description>)[^<]+(</description>)}{$1.$ENV{THINGLINKS_COMPONENT_NAME_VALUE}.$2}ge;
    END { exit(($artifact == 1 && $description == 1) ? 0 : 1); }
  ' "$work_dir/state-1"; then
    rm -rf "$work_dir"
    fail "根 POM 的组件坐标或名称无法唯一定位"
  fi

  if ! THINGLINKS_COMPONENT_VALUE="$THINGLINKS_COMPONENT_VERSION" THINGLINKS_UTIL_VALUE="$THINGLINKS_UTIL_VERSION" perl -0pi -e '
    $parent = s{(<artifactId>thinglinks-parent</artifactId>\s*<version>)[^<]+(</version>)}{$1.$ENV{THINGLINKS_UTIL_VALUE}.$2}ge;
    $revision = s{(<revision>)[^<]+(</revision>)}{$1.$ENV{THINGLINKS_COMPONENT_VALUE}.$2}ge;
    $util = s{(<thinglinks-util\.version>)[^<]+(</thinglinks-util\.version>)}{$1.$ENV{THINGLINKS_UTIL_VALUE}.$2}ge;
    END { exit(($parent == 1 && $revision == 1 && $util == 1) ? 0 : 1); }
  ' "$work_dir/state-2"; then
    rm -rf "$work_dir"
    fail "依赖父 POM 的版本字段无法唯一定位"
  fi

  if ! THINGLINKS_COMPONENT_VALUE="$THINGLINKS_COMPONENT_VERSION" THINGLINKS_LICENSE_ROOT_VALUE="$(expected_license_root)" perl -0pi -e '
    $revision = s{(<revision>)[^<]+(</revision>)}{$1.$ENV{THINGLINKS_COMPONENT_VALUE}.$2}ge;
    $root = s{(<thinglinks\.license\.root>)[^<]+(</thinglinks\.license\.root>)}{$1.$ENV{THINGLINKS_LICENSE_ROOT_VALUE}.$2}ge;
    END { exit(($revision == 1 && $root == 1) ? 0 : 1); }
  ' "$work_dir/state-3"; then
    rm -rf "$work_dir"
    fail "SDK POM 的版本或许可文件目录无法唯一定位"
  fi

  if [ -n "$SWAGGER_STATE_INDEX" ] && ! render_swagger_license "$work_dir/state-$SWAGGER_STATE_INDEX"; then
    rm -rf "$work_dir"
    fail "Swagger 配置的许可信息无法唯一定位：$SWAGGER_CONFIG"
  fi

  for ((index = 1; index < ${#STATE_FILES[@]}; index++)); do
    if ! render_pom_license "$work_dir/state-$index"; then
      rm -rf "$work_dir"
      fail "POM 许可信息无法按授权模型刷新：${STATE_FILES[$index]}"
    fi
  done

  for ((index = 1; index < ${#STATE_FILES[@]}; index++)); do
    if ! install_atomically "$work_dir/state-$index" "${STATE_FILES[$index]}"; then
      rm -rf "$work_dir"
      return 1
    fi
  done
  if ! assert_product_lock_owned; then
    rm -rf "$work_dir"
    return 1
  fi
  rm -rf "$work_dir"
  printf '已根据 %s 刷新 Maven 坐标与版本。\n' "$MANIFEST"
}

assert_root_pom_identity() {
  THINGLINKS_EXPECTED_ARTIFACT_ID="$THINGLINKS_MAVEN_ARTIFACT_ID" \
    THINGLINKS_EXPECTED_COMPONENT_NAME="$THINGLINKS_COMPONENT_NAME" perl -0ne '
    s/<!--.*?-->//sg;
    $artifact = () = m{</parent>\s*<artifactId>\s*\Q$ENV{THINGLINKS_EXPECTED_ARTIFACT_ID}\E\s*</artifactId>}g;
    $description = () = m{<description>\s*\Q$ENV{THINGLINKS_EXPECTED_COMPONENT_NAME}\E\s*</description>}g;
    END { exit(($artifact == 1 && $description == 1) ? 0 : 1); }
  ' "$ROOT_POM" || fail "$ROOT_POM 的组件坐标或名称未与产品清单一致"
}

assert_xml_tag_value() {
  local file="$1"
  local tag="$2"
  local expected="$3"
  THINGLINKS_XML_TAG="$tag" THINGLINKS_EXPECTED_VALUE="$expected" perl -0ne '
    s/<!--.*?-->//sg;
    $tag = quotemeta($ENV{THINGLINKS_XML_TAG});
    $expected = $ENV{THINGLINKS_EXPECTED_VALUE};
    $count = () = /<$tag>\s*\Q$expected\E\s*<\/$tag>/g;
    END { exit($count == 1 ? 0 : 1); }
  ' "$file" || fail "$file 的 $tag 未精确同步为 $expected"
}

assert_dependencies_parent_version() {
  THINGLINKS_EXPECTED_VERSION="$THINGLINKS_UTIL_VERSION" perl -0ne '
    s/<!--.*?-->//sg;
    $count = () = /<artifactId>\s*thinglinks-parent\s*<\/artifactId>\s*<version>\s*\Q$ENV{THINGLINKS_EXPECTED_VERSION}\E\s*<\/version>/g;
    END { exit($count == 1 ? 0 : 1); }
  ' "$DEPENDENCIES_POM" || fail "$DEPENDENCIES_POM 的 thinglinks-parent 版本未精确同步为 $THINGLINKS_UTIL_VERSION"
}

# 授权一致性：LICENSE、授权说明文件和 POM 许可信息必须属于本发行版本，防止跨版本同步时混入另一版本的授权内容。
# 开源授权模型的 LICENSE 必须是未经修改的 Apache License 2.0 原文：去除 BOM、统一换行后比对 SHA-256。
APACHE_LICENSE_SHA256='cfc7749b96f63bd31c3c42b5c471bf756814053e847c10f3eb003417bc523d30'
COMMERCIAL_LICENSE_TITLE='thinglinks 商''业版许可协议'
# Perl 正则：品牌与名称之间允许无空格或换行，大小写不敏感。
COMMERCIAL_LICENSE_NAME_PATTERN='thinglinks\s*(?:商''业版许可协议|Commercial\s+License|商用版ライセンス|상용\s*라이선스)'
# 已停用的许可名称和授权文件，任何发行版本的授权说明文件都不得再出现。
RETIRED_LICENSE_NAME_PATTERN='thinglinks\s*(?:开''源许可协议|Open\s+Source\s+License|オープンソースライセンス|오픈\s*소스\s*라이선스)|LICENSE-COMMERCIAL'
MANAGED_POM_LICENSE_PATTERN='thinglinks\s*(?:Open\s+Source|Commercial)\s+License'
EDITION_LICENSE_DOCS=(README.md README.zh-CN.md README.ja.md README.ko.md licenses/README.md NOTICE)
# 商业授权模型的 README 与 licenses/README.md 必须引用商业版许可，防止被另一发行版本的同名文件覆盖。
COMMERCIAL_LICENSE_STATEMENT_DOCS=(README.md README.zh-CN.md README.ja.md README.ko.md licenses/README.md)

load_license_expectations() {
  case "$THINGLINKS_LICENSE_MODEL" in
    open-source)
      FOREIGN_LICENSE_NAME_PATTERN="$COMMERCIAL_LICENSE_NAME_PATTERN|$RETIRED_LICENSE_NAME_PATTERN"
      POM_LICENSE_NAME='Apache License, Version 2.0'
      POM_LICENSE_URL='https://www.apache.org/licenses/LICENSE-2.0'
      POM_LICENSE_DISTRIBUTION='repo'
      POM_LICENSE_COMMENTS=''
      ;;
    commercial)
      FOREIGN_LICENSE_NAME_PATTERN="$RETIRED_LICENSE_NAME_PATTERN"
      POM_LICENSE_NAME='thinglinks Commercial License'
      POM_LICENSE_URL='https://mqttsnet.com'
      POM_LICENSE_DISTRIBUTION='manual'
      POM_LICENSE_COMMENTS='Proprietary software. See LICENSE.'
      ;;
    *) fail "授权模型编码仅允许 open-source、commercial：$THINGLINKS_LICENSE_MODEL" ;;
  esac
}

license_file_first_line() {
  local line
  line="$(head -n 1 "$1" | tr -d '\r')"
  printf '%s' "${line#$'\xEF\xBB\xBF'}"
}

license_text_sha256() {
  perl -MDigest::SHA=sha256_hex -0777 -ne 's/\A\xEF\xBB\xBF//; s/\r\n/\n/g; print sha256_hex($_)' "$1"
}

list_project_poms() {
  find "$PROJECT_ROOT" \( -name target -o -name node_modules -o -name .git -o -name .claude \) -prune \
    -o -type f -name pom.xml -print | LC_ALL=C sort
}

# 输出匹配位置（文件:行号: 内容）；XML 文件忽略注释，匹配可以跨行。
find_license_text() {
  local pattern="$1"
  shift
  [ "$#" -gt 0 ] || return 0
  THINGLINKS_SCAN_PATTERN="$pattern" perl -0777 -ne '
    my $pattern = $ENV{THINGLINKS_SCAN_PATTERN};
    my $text = $_;
    $text =~ s{<!--(.*?)-->}{"\n" x ($1 =~ tr/\n//)}gse if $ARGV =~ /\.xml\z/;
    while ($text =~ /$pattern/gi) {
      my $line = 1 + (substr($text, 0, $-[0]) =~ tr/\n//);
      (my $match = $&) =~ s/\s+/ /g;
      print "$ARGV:$line: $match\n";
    }
  ' "$@"
}

collect_license_scan_files() {
  local doc
  LICENSE_SCAN_FILES=()
  for doc in "${EDITION_LICENSE_DOCS[@]}"; do
    [ -f "$PROJECT_ROOT/$doc" ] || continue
    has_exact_protected_path "$doc" || fail "同步保护路径必须包含本发行版本的授权说明文件：$doc"
    LICENSE_SCAN_FILES+=("$PROJECT_ROOT/$doc")
  done
}

assert_no_foreign_license_docs() {
  local matches
  collect_license_scan_files
  [ "${#LICENSE_SCAN_FILES[@]}" -gt 0 ] || return 0
  matches="$(find_license_text "$FOREIGN_LICENSE_NAME_PATTERN" "${LICENSE_SCAN_FILES[@]}")"
  [ -z "$matches" ] || fail "授权说明文件中有不属于本发行版本的授权信息，请恢复为本仓库自身的内容："$'\n'"$matches"
  assert_commercial_license_statement
}

assert_commercial_license_statement() {
  local doc missing=()
  [ "$THINGLINKS_LICENSE_MODEL" = 'commercial' ] || return 0
  for doc in "${COMMERCIAL_LICENSE_STATEMENT_DOCS[@]}"; do
    [ -f "$PROJECT_ROOT/$doc" ] || continue
    [ -n "$(find_license_text "$COMMERCIAL_LICENSE_NAME_PATTERN" "$PROJECT_ROOT/$doc")" ] || missing+=("$doc")
  done
  [ "${#missing[@]}" -eq 0 ] \
    || fail "以下授权说明文件未引用本发行版本的许可（$COMMERCIAL_LICENSE_TITLE），可能已被另一发行版本的同名文件覆盖，请恢复为本仓库自身的内容：${missing[*]}"
}

LICENSE_MANAGED_POMS=("$ROOT_POM" "$DEPENDENCIES_POM" "$SDK_POM")
LICENSE_PRIMARY_POM="$DEPENDENCIES_POM"
# 发布构件的 POM 必须声明许可；其余受管 POM（如只聚合模块的根 POM）不声明。
LICENSE_REQUIRED_POMS=("$DEPENDENCIES_POM" "$SDK_POM")

is_license_required_pom() {
  local pom
  for pom in "${LICENSE_REQUIRED_POMS[@]}"; do
    [ "$pom" = "$1" ] && return 0
  done
  return 1
}

is_license_managed_pom() {
  local pom
  for pom in "${LICENSE_MANAGED_POMS[@]}"; do
    [ "$pom" = "$1" ] && return 0
  done
  return 1
}

# 按授权模型重写受管 POM 的 <licenses> 段；只处理注释以外的内容。
render_pom_license() {
  local file="$1"
  load_license_expectations
  THINGLINKS_POM_LICENSE_NAME="$POM_LICENSE_NAME" \
    THINGLINKS_POM_LICENSE_URL="$POM_LICENSE_URL" \
    THINGLINKS_POM_LICENSE_DISTRIBUTION="$POM_LICENSE_DISTRIBUTION" \
    THINGLINKS_POM_LICENSE_COMMENTS="$POM_LICENSE_COMMENTS" perl -0pi -e '
    sub licenses_block {
      my ($indent) = @_;
      my $unit = $indent =~ /\t/ ? "\t" : "    ";
      my ($inner, $leaf) = ($indent . $unit, $indent . $unit . $unit);
      return "${indent}<licenses>\n${inner}<license>\n"
        . "${leaf}<name>$ENV{THINGLINKS_POM_LICENSE_NAME}</name>\n"
        . "${leaf}<url>$ENV{THINGLINKS_POM_LICENSE_URL}</url>\n"
        . "${leaf}<distribution>$ENV{THINGLINKS_POM_LICENSE_DISTRIBUTION}</distribution>\n"
        . (length $ENV{THINGLINKS_POM_LICENSE_COMMENTS}
          ? "${leaf}<comments>$ENV{THINGLINKS_POM_LICENSE_COMMENTS}</comments>\n" : q{})
        . "${inner}</license>\n${indent}</licenses>";
    }
    my @parts = split /(<!--.*?-->)/s, $_;
    for (my $index = 0; $index < @parts; $index += 2) {
      $parts[$index] =~ s{([ \t]*)<licenses>.*?</licenses>}{licenses_block($1)}gse;
    }
    $_ = join q{}, @parts;
  ' "$file"
}

# 受管 POM 的 <licenses> 段必须恰好是一个与授权模型一致的许可块；发布构件的 POM 必须声明许可。
assert_managed_pom_license() {
  local pom="$1" required="$2"
  THINGLINKS_POM_LICENSE_NAME="$POM_LICENSE_NAME" \
    THINGLINKS_POM_LICENSE_URL="$POM_LICENSE_URL" \
    THINGLINKS_POM_LICENSE_DISTRIBUTION="$POM_LICENSE_DISTRIBUTION" \
    THINGLINKS_POM_LICENSE_COMMENTS="$POM_LICENSE_COMMENTS" \
    THINGLINKS_POM_LICENSE_REQUIRED="$required" perl -0777 -ne '
    s/<!--.*?-->//sg;
    my @sections = m{<licenses>(.*?)</licenses>}gs;
    exit 0 if !@sections && !$ENV{THINGLINKS_POM_LICENSE_REQUIRED};
    exit 1 unless @sections == 1;
    my @licenses = $sections[0] =~ m{<license>(.*?)</license>}gs;
    exit 1 unless @licenses == 1;
    my %expected = (
      name => $ENV{THINGLINKS_POM_LICENSE_NAME},
      url => $ENV{THINGLINKS_POM_LICENSE_URL},
      distribution => $ENV{THINGLINKS_POM_LICENSE_DISTRIBUTION},
      comments => $ENV{THINGLINKS_POM_LICENSE_COMMENTS},
    );
    for my $tag (keys %expected) {
      my @values = $licenses[0] =~ m{<$tag>\s*(.*?)\s*</$tag>}gs;
      if (!length $expected{$tag}) { exit 1 if @values; next; }
      exit 1 unless @values == 1 && $values[0] eq $expected{$tag};
    }
    exit 0;
  ' "$pom" || fail "$pom 的许可信息未与授权模型一致（应为 $POM_LICENSE_NAME），请执行 render"
}

# SDK 打包时附带的 LICENSE、NOTICE 所在目录：开源版单仓库布局位于 Cloud 的上一级目录。
expected_license_root() {
  case "$THINGLINKS_LICENSE_FILE" in
    ../LICENSE) printf '%s' '${maven.multiModuleProjectDirectory}/..' ;;
    *) printf '%s' '${maven.multiModuleProjectDirectory}' ;;
  esac
}

# Swagger 文档（common.yml 的 swagger 段）中的 license、licenseUrl 与 POM 许可信息一致。
SWAGGER_LICENSE_SCAN='
  BEGIN { ($in, $indent, $name, $url, $bad) = (0, -1, 0, 0, 0); }
  if (/^(\s*)swagger:/) { ($in, $indent) = (1, length $1); }
  elsif ($in && /^(\s*)\S/ && length($1) <= $indent) { $in = 0; }
'

render_swagger_license() {
  load_license_expectations
  THINGLINKS_SWAGGER_LICENSE="$POM_LICENSE_NAME" THINGLINKS_SWAGGER_LICENSE_URL="$POM_LICENSE_URL" \
    perl -pi -e "$SWAGGER_LICENSE_SCAN"'
    if ($in) {
      $name += s/^(\s+license:)[ \t].*/$1 $ENV{THINGLINKS_SWAGGER_LICENSE}/;
      $url += s/^(\s+licenseUrl:)[ \t].*/$1 $ENV{THINGLINKS_SWAGGER_LICENSE_URL}/;
    }
    END { exit(($name == 1 && $url == 1) ? 0 : 1); }
  ' "$1"
}

assert_swagger_license() {
  [ -n "$SWAGGER_STATE_INDEX" ] || return 0
  load_license_expectations
  THINGLINKS_SWAGGER_LICENSE="$POM_LICENSE_NAME" THINGLINKS_SWAGGER_LICENSE_URL="$POM_LICENSE_URL" \
    perl -ne "$SWAGGER_LICENSE_SCAN"'
    if ($in && /^\s+license:[ \t]*(.*?)\s*$/) { $name++; $bad = 1 if $1 ne $ENV{THINGLINKS_SWAGGER_LICENSE}; }
    if ($in && /^\s+licenseUrl:[ \t]*(.*?)\s*$/) { $url++; $bad = 1 if $1 ne $ENV{THINGLINKS_SWAGGER_LICENSE_URL}; }
    END { exit(($name == 1 && $url == 1 && !$bad) ? 0 : 1); }
  ' "$SWAGGER_CONFIG" || fail "Swagger 配置的许可信息未与授权模型一致（应为 $POM_LICENSE_NAME），请执行 render：$SWAGGER_CONFIG"
}

check_license_consistency() {
  local license_path="$PROJECT_ROOT/$THINGLINKS_LICENSE_FILE" pom matches other_poms=()
  load_license_expectations
  case "$THINGLINKS_LICENSE_MODEL" in
    open-source)
      [ "$(license_text_sha256 "$license_path")" = "$APACHE_LICENSE_SHA256" ] \
        || fail "授权文件与授权模型不一致：开源授权模型的 $THINGLINKS_LICENSE_FILE 必须是未经修改的 Apache License 2.0 原文"
      ;;
    commercial)
      [ "$(license_file_first_line "$license_path")" = "$COMMERCIAL_LICENSE_TITLE" ] \
        || fail "授权文件与授权模型不一致：$THINGLINKS_LICENSE_FILE 的首行应为 $COMMERCIAL_LICENSE_TITLE"
      ;;
  esac
  assert_no_foreign_license_docs
  for pom in "${LICENSE_MANAGED_POMS[@]}"; do
    [ -f "$pom" ] || continue
    if is_license_required_pom "$pom"; then
      assert_managed_pom_license "$pom" 1
    else
      assert_managed_pom_license "$pom" ''
    fi
  done
  while IFS= read -r pom; do
    is_license_managed_pom "$pom" || other_poms+=("$pom")
  done < <(list_project_poms)
  if [ "${#other_poms[@]}" -gt 0 ]; then
    matches="$(find_license_text "$MANAGED_POM_LICENSE_PATTERN" "${other_poms[@]}")"
    [ -z "$matches" ] || fail "以下 POM 不应声明 thinglinks 许可（由 $LICENSE_PRIMARY_POM 统一声明），请删除对应的许可块："$'\n'"$matches"
  fi
}

check() {
  check_manifest_comments
  check_required_values
  check_license_consistency
  assert_root_pom_identity
  assert_dependencies_parent_version
  assert_xml_tag_value "$DEPENDENCIES_POM" revision "$THINGLINKS_COMPONENT_VERSION"
  assert_xml_tag_value "$DEPENDENCIES_POM" thinglinks-util.version "$THINGLINKS_UTIL_VERSION"
  assert_xml_tag_value "$SDK_POM" revision "$THINGLINKS_COMPONENT_VERSION"
  assert_xml_tag_value "$SDK_POM" thinglinks.license.root "$(expected_license_root)"
  assert_swagger_license
  printf '产品配置和生成引用检查通过。\n'
}

set_manifest_value_atomically() {
  local key="$1"
  local value="$2"
  local staged_file
  if ! assert_product_lock_owned; then
    return 1
  fi
  staged_file="$(mktemp "$(dirname "$MANIFEST")/.thinglinks-manifest.XXXXXX")" || fail "无法创建产品清单临时文件"
  if ! cp -p "$MANIFEST" "$staged_file"; then
    rm -f "$staged_file"
    fail "无法准备产品清单临时文件"
  fi
  if ! THINGLINKS_KEY="$key" THINGLINKS_VALUE="$value" perl -pi -e '
    if (/^\Q$ENV{THINGLINKS_KEY}\E=/) {
      $_ = "$ENV{THINGLINKS_KEY}=$ENV{THINGLINKS_VALUE}\n";
      $count++;
    }
    END { exit($count == 1 ? 0 : 1); }
  ' "$staged_file"; then
    rm -f "$staged_file"
    fail "产品配置项无法唯一定位：$key"
  fi
  if ! assert_product_lock_owned; then
    rm -f "$staged_file"
    return 1
  fi
  if ! mv -f "$staged_file" "$MANIFEST"; then
    rm -f "$staged_file"
    printf '错误：产品清单原子更新失败。\n' >&2
    return 1
  fi
  after_managed_file_replaced "$MANIFEST"
}

stop_transaction_after_lock_loss() {
  local backup_dir="$1"
  rm -rf "$backup_dir"
  fail "产品配置写锁归属丢失，事务已安全停止；已写入的受管文件保持当前状态，未执行无锁回滚"
}

rollback_transaction_or_fail() {
  local backup_dir="$1"
  local failure_message="$2"
  if ! product_lock_is_owned; then
    stop_transaction_after_lock_loss "$backup_dir"
  fi
  if ! restore_state "$backup_dir"; then
    if ! product_lock_is_owned; then
      stop_transaction_after_lock_loss "$backup_dir"
    fi
    rm -rf "$backup_dir"
    fail "${failure_message}，且自动回滚未完成，请从 Git 工作区恢复"
  fi
  rm -rf "$backup_dir"
  fail "${failure_message}，已恢复修改前状态"
}

transactional_render() {
  local backup_dir
  backup_dir="$(mktemp -d "${TMPDIR:-/tmp}/thinglinks-product-backup.XXXXXX")" || fail "无法创建产品配置备份目录"
  if ! backup_state "$backup_dir"; then
    rm -rf "$backup_dir"
    fail "无法备份产品配置受管文件"
  fi
  if ! (render_files && load_manifest && check && assert_product_lock_owned); then
    rollback_transaction_or_fail "$backup_dir" "渲染失败"
  fi
  rm -rf "$backup_dir"
}

transactional_set_version() {
  local key="$1"
  local label="$2"
  local new_version="$3"
  local backup_dir

  validate_version "$label" "$new_version"
  backup_dir="$(mktemp -d "${TMPDIR:-/tmp}/thinglinks-product-backup.XXXXXX")" || fail "无法创建产品配置备份目录"
  if ! backup_state "$backup_dir"; then
    rm -rf "$backup_dir"
    fail "无法备份产品配置受管文件"
  fi
  if ! (
    set_manifest_value_atomically "$key" "$new_version" &&
    load_manifest &&
    check_required_values &&
    render_files &&
    check &&
    assert_product_lock_owned
  ); then
    rollback_transaction_or_fail "$backup_dir" "版本更新失败"
  fi
  rm -rf "$backup_dir"
}

main() {
  local command="${1:-check}"

  case "$command" in
    check)
      [ "$#" -eq 0 ] || [ "$#" -eq 1 ] || fail "用法：$0 check"
      load_manifest
      check_required_values
      check
      ;;
    render)
      [ "$#" -eq 1 ] || fail "用法：$0 render"
      acquire_product_lock
      load_manifest
      check_required_values
      transactional_render
      ;;
    set-component-version)
      [ "$#" -eq 2 ] || fail "用法：$0 set-component-version <新版本>"
      acquire_product_lock
      load_manifest
      check_required_values
      transactional_set_version THINGLINKS_COMPONENT_VERSION Cloud "$2"
      ;;
    set-util-version)
      [ "$#" -eq 2 ] || fail "用法：$0 set-util-version <新版本>"
      acquire_product_lock
      load_manifest
      check_required_values
      transactional_set_version THINGLINKS_UTIL_VERSION Util "$2"
      ;;
    get-component-version|print-component-version)
      [ "$#" -eq 1 ] || fail "用法：$0 get-component-version"
      load_manifest
      check_required_values
      check_manifest_comments
      printf '%s\n' "$THINGLINKS_COMPONENT_VERSION"
      ;;
    *)
      fail "未知命令：${command}；可用命令：check、render、set-component-version、set-util-version、get-component-version"
      ;;
  esac
}

if [ "${BASH_SOURCE[0]}" = "$0" ]; then
  main "$@"
fi
