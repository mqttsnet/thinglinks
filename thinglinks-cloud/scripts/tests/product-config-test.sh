#!/usr/bin/env bash

set -euo pipefail

SOURCE_ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
FIXTURE_ROOT="$(mktemp -d "${TMPDIR:-/tmp}/thinglinks-product-config-test.XXXXXX")"
SOURCE_ARCHIVE_ROOT="$(mktemp -d "${TMPDIR:-/tmp}/thinglinks-product-config-archive-test.XXXXXX")"
trap 'rm -rf "$FIXTURE_ROOT" "$SOURCE_ARCHIVE_ROOT"' EXIT

copy_file() {
  local relative_path="$1"
  mkdir -p "$FIXTURE_ROOT/$(dirname "$relative_path")"
  cp "$SOURCE_ROOT/$relative_path" "$FIXTURE_ROOT/$relative_path"
}

fail_test() {
  printf '测试失败：%s\n' "$1" >&2
  exit 1
}

managed_fingerprint() {
  shasum -a 256 \
    "$FIXTURE_ROOT/.thinglinks-product.env" \
    "$FIXTURE_ROOT/pom.xml" \
    "$FIXTURE_ROOT/thinglinks-dependencies-parent/pom.xml" \
    "$FIXTURE_ROOT/thinglinks-sdk/pom.xml"
}

file_mode() {
  if [ "$(uname -s)" = "Darwin" ]; then
    stat -f '%Lp' "$1"
  else
    stat -c '%a' "$1"
  fi
}

replace_manifest_value() {
  local key="$1"
  local value="$2"
  THINGLINKS_TEST_KEY="$key" THINGLINKS_TEST_VALUE="$value" perl -0pi -e '
    s/^\Q$ENV{THINGLINKS_TEST_KEY}\E=.*$/$ENV{THINGLINKS_TEST_KEY}."=".$ENV{THINGLINKS_TEST_VALUE}/me
  ' "$FIXTURE_ROOT/.thinglinks-product.env"
}

read_manifest_value() {
  local key="$1"
  THINGLINKS_TEST_KEY="$key" perl -ne '
    if (/^\Q$ENV{THINGLINKS_TEST_KEY}\E=(.*)$/) {
      $value = $1;
      $value =~ s/^"//;
      $value =~ s/"$//;
      print $value;
      $count++;
    }
    END { exit($count == 1 ? 0 : 1); }
  ' "$FIXTURE_ROOT/.thinglinks-product.env"
}

for relative_path in \
  .thinglinks-product.env \
  pom.xml \
  scripts/product-config.sh \
  thinglinks-dependencies-parent/pom.xml \
  thinglinks-sdk/pom.xml \
  docs/config/nacos/DEFAULT_GROUP/common.yml; do
  copy_file "$relative_path"
done
# 授权文件与授权说明文件：独立仓库位于组件根目录，单仓库布局位于上一级目录。
base_license_root="$SOURCE_ROOT"
if [ ! -f "$base_license_root/LICENSE" ]; then
  base_license_root="$SOURCE_ROOT/.."
fi
cp "$base_license_root/LICENSE" "$FIXTURE_ROOT/LICENSE"
if [ -f "$base_license_root/licenses/Apache-2.0.txt" ]; then
  mkdir -p "$FIXTURE_ROOT/licenses"
  cp "$base_license_root/licenses/Apache-2.0.txt" "$FIXTURE_ROOT/licenses/Apache-2.0.txt"
fi
fixture_protected_paths='.thinglinks-product.env,LICENSE'
for license_doc in README.md README.zh-CN.md README.ja.md README.ko.md licenses/README.md NOTICE; do
  if [ -f "$SOURCE_ROOT/$license_doc" ]; then
    copy_file "$license_doc"
    fixture_protected_paths="$fixture_protected_paths,$license_doc"
  fi
done
printf '%s\n' '# 测试夹具变更记录' > "$FIXTURE_ROOT/CHANGELOG.md"
mkdir -p "$FIXTURE_ROOT/changelogs"
cp -R "$SOURCE_ROOT/changelogs/." "$FIXTURE_ROOT/changelogs/"
replace_manifest_value THINGLINKS_LICENSE_FILE LICENSE
# 夹具为独立仓库布局：SDK 打包的 LICENSE、NOTICE 位于多模块根目录。
perl -0pi -e 's{(<thinglinks\.license\.root>)[^<]+}{$1\$\{maven.multiModuleProjectDirectory\}}' "$FIXTURE_ROOT/thinglinks-sdk/pom.xml"
replace_manifest_value THINGLINKS_SYNC_PROTECTED_PATHS "$fixture_protected_paths,CHANGELOG.md,changelogs"
chmod +x "$FIXTURE_ROOT/scripts/product-config.sh"

git -C "$FIXTURE_ROOT" init -q
git -C "$FIXTURE_ROOT" config user.name ProductConfigTest
git -C "$FIXTURE_ROOT" config user.email product-config-test@localhost
git -C "$FIXTURE_ROOT" add -A
git -C "$FIXTURE_ROOT" commit -qm 'fixture'

"$FIXTURE_ROOT/scripts/product-config.sh" check >/dev/null

SOURCE_ARCHIVE_COMPONENT_ROOT="$SOURCE_ARCHIVE_ROOT/thinglinks-cloud"
mkdir -p "$SOURCE_ARCHIVE_COMPONENT_ROOT"
git -C "$FIXTURE_ROOT" archive HEAD | tar -x -C "$SOURCE_ARCHIVE_COMPONENT_ROOT"
mv "$SOURCE_ARCHIVE_COMPONENT_ROOT/LICENSE" "$SOURCE_ARCHIVE_ROOT/LICENSE"
perl -0pi -e '
  s{^THINGLINKS_LICENSE_FILE=.*$}{THINGLINKS_LICENSE_FILE=../LICENSE}m;
  s{^(THINGLINKS_SYNC_PROTECTED_PATHS=\.thinglinks-product\.env,)LICENSE,}{$1../LICENSE,}m;
' "$SOURCE_ARCHIVE_COMPONENT_ROOT/.thinglinks-product.env"
perl -0pi -e 's{(<thinglinks\.license\.root>)[^<]+}{$1\$\{maven.multiModuleProjectDirectory\}/..}' \
  "$SOURCE_ARCHIVE_COMPONENT_ROOT/thinglinks-sdk/pom.xml"
"$SOURCE_ARCHIVE_COMPONENT_ROOT/scripts/product-config.sh" check >/dev/null \
  || fail_test "不含 Git 元数据的源码归档必须能够执行产品配置检查"

BASELINE_COMPONENT_VERSION="$(read_manifest_value THINGLINKS_COMPONENT_VERSION)"
BASELINE_UTIL_VERSION="$(read_manifest_value THINGLINKS_UTIL_VERSION)"
BASELINE_ARTIFACT_ID="$(read_manifest_value THINGLINKS_MAVEN_ARTIFACT_ID)"
BASELINE_COMPONENT_NAME="$(read_manifest_value THINGLINKS_COMPONENT_NAME)"
TEST_NEW_COMPONENT_VERSION='9.8.7.6'
TEST_LOCK_LOSS_COMPONENT_VERSION='9.8.7.8'
TEST_MID_LOCK_LOSS_COMPONENT_VERSION='9.8.7.9'

PRODUCT_LOCK_REF='refs/thinglinks/product-config-lock'

create_product_lock_owner() {
  printf '%s\n' "$1" | git -C "$FIXTURE_ROOT" hash-object -w --stdin
}

set_product_lock_ref() {
  local owner_oid="$1"
  git -C "$FIXTURE_ROOT" update-ref "$PRODUCT_LOCK_REF" "$owner_oid" ''
}

product_lock_ref_oid() {
  git -C "$FIXTURE_ROOT" rev-parse --verify "$PRODUCT_LOCK_REF"
}

product_lock_ref_exists() {
  git -C "$FIXTURE_ROOT" show-ref --verify --quiet "$PRODUCT_LOCK_REF"
}

manifest_backup="$FIXTURE_ROOT/changelogs/.thinglinks-product.env.test-backup"
lock_error="$FIXTURE_ROOT/changelogs/.thinglinks-product-lock.test-error"
cp "$FIXTURE_ROOT/.thinglinks-product.env" "$manifest_backup"
replace_manifest_value THINGLINKS_COMPONENT_VERSION invalid-version
live_lock_oid="$(create_product_lock_owner "$$ live-test $(date +%s)")"
set_product_lock_ref "$live_lock_oid"
if "$FIXTURE_ROOT/scripts/product-config.sh" render >"$lock_error" 2>&1; then
  fail_test "已有写操作时 render 必须被拒绝"
fi
grep -Fq '正在执行' "$lock_error" \
  || fail_test "render 必须先检查写锁，再读取产品清单"
[ "$(product_lock_ref_oid)" = "$live_lock_oid" ] \
  || fail_test "当前进程持有的写锁不得被其他进程删除"
if "$FIXTURE_ROOT/scripts/product-config.sh" set-component-version "$TEST_NEW_COMPONENT_VERSION" >"$lock_error" 2>&1; then
  fail_test "已有写操作时 set-component-version 必须被拒绝"
fi
grep -Fq '正在执行' "$lock_error" \
  || fail_test "set-component-version 必须先检查写锁，再读取产品清单"
[ "$(product_lock_ref_oid)" = "$live_lock_oid" ] \
  || fail_test "版本写操作不得删除其他进程持有的写锁"
git -C "$FIXTURE_ROOT" update-ref -d "$PRODUCT_LOCK_REF" "$live_lock_oid"
rm -f "$lock_error"
mv "$manifest_backup" "$FIXTURE_ROOT/.thinglinks-product.env"

incomplete_lock_oid="$(create_product_lock_owner "$$ incomplete-owner")"
set_product_lock_ref "$incomplete_lock_oid"
if "$FIXTURE_ROOT/scripts/product-config.sh" render >/dev/null 2>&1; then
  fail_test "格式不完整的锁所有者信息不得被当作失效锁删除"
fi
[ "$(product_lock_ref_oid)" = "$incomplete_lock_oid" ] \
  || fail_test "格式不完整的锁所有者信息必须保留供人工检查"
git -C "$FIXTURE_ROOT" update-ref -d "$PRODUCT_LOCK_REF" "$incomplete_lock_oid"

stale_lock_oid="$(create_product_lock_owner '99999999 stale-test 0')"
set_product_lock_ref "$stale_lock_oid"
"$FIXTURE_ROOT/scripts/product-config.sh" render >/dev/null \
  || fail_test "失效写锁应被安全回收"
if product_lock_ref_exists; then
  fail_test "成功 render 后不得残留写锁引用"
fi

stale_lock_owner='99999999 stale-before-owner-change 0'
stale_lock_oid="$(create_product_lock_owner "$stale_lock_owner")"
replacement_lock_owner="$$ replacement-live $(date +%s)"
replacement_lock_oid="$(create_product_lock_owner "$replacement_lock_owner")"
set_product_lock_ref "$stale_lock_oid"
if (
  source "$FIXTURE_ROOT/scripts/product-config.sh"
  read_product_lock_owner() {
    local owner_oid="$1"
    if [ "$owner_oid" = "$stale_lock_oid" ]; then
      git -C "$PROJECT_ROOT" update-ref "$PRODUCT_LOCK_REF" "$replacement_lock_oid" "$stale_lock_oid"
      printf '%s\n' "$stale_lock_owner"
    else
      git -C "$PROJECT_ROOT" cat-file blob "$owner_oid"
    fi
  }
  acquire_product_lock
) >"$lock_error" 2>&1; then
  fail_test "回收检查期间锁归属变化时写操作必须被拒绝"
fi
grep -Fq '正在执行' "$lock_error" \
  || fail_test "锁归属变化后必须识别后来出现的活动写锁"
[ "$(product_lock_ref_oid)" = "$replacement_lock_oid" ] \
  || fail_test "CAS 回收不得删除后来出现的活动写锁"
git -C "$FIXTURE_ROOT" update-ref -d "$PRODUCT_LOCK_REF" "$replacement_lock_oid"
rm -f "$lock_error"

lock_loss_tmp="$FIXTURE_ROOT/lock-loss-tmp"
mkdir -p "$lock_loss_tmp"
root_lock_loss_backup="$FIXTURE_ROOT/changelogs/.root-pom.lock-loss-backup"
dependencies_lock_loss_backup="$FIXTURE_ROOT/changelogs/.dependencies-pom.lock-loss-backup"
sdk_lock_loss_backup="$FIXTURE_ROOT/changelogs/.sdk-pom.lock-loss-backup"
for lock_loss_after_write in 1 2; do
  cp -p "$FIXTURE_ROOT/pom.xml" "$root_lock_loss_backup"
  cp -p "$FIXTURE_ROOT/thinglinks-dependencies-parent/pom.xml" "$dependencies_lock_loss_backup"
  cp -p "$FIXTURE_ROOT/thinglinks-sdk/pom.xml" "$sdk_lock_loss_backup"
  replacement_lock_owner="$$ replacement-mid-transaction-$lock_loss_after_write $(date +%s)"
  replacement_lock_oid="$(create_product_lock_owner "$replacement_lock_owner")"
  if [ "$lock_loss_after_write" -eq 1 ]; then
    lock_loss_sentinel_target="$FIXTURE_ROOT/thinglinks-dependencies-parent/pom.xml"
  else
    lock_loss_sentinel_target="$FIXTURE_ROOT/thinglinks-sdk/pom.xml"
  fi
  lock_loss_sentinel="new-owner-sentinel-after-write-$lock_loss_after_write"

  if (
    export TMPDIR="$lock_loss_tmp"
    source "$FIXTURE_ROOT/scripts/product-config.sh"
    acquire_product_lock
    load_manifest
    check_required_values
    THINGLINKS_COMPONENT_VERSION="$TEST_MID_LOCK_LOSS_COMPONENT_VERSION"
    THINGLINKS_UTIL_VERSION="$TEST_MID_LOCK_LOSS_COMPONENT_VERSION"
    managed_write_count=0
    after_managed_file_replaced() {
      managed_write_count=$((managed_write_count + 1))
      if [ "$managed_write_count" -eq "$lock_loss_after_write" ]; then
        git -C "$PROJECT_ROOT" update-ref "$PRODUCT_LOCK_REF" "$replacement_lock_oid" "$PRODUCT_LOCK_OID"
        printf '%s\n' "$lock_loss_sentinel" > "$lock_loss_sentinel_target"
      fi
    }
    transactional_render
  ) >"$lock_error" 2>&1; then
    fail_test "第 $lock_loss_after_write 个受管文件写入后失锁时旧事务必须失败"
  fi

  grep -Fq "$lock_loss_sentinel" "$lock_loss_sentinel_target" \
    || fail_test "失锁后的旧事务不得覆盖新 owner 写入的 sentinel：$lock_loss_after_write"
  grep -Fq '安全停止' "$lock_error" \
    || fail_test "中途失锁必须返回安全停止语义：$lock_loss_after_write"
  [ "$(product_lock_ref_oid)" = "$replacement_lock_oid" ] \
    || fail_test "中途失锁后必须保留新的活动写锁：$lock_loss_after_write"
  if find "$lock_loss_tmp" -mindepth 1 -print -quit | grep -q .; then
    fail_test "中途失锁后不得残留 render 或 backup 临时目录：$lock_loss_after_write"
  fi
  if find "$FIXTURE_ROOT" -type f \
    \( -name '.thinglinks-product.*' ! -name '.thinglinks-product.env' -o -name '.thinglinks-manifest.*' \) \
    -print -quit | grep -q .; then
    fail_test "中途失锁后不得残留受管文件旁的原子临时文件：$lock_loss_after_write"
  fi

  git -C "$FIXTURE_ROOT" update-ref -d "$PRODUCT_LOCK_REF" "$replacement_lock_oid"
  cp -p "$root_lock_loss_backup" "$FIXTURE_ROOT/pom.xml"
  cp -p "$dependencies_lock_loss_backup" "$FIXTURE_ROOT/thinglinks-dependencies-parent/pom.xml"
  cp -p "$sdk_lock_loss_backup" "$FIXTURE_ROOT/thinglinks-sdk/pom.xml"
  rm -f "$root_lock_loss_backup" "$dependencies_lock_loss_backup" "$sdk_lock_loss_backup" "$lock_error"
done
rmdir "$lock_loss_tmp"
"$FIXTURE_ROOT/scripts/product-config.sh" check >/dev/null \
  || fail_test "中途失锁测试恢复后产品配置必须保持一致"

replacement_lock_owner="$$ replacement-after-claim $(date +%s)"
replacement_lock_oid="$(create_product_lock_owner "$replacement_lock_owner")"
before_lock_loss="$(managed_fingerprint)"
if (
  source "$FIXTURE_ROOT/scripts/product-config.sh"
  acquire_product_lock
  git -C "$PROJECT_ROOT" update-ref "$PRODUCT_LOCK_REF" "$replacement_lock_oid" "$PRODUCT_LOCK_OID"
  transactional_set_version THINGLINKS_COMPONENT_VERSION Cloud "$TEST_LOCK_LOSS_COMPONENT_VERSION"
) >"$lock_error" 2>&1; then
  fail_test "获得写锁后归属被替换时旧写操作必须失败"
fi
after_lock_loss="$(managed_fingerprint)"
[ "$before_lock_loss" = "$after_lock_loss" ] \
  || fail_test "失去写锁的进程不得修改产品清单或受管文件"
grep -Fq '归属发生变化' "$lock_error" \
  || fail_test "写锁归属变化必须返回明确错误"
[ "$(product_lock_ref_oid)" = "$replacement_lock_oid" ] \
  || fail_test "旧写操作释放锁时不得删除新的活动写锁"
git -C "$FIXTURE_ROOT" update-ref -d "$PRODUCT_LOCK_REF" "$replacement_lock_oid"
rm -f "$lock_error"

before_read="$(managed_fingerprint)"
expected_component_version="$(perl -0ne 'print $1 if /<revision>([^<]+)<\/revision>/' \
  "$FIXTURE_ROOT/thinglinks-dependencies-parent/pom.xml")"
component_version="$("$FIXTURE_ROOT/scripts/product-config.sh" get-component-version)" \
  || fail_test "组件版本读取命令执行失败"
[ -n "$expected_component_version" ] || fail_test "测试夹具中缺少组件版本"
[ "$component_version" = "$expected_component_version" ] || fail_test "组件版本读取命令返回值不正确"
after_read="$(managed_fingerprint)"
[ "$before_read" = "$after_read" ] || fail_test "组件版本读取命令不得修改受管文件"

before_invalid="$(managed_fingerprint)"
if "$FIXTURE_ROOT/scripts/product-config.sh" set-component-version '1.0.bad version' >/dev/null 2>&1; then
  fail_test "非法版本号必须被拒绝"
fi
after_invalid="$(managed_fingerprint)"
[ "$before_invalid" = "$after_invalid" ] || fail_test "非法版本号污染了清单或生成文件"

camel_marker_suffix='P''ro'
mkdir -p "$FIXTURE_ROOT/notes"
untracked_marker="$FIXTURE_ROOT/notes/version-marker.md"
camel_marker="Web${camel_marker_suffix}Config"
printf 'temporary %s marker\n' "$camel_marker" > "$untracked_marker"
"$FIXTURE_ROOT/scripts/product-config.sh" check >/dev/null \
  || fail_test "普通源码文件中的版本字样不得影响产品配置检查"
rm -f "$untracked_marker"

allowed_identity_names=(
  'ThingLinks Professional Platform'
  'ThingLinks Product Platform'
  'ThingLinks Protocol Platform'
)
for allowed_identity_name in "${allowed_identity_names[@]}"; do
  cp "$FIXTURE_ROOT/.thinglinks-product.env" "$manifest_backup"
  replace_manifest_value THINGLINKS_PRODUCT_NAME "\"$allowed_identity_name\""
  "$FIXTURE_ROOT/scripts/product-config.sh" check >/dev/null \
    || fail_test "普通产品身份词不得被误判为发行标识：$allowed_identity_name"
  mv "$manifest_backup" "$FIXTURE_ROOT/.thinglinks-product.env"
done

lower_marker_suffix='p''ro'
compact_identity_values=(
  "THINGLINKS_PRODUCT_CODE:thinglinks${lower_marker_suffix}"
  'THINGLINKS_COMPONENT_CODE:cloudcommunity'
)
for compact_identity_entry in "${compact_identity_values[@]}"; do
  compact_identity_key="${compact_identity_entry%%:*}"
  compact_identity_value="${compact_identity_entry#*:}"
  cp "$FIXTURE_ROOT/.thinglinks-product.env" "$manifest_backup"
  replace_manifest_value "$compact_identity_key" "$compact_identity_value"
  if "$FIXTURE_ROOT/scripts/product-config.sh" check >/dev/null 2>&1; then
    fail_test "紧凑发行标识必须被识别：$compact_identity_value"
  fi
  mv "$manifest_backup" "$FIXTURE_ROOT/.thinglinks-product.env"
done

valid_protected_paths="$(read_manifest_value THINGLINKS_SYNC_PROTECTED_PATHS)"
valid_protected_suffix="${valid_protected_paths#.thinglinks-product.env,LICENSE}"
protected_path_invalid_values=(
  "LICENSE${valid_protected_suffix}"
  ".thinglinks-product.env${valid_protected_suffix}"
  "${valid_protected_paths},missing-path"
  "${valid_protected_paths},LICENSE"
  ".thinglinks-product.env,./LICENSE${valid_protected_suffix}"
  "${valid_protected_paths},changelogs/../CHANGELOG.md"
  "${valid_protected_paths},/CHANGELOG.md"
  "${valid_protected_paths},CHANGELOG*.md"
  "${valid_protected_paths},changelogs/"
  "${valid_protected_paths},"
)
for protected_path_value in "${protected_path_invalid_values[@]}"; do
  cp "$FIXTURE_ROOT/.thinglinks-product.env" "$manifest_backup"
  replace_manifest_value THINGLINKS_SYNC_PROTECTED_PATHS "$protected_path_value"
  if "$FIXTURE_ROOT/scripts/product-config.sh" check >/dev/null 2>&1; then
    fail_test "非法同步保护路径必须被拒绝：$protected_path_value"
  fi
  mv "$manifest_backup" "$FIXTURE_ROOT/.thinglinks-product.env"
done
"$FIXTURE_ROOT/scripts/product-config.sh" check >/dev/null \
  || fail_test "存在的文件和目录应可作为同步保护路径"

# 合法组合的切换由授权一致性测试覆盖，这里只校验不兼容的组合。
invalid_edition_license_pairs=(
  'community:commercial'
  'community:dual-license'
  'commercial:open-source'
  'commercial:dual-license'
  'enterprise:commercial'
  'enterprise:open-source'
)
for edition_license_pair in "${invalid_edition_license_pairs[@]}"; do
  cp "$FIXTURE_ROOT/.thinglinks-product.env" "$manifest_backup"
  replace_manifest_value THINGLINKS_EDITION_CODE "${edition_license_pair%%:*}"
  replace_manifest_value THINGLINKS_LICENSE_MODEL "${edition_license_pair#*:}"
  if "$FIXTURE_ROOT/scripts/product-config.sh" check >/dev/null 2>&1; then
    fail_test "不兼容的发行版本与授权模型组合必须被拒绝：$edition_license_pair"
  fi
  mv "$manifest_backup" "$FIXTURE_ROOT/.thinglinks-product.env"
done

edition_marker_two="Professional Ed"'ition'
edition_marker_three="Open Source Ed"'ition'
for stable_edition_marker in "$edition_marker_two" "$edition_marker_three"; do
  cp "$FIXTURE_ROOT/.thinglinks-product.env" "$manifest_backup"
  replace_manifest_value THINGLINKS_PRODUCT_NAME "\"ThingLinks $stable_edition_marker\""
  if "$FIXTURE_ROOT/scripts/product-config.sh" check >/dev/null 2>&1; then
    fail_test "稳定产品名称不得包含英文发行版本名：$stable_edition_marker"
  fi
  mv "$manifest_backup" "$FIXTURE_ROOT/.thinglinks-product.env"
done

cp "$FIXTURE_ROOT/.thinglinks-product.env" "$manifest_backup"
replace_manifest_value THINGLINKS_LICENSE_MODEL dual
if "$FIXTURE_ROOT/scripts/product-config.sh" check >/dev/null 2>&1; then
  fail_test "非标准授权模型 dual 必须被拒绝"
fi
replace_manifest_value THINGLINKS_LICENSE_MODEL dual-license
replace_manifest_value THINGLINKS_EDITION_CODE commercial
if "$FIXTURE_ROOT/scripts/product-config.sh" check >/dev/null 2>&1; then
  fail_test "已停用的授权模型 dual-license 必须被拒绝"
fi
mv "$manifest_backup" "$FIXTURE_ROOT/.thinglinks-product.env"

root_pom_backup="$FIXTURE_ROOT/changelogs/.root-pom.test-backup"
cp "$FIXTURE_ROOT/pom.xml" "$root_pom_backup"
THINGLINKS_EXPECTED_ARTIFACT_ID="$BASELINE_ARTIFACT_ID" \
  THINGLINKS_EXPECTED_COMPONENT_NAME="$BASELINE_COMPONENT_NAME" perl -0pi -e '
  s{(<artifactId>)\Q$ENV{THINGLINKS_EXPECTED_ARTIFACT_ID}\E(</artifactId>)}{$1."wrong-cloud".$2}e;
  s{(<description>)\Q$ENV{THINGLINKS_EXPECTED_COMPONENT_NAME}\E(</description>)}{$1."Wrong Cloud".$2}e;
  s{</project>}{"<!-- <artifactId>".$ENV{THINGLINKS_EXPECTED_ARTIFACT_ID}."</artifactId> -->\n".
    "<!-- <description>".$ENV{THINGLINKS_EXPECTED_COMPONENT_NAME}."</description> -->\n</project>"}e;
' "$FIXTURE_ROOT/pom.xml"
if "$FIXTURE_ROOT/scripts/product-config.sh" check >/dev/null 2>&1; then
  fail_test "根 POM 的注释标签不得伪装组件坐标或名称"
fi
mv "$root_pom_backup" "$FIXTURE_ROOT/pom.xml"

dependencies_pom_backup="$FIXTURE_ROOT/changelogs/.dependencies-pom.test-backup"
cp "$FIXTURE_ROOT/thinglinks-dependencies-parent/pom.xml" "$dependencies_pom_backup"
THINGLINKS_EXPECTED_UTIL_VERSION="$BASELINE_UTIL_VERSION" perl -0pi -e '
  s{(<artifactId>thinglinks-parent</artifactId>\s*<version>)[^<]+(</version>)}{$1."0.0.0".$2}e;
  s{</project>}{"<!-- <artifactId>thinglinks-parent</artifactId><version>".
    $ENV{THINGLINKS_EXPECTED_UTIL_VERSION}."</version> -->\n</project>"}e;
' "$FIXTURE_ROOT/thinglinks-dependencies-parent/pom.xml"
if "$FIXTURE_ROOT/scripts/product-config.sh" check >/dev/null 2>&1; then
  fail_test "依赖父 POM 的注释标签不得伪装 parent 版本"
fi
mv "$dependencies_pom_backup" "$FIXTURE_ROOT/thinglinks-dependencies-parent/pom.xml"

cp "$FIXTURE_ROOT/thinglinks-dependencies-parent/pom.xml" "$dependencies_pom_backup"
THINGLINKS_EXPECTED_COMPONENT_VERSION="$BASELINE_COMPONENT_VERSION" \
  THINGLINKS_EXPECTED_UTIL_VERSION="$BASELINE_UTIL_VERSION" perl -0pi -e '
  s{(<revision>)\Q$ENV{THINGLINKS_EXPECTED_COMPONENT_VERSION}\E(</revision>)}{$1."0.0.0".$2}e;
  s{(<thinglinks-util\.version>)\Q$ENV{THINGLINKS_EXPECTED_UTIL_VERSION}\E(</thinglinks-util\.version>)}{$1."0.0.0".$2}e;
  s{</project>}{"<!-- <revision>".$ENV{THINGLINKS_EXPECTED_COMPONENT_VERSION}."</revision> -->\n".
    "<!-- <thinglinks-util.version>".$ENV{THINGLINKS_EXPECTED_UTIL_VERSION}."</thinglinks-util.version> -->\n</project>"}e;
' "$FIXTURE_ROOT/thinglinks-dependencies-parent/pom.xml"
if "$FIXTURE_ROOT/scripts/product-config.sh" check >/dev/null 2>&1; then
  fail_test "依赖父 POM 的注释标签不得伪装属性版本"
fi
mv "$dependencies_pom_backup" "$FIXTURE_ROOT/thinglinks-dependencies-parent/pom.xml"

sdk_pom_backup="$FIXTURE_ROOT/changelogs/.sdk-pom.test-backup"
cp "$FIXTURE_ROOT/thinglinks-sdk/pom.xml" "$sdk_pom_backup"
THINGLINKS_EXPECTED_COMPONENT_VERSION="$BASELINE_COMPONENT_VERSION" perl -0pi -e '
  s{(<revision>)\Q$ENV{THINGLINKS_EXPECTED_COMPONENT_VERSION}\E(</revision>)}{$1."0.0.0".$2}e;
  s{</project>}{"<!-- <revision>".$ENV{THINGLINKS_EXPECTED_COMPONENT_VERSION}."</revision> -->\n</project>"}e;
' "$FIXTURE_ROOT/thinglinks-sdk/pom.xml"
if "$FIXTURE_ROOT/scripts/product-config.sh" check >/dev/null 2>&1; then
  fail_test "SDK POM 的注释标签不得伪装组件版本"
fi
mv "$sdk_pom_backup" "$FIXTURE_ROOT/thinglinks-sdk/pom.xml"

execution_marker="$FIXTURE_ROOT/manifest-must-not-execute"
cp "$FIXTURE_ROOT/.thinglinks-product.env" "$manifest_backup"
replace_manifest_value THINGLINKS_COMPONENT_NAME "\$(touch $execution_marker)"
if "$FIXTURE_ROOT/scripts/product-config.sh" check >/dev/null 2>&1; then
  fail_test "含命令表达式的产品名称必须被拒绝"
fi
[ ! -e "$execution_marker" ] || fail_test "产品清单被当作 Shell 脚本执行"
mv "$manifest_backup" "$FIXTURE_ROOT/.thinglinks-product.env"

manifest_mode_before="$(file_mode "$FIXTURE_ROOT/.thinglinks-product.env")"
"$FIXTURE_ROOT/scripts/product-config.sh" set-component-version "$TEST_NEW_COMPONENT_VERSION" >/dev/null
manifest_mode_after="$(file_mode "$FIXTURE_ROOT/.thinglinks-product.env")"
[ "$manifest_mode_before" = "$manifest_mode_after" ] || fail_test "原子更新不得改变产品清单文件权限"
if product_lock_ref_exists; then
  fail_test "成功的版本写操作不得残留写锁引用"
fi
before_render="$(managed_fingerprint)"
"$FIXTURE_ROOT/scripts/product-config.sh" render >/dev/null
after_render="$(managed_fingerprint)"
[ "$before_render" = "$after_render" ] || fail_test "连续 render 必须幂等"
if product_lock_ref_exists; then
  fail_test "成功 render 后不得残留写锁引用"
fi

LT_ROOT="$FIXTURE_ROOT"
LT_TMP="$SOURCE_ARCHIVE_ROOT/.license-test"
LT_PRODUCT="$FIXTURE_ROOT/scripts/product-config.sh"
LT_JOB=0

# 授权一致性与跨版本同步防护：两个发行版本各自维护 LICENSE、授权说明文件和 POM 许可信息。
mkdir -p "$LT_TMP"
LT_LOG="$LT_TMP/license.log"
LT_SNAPSHOT="$LT_TMP/license-snapshot.tar"
LT_DOCS=(README.md README.zh-CN.md README.ja.md README.ko.md licenses/README.md)

lt_check() {
  TMPDIR="$LT_TMP" "$LT_PRODUCT" check
}

lt_render() {
  TMPDIR="$LT_TMP" "$LT_PRODUCT" render
}

lt_set_manifest() {
  LT_KEY="$1" LT_VALUE="$2" perl -0pi -e \
    's/^\Q$ENV{LT_KEY}\E=.*$/$ENV{LT_KEY}."=".$ENV{LT_VALUE}/me' "$LT_ROOT/.thinglinks-product.env"
}

lt_manifest_value() {
  sed -n "s/^$1=//p" "$LT_ROOT/.thinglinks-product.env"
}

lt_paths() {
  local item
  for item in .thinglinks-product.env LICENSE licenses NOTICE README.md README.zh-CN.md README.ja.md README.ko.md \
    docs/config/nacos/DEFAULT_GROUP/common.yml; do
    [ ! -e "$LT_ROOT/$item" ] || printf '%s\n' "$item"
  done
  (cd "$LT_ROOT" && find . \( -name target -o -name node_modules -o -name .git \) -prune \
    -o -type f -name pom.xml -print | sed 's|^\./||')
}

lt_snapshot() {
  lt_paths | (cd "$LT_ROOT" && tar -cf "$LT_SNAPSHOT" -T -)
}

lt_restore() {
  rm -rf "$LT_ROOT/licenses" "$LT_ROOT/LICENSE-COMMERCIAL" "$LT_ROOT/lt-probe-module"
  rm -f "$LT_ROOT/NOTICE" "$LT_ROOT/README.md" "$LT_ROOT/README.zh-CN.md" "$LT_ROOT/README.ja.md" "$LT_ROOT/README.ko.md"
  tar -C "$LT_ROOT" -xf "$LT_SNAPSHOT"
}

lt_expect_fail() {
  local expected="$1" description="$2"
  if lt_check >"$LT_LOG" 2>&1; then
    fail_test "$description"
  fi
  grep -Fq -- "$expected" "$LT_LOG" || fail_test "$description（错误信息不符：$(cat "$LT_LOG")）"
}

LT_APACHE_POM_NAME='Apache License, Version 2.0'
LT_COMMERCIAL_POM_NAME='thinglinks Commercial License'
LT_COMMERCIAL_TITLE='thinglinks 商业版许可协议'
LT_APACHE_TEXT="$LT_TMP/apache-2.0.txt"

lt_first_managed_pom() {
  local pom name
  name="$( [ "$LT_MODEL" = commercial ] && printf '%s' "$LT_COMMERCIAL_POM_NAME" || printf '%s' "$LT_APACHE_POM_NAME" )"
  while IFS= read -r pom; do
    if grep -Fq "<name>$name</name>" "$LT_ROOT/$pom"; then
      printf '%s' "$pom"
      return 0
    fi
  done < <(cd "$LT_ROOT" && find . \( -name target -o -name node_modules -o -name .git \) -prune \
    -o -type f -name pom.xml -print | sed 's|^\./||' | LC_ALL=C sort)
  return 1
}

# 输出指定授权模型的 POM 许可块，模拟同步带入另一发行版本的 POM。
lt_pom_licenses_block() {
  if [ "$1" = commercial ]; then
    printf '<licenses>\n        <license>\n            <name>%s</name>\n            <url>https://mqttsnet.com</url>\n            <distribution>manual</distribution>\n            <comments>Proprietary software. See LICENSE.</comments>\n        </license>\n    </licenses>' "$LT_COMMERCIAL_POM_NAME"
  else
    printf '<licenses>\n        <license>\n            <name>%s</name>\n            <url>https://www.apache.org/licenses/LICENSE-2.0</url>\n            <distribution>repo</distribution>\n        </license>\n    </licenses>' "$LT_APACHE_POM_NAME"
  fi
}

lt_replace_pom_licenses() {
  LT_BLOCK="$1" perl -0pi -e 's{<licenses>.*?</licenses>}{$ENV{LT_BLOCK}}s' "$2"
}

# 把授权说明文件改写为目标授权模型的内容：商业版须引用商业版许可，开源版不得出现商业版许可名称。
lt_convert_doc() {
  local target="$1" file="$2"
  if [ "$target" = commercial ]; then
    printf '\n[%s](LICENSE)\n' "$LT_COMMERCIAL_TITLE" >> "$file"
  else
    perl -0pi -e 's/thinglinks\s*(?:商业版许可协议|Commercial\s+License|商用版ライセンス|상용\s*라이선스)/Apache License 2.0/gi' "$file"
  fi
}

lt_ensure_protected_doc() {
  local doc="$1" protected
  [ -f "$LT_ROOT/$doc" ] || printf '# 授权检查测试\n' > "$LT_ROOT/$doc"
  [ "$LT_MODEL" != commercial ] || grep -Fq "$LT_COMMERCIAL_TITLE" "$LT_ROOT/$doc" \
    || printf '\n[%s](LICENSE)\n' "$LT_COMMERCIAL_TITLE" >> "$LT_ROOT/$doc"
  protected="$(lt_manifest_value THINGLINKS_SYNC_PROTECTED_PATHS)"
  case ",$protected," in
    *",$doc,"*) ;;
    *) lt_set_manifest THINGLINKS_SYNC_PROTECTED_PATHS "$protected,$doc" ;;
  esac
}

LT_MODEL="$(lt_manifest_value THINGLINKS_LICENSE_MODEL)"
case "$LT_MODEL" in
  open-source) LT_OTHER_MODEL=commercial; LT_OTHER_EDITION=commercial ;;
  commercial) LT_OTHER_MODEL=open-source; LT_OTHER_EDITION=community ;;
  *) fail_test "测试夹具的授权模型未知：$LT_MODEL" ;;
esac
# Apache License 2.0 原文：开源版取自 LICENSE，商业版取自随附的第三方许可文本。
if [ "$LT_MODEL" = open-source ] && [ "$LT_JOB" != 1 ]; then
  cp "$LT_ROOT/LICENSE" "$LT_APACHE_TEXT"
elif [ -f "$LT_ROOT/licenses/Apache-2.0.txt" ]; then
  cp "$LT_ROOT/licenses/Apache-2.0.txt" "$LT_APACHE_TEXT"
fi
lt_check >"$LT_LOG" 2>&1 || fail_test "授权检查前的基线检查失败：$(cat "$LT_LOG")"
lt_snapshot

# 已停用的发行版本编码和授权模型。
for retired_case in \
  'enterprise:commercial:发行版本编码不在允许范围内' \
  'enterprise:open-source:发行版本编码不在允许范围内' \
  'commercial:dual-license:授权模型编码' \
  'community:dual-license:授权模型编码'; do
  retired_edition="${retired_case%%:*}"
  retired_rest="${retired_case#*:}"
  lt_set_manifest THINGLINKS_EDITION_CODE "$retired_edition"
  lt_set_manifest THINGLINKS_LICENSE_MODEL "${retired_rest%%:*}"
  lt_expect_fail "${retired_rest#*:}" "已停用的发行版本或授权模型必须被拒绝：${retired_edition}/${retired_rest%%:*}"
  lt_restore
done

# 授权文件固定为 LICENSE，已废止的 LICENSE-COMMERCIAL 不得再使用。
printf '%s\n' '已废止的授权文件。' > "$LT_ROOT/LICENSE-COMMERCIAL"
lt_set_manifest THINGLINKS_LICENSE_FILE LICENSE-COMMERCIAL
lt_set_manifest THINGLINKS_SYNC_PROTECTED_PATHS "$(lt_manifest_value THINGLINKS_SYNC_PROTECTED_PATHS),LICENSE-COMMERCIAL"
lt_expect_fail '授权文件必须为 LICENSE' '授权文件不是 LICENSE 时必须被拒绝'
lt_restore

# LICENSE 必须与授权模型一致。
if [ "$LT_JOB" = 1 ]; then
  printf '%s\n' "$LT_COMMERCIAL_TITLE" > "$LT_ROOT/LICENSE"
  lt_expect_fail '授权文件均须为 GPL v3 原文' 'Job 组件的 LICENSE 不是 GPL v3 时必须被拒绝'
  lt_restore
  printf '%s\n' '                    GNU GENERAL PUBLIC LICENSE' '                       Version 2, June 1991' > "$LT_ROOT/LICENSE"
  lt_expect_fail '授权文件均须为 GPL v3 原文' 'Job 组件的 LICENSE 为 GPL v2 时必须被拒绝'
  lt_restore
elif [ "$LT_MODEL" = open-source ]; then
  # 附加任何条款都不再是 Apache License 2.0 原文。
  printf '\n%s\n' 'Supplementary terms: do not build a competing platform.' >> "$LT_ROOT/LICENSE"
  lt_expect_fail '必须是未经修改的 Apache License 2.0 原文' 'LICENSE 附加补充条款时必须被拒绝'
  lt_restore
  printf '%s\n%s\n' "$LT_COMMERCIAL_TITLE" '测试夹具商业许可。' > "$LT_ROOT/LICENSE"
  lt_expect_fail '必须是未经修改的 Apache License 2.0 原文' 'LICENSE 被商业版许可覆盖时必须被拒绝'
  lt_restore
  # 统一换行和 BOM 后比对，CRLF 与 UTF-8 BOM 不影响识别。
  perl -0pi -e 's/\n/\r\n/g; s/\A/\xEF\xBB\xBF/' "$LT_ROOT/LICENSE"
  lt_check >"$LT_LOG" 2>&1 || fail_test "LICENSE 含 BOM 或 CRLF 时应仍可识别：$(cat "$LT_LOG")"
  lt_restore
else
  [ -s "$LT_APACHE_TEXT" ] || fail_test '商业版测试夹具缺少 licenses/Apache-2.0.txt'
  cp "$LT_APACHE_TEXT" "$LT_ROOT/LICENSE"
  lt_expect_fail "首行应为 $LT_COMMERCIAL_TITLE" 'LICENSE 被 Apache License 2.0 原文覆盖时必须被拒绝'
  lt_restore
  perl -0pi -e 's/\A([^\n]*)\n/\xEF\xBB\xBF$1\r\n/' "$LT_ROOT/LICENSE"
  lt_check >"$LT_LOG" 2>&1 || fail_test "LICENSE 首行含 BOM 或 CRLF 时应仍可识别：$(cat "$LT_LOG")"
  lt_restore
fi

# 授权说明文件必须纳入同步保护，避免同步时被另一发行版本覆盖。
lt_ensure_protected_doc README.md
LT_PROTECTED="$(lt_manifest_value THINGLINKS_SYNC_PROTECTED_PATHS)"
LT_PROTECTED=",$LT_PROTECTED,"
LT_PROTECTED="${LT_PROTECTED/,README.md,/,}"
LT_PROTECTED="${LT_PROTECTED#,}"
lt_set_manifest THINGLINKS_SYNC_PROTECTED_PATHS "${LT_PROTECTED%,}"
lt_expect_fail '同步保护路径必须包含本发行版本的授权说明文件：README.md' '授权说明文件未纳入同步保护时必须被拒绝'
lt_restore

# 授权说明文件混入已停用的许可名称、已废止的授权文件，或（开源版）商业版许可名称。
LT_FOREIGN_TEXTS=('thinglinks 开源许可协议' 'thinglinks开源许可协议' 'thinglinks
Open Source License' 'LICENSE-COMMERCIAL')
if [ "$LT_MODEL" = open-source ]; then
  LT_FOREIGN_TEXTS+=("$LT_COMMERCIAL_TITLE" 'thinglinks商业版许可协议' 'thinglinks
Commercial License' 'THINGLINKS COMMERCIAL LICENSE')
fi
for foreign_text in "${LT_FOREIGN_TEXTS[@]}"; do
  lt_ensure_protected_doc README.md
  printf '\n%s\n' "$foreign_text" >> "$LT_ROOT/README.md"
  lt_expect_fail '不属于本发行版本的授权信息' "授权说明文件混入其他授权信息时必须被拒绝：$foreign_text"
  lt_restore
done

# 商业版的 README 与 licenses/README.md 被开源版同名文件覆盖时，缺少商业版许可声明。
if [ "$LT_MODEL" = commercial ]; then
  for doc in README.md licenses/README.md; do
    lt_ensure_protected_doc "$doc"
    printf '# thinglinks\n\nLicensed under the Apache License 2.0.\n' > "$LT_ROOT/$doc"
    lt_expect_fail '未引用本发行版本的许可' "商业版授权说明文件缺少商业版许可声明时必须被拒绝：$doc"
    lt_restore
  done
  lt_ensure_protected_doc README.md
  printf '# thinglinks\n\nSee the thinglinks\nCommercial License.\n' > "$LT_ROOT/README.md"
  lt_check >"$LT_LOG" 2>&1 || fail_test "商业版许可名称跨行书写时应可识别：$(cat "$LT_LOG")"
  lt_restore
fi

if [ "$LT_JOB" = 1 ]; then
  # Job 组件两个发行版本均为 GPL v3，POM 不得声明 thinglinks 许可。
  perl -0pi -e 's{</licenses>}{<license><name>thinglinks Commercial License</name></license></licenses>}' "$LT_ROOT/pom.xml"
  lt_expect_fail 'Job 组件的 POM 只能声明 GPL v3 许可' 'Job 组件的 POM 声明 thinglinks 许可时必须被拒绝'
  lt_restore
else
  LT_POM="$(lt_first_managed_pom)" || fail_test '测试夹具缺少受管的 POM 许可信息'
  lt_render_restores() {
    local description="$1"
    lt_expect_fail '的许可信息未与授权模型一致' "$description：$LT_POM"
    lt_render >"$LT_LOG" 2>&1 || fail_test "render 必须恢复 POM 许可信息（$description）：$(cat "$LT_LOG")"
    lt_check >"$LT_LOG" 2>&1 || fail_test "render 后授权检查必须通过（$description）：$(cat "$LT_LOG")"
    [ "$(grep -c '<licenses>' "$LT_ROOT/$LT_POM")" = 1 ] || fail_test "render 后 POM 必须只有一个 <licenses>（$description）"
    lt_restore
  }

  # 同步带入另一发行版本的 POM 许可块。
  lt_replace_pom_licenses "$(lt_pom_licenses_block "$LT_OTHER_MODEL")" "$LT_ROOT/$LT_POM"
  lt_render_restores 'POM 混入另一发行版本的许可信息时必须被拒绝'

  # 同步带入历史版本的 Apache 许可写法。
  lt_replace_pom_licenses '<licenses>
        <license>
            <name>Apache 2</name>
            <url>http://www.apache.org/licenses/LICENSE-2.0.txt</url>
            <distribution>repo</distribution>
            <comments>A business-friendly OSS license</comments>
        </license>
    </licenses>' "$LT_ROOT/$LT_POM"
  lt_render_restores 'POM 为历史的 Apache 许可写法时必须被拒绝'

  # 许可地址被篡改。
  perl -0pi -e 's{(<licenses>.*?<url>)[^<]*}{$1https://example.invalid/LICENSE}s' "$LT_ROOT/$LT_POM"
  lt_render_restores 'POM 许可地址与授权模型不一致时必须被拒绝'

  # 开源版不应有 comments，商业版必须有 comments。
  if [ "$LT_MODEL" = open-source ]; then
    perl -0pi -e 's{(</distribution>)}{$1\n            <comments>Additional terms apply.</comments>}' "$LT_ROOT/$LT_POM"
  else
    perl -0pi -e 's{\s*<comments>[^<]*</comments>}{}' "$LT_ROOT/$LT_POM"
  fi
  lt_render_restores 'POM 许可说明与授权模型不一致时必须被拒绝'

  # 发布构件的 POM 必须声明许可，缺少许可块时拒绝。
  perl -0pi -e 's{\s*<licenses>.*?</licenses>}{}s' "$LT_ROOT/$LT_POM"
  lt_expect_fail '的许可信息未与授权模型一致' "发布构件的 POM 缺少许可块时必须被拒绝：$LT_POM"
  lt_restore

  # XML 注释中的许可文字不参与检查，render 不得破坏注释。
  perl -0pi -e 's{([ \t]*)<licenses>}{$1<!-- legacy: <licenses><license><name>thinglinks Commercial License</name> -->\n$1<licenses>}' "$LT_ROOT/$LT_POM"
  lt_check >"$LT_LOG" 2>&1 || fail_test "XML 注释中的许可文字不应影响检查：$(cat "$LT_LOG")"
  lt_render >"$LT_LOG" 2>&1 || fail_test "POM 含注释时 render 失败：$(cat "$LT_LOG")"
  grep -Fq '<!-- legacy: <licenses><license><name>thinglinks Commercial License</name> -->' "$LT_ROOT/$LT_POM" \
    || fail_test 'render 不得改动 XML 注释'
  [ "$(grep -c '<licenses>' "$LT_ROOT/$LT_POM")" = 2 ] || fail_test 'render 后注释以外必须只有一个 <licenses>'
  lt_check >"$LT_LOG" 2>&1 || fail_test "render 后检查失败：$(cat "$LT_LOG")"
  lt_restore

  # 非受管 POM 不应声明 thinglinks 许可，由主 POM 统一声明。
  mkdir -p "$LT_ROOT/lt-probe-module"
  printf '%s\n' '<project><licenses><license><name>ThingLinks Commercial License</name></license></licenses></project>' \
    > "$LT_ROOT/lt-probe-module/pom.xml"
  lt_expect_fail '不应声明 thinglinks 许可' '非受管 POM 声明 thinglinks 许可时必须被拒绝'
  lt_restore
fi

# 切换授权模型：LICENSE 和授权说明文件改为另一版本后，render 刷新 POM，检查通过。
lt_set_manifest THINGLINKS_EDITION_CODE "$LT_OTHER_EDITION"
lt_set_manifest THINGLINKS_LICENSE_MODEL "$LT_OTHER_MODEL"
if [ "$LT_JOB" != 1 ]; then
  if [ "$LT_OTHER_MODEL" = commercial ]; then
    printf '%s\n%s\n' "$LT_COMMERCIAL_TITLE" '测试夹具商业许可。' > "$LT_ROOT/LICENSE"
  else
    [ -s "$LT_APACHE_TEXT" ] || fail_test '商业版测试夹具缺少 licenses/Apache-2.0.txt'
    cp "$LT_APACHE_TEXT" "$LT_ROOT/LICENSE"
  fi
fi
for doc in "${LT_DOCS[@]}"; do
  [ ! -f "$LT_ROOT/$doc" ] || lt_convert_doc "$LT_OTHER_MODEL" "$LT_ROOT/$doc"
done
[ ! -f "$LT_ROOT/NOTICE" ] || [ "$LT_OTHER_MODEL" = commercial ] || lt_convert_doc open-source "$LT_ROOT/NOTICE"
lt_render >"$LT_LOG" 2>&1 || fail_test "切换授权模型后 render 失败：$(cat "$LT_LOG")"
lt_check >"$LT_LOG" 2>&1 || fail_test "切换授权模型后检查失败：$(cat "$LT_LOG")"
if [ "$LT_JOB" != 1 ]; then
  LT_POM_NAME="$( [ "$LT_OTHER_MODEL" = commercial ] && printf '%s' "$LT_COMMERCIAL_POM_NAME" || printf '%s' "$LT_APACHE_POM_NAME" )"
  grep -Fq "<name>$LT_POM_NAME</name>" "$LT_ROOT/$LT_POM" || fail_test "render 没有按新的授权模型刷新 POM：$LT_POM"
fi
lt_restore
lt_check >"$LT_LOG" 2>&1 || fail_test "恢复授权测试夹具后检查失败：$(cat "$LT_LOG")"

# Cloud：SDK 打包随附的许可文件目录、Swagger 文档的许可信息由 render 按授权模型和仓库布局生成。
LT_SDK_POM="$LT_ROOT/thinglinks-sdk/pom.xml"
LT_SWAGGER="$LT_ROOT/docs/config/nacos/DEFAULT_GROUP/common.yml"
[ -f "$LT_SWAGGER" ] || fail_test '测试夹具缺少 Swagger 配置模板'
grep -Fq '<thinglinks.license.root>${maven.multiModuleProjectDirectory}</thinglinks.license.root>' "$LT_SDK_POM" \
  || fail_test '独立仓库布局的 SDK 许可文件目录应为多模块根目录'
perl -0pi -e 's{(<thinglinks\.license\.root>)[^<]+}{$1/opt/elsewhere}' "$LT_SDK_POM"
lt_expect_fail 'thinglinks.license.root 未精确同步' 'SDK 打包的许可文件目录与仓库布局不一致时必须被拒绝'
lt_render >"$LT_LOG" 2>&1 || fail_test "render 必须恢复 SDK 许可文件目录：$(cat "$LT_LOG")"
lt_check >"$LT_LOG" 2>&1 || fail_test "render 恢复 SDK 许可文件目录后检查失败：$(cat "$LT_LOG")"
lt_restore

perl -pi -e 's/^(\s+license:)[ \t].*/$1 Powered By mqttsnet/' "$LT_SWAGGER"
lt_expect_fail 'Swagger 配置的许可信息未与授权模型一致' 'Swagger 许可信息与授权模型不一致时必须被拒绝'
lt_render >"$LT_LOG" 2>&1 || fail_test "render 必须恢复 Swagger 许可信息：$(cat "$LT_LOG")"
lt_check >"$LT_LOG" 2>&1 || fail_test "render 恢复 Swagger 许可信息后检查失败：$(cat "$LT_LOG")"
LT_SWAGGER_NAME="$( [ "$LT_MODEL" = commercial ] && printf '%s' "$LT_COMMERCIAL_POM_NAME" || printf '%s' "$LT_APACHE_POM_NAME" )"
grep -Eq "^[[:space:]]+license: $LT_SWAGGER_NAME\$" "$LT_SWAGGER" || fail_test 'render 没有按授权模型写入 Swagger 许可名称'
lt_restore
lt_check >"$LT_LOG" 2>&1 || fail_test "恢复 Cloud 夹具后检查失败：$(cat "$LT_LOG")"

printf '产品配置脚本回归测试通过。\n'
