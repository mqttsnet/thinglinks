#!/usr/bin/env bash

set -euo pipefail

SOURCE_ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
TEST_ROOT="$(mktemp -d "${TMPDIR:-/tmp}/thinglinks-job-product-test.XXXXXX")"
FIXTURE="$TEST_ROOT/repo"

cleanup() {
  rm -rf "$TEST_ROOT"
}
trap cleanup EXIT HUP INT TERM

fail_test() {
  printf '测试失败：%s\n' "$1" >&2
  exit 1
}

mkdir -p "$FIXTURE/scripts/tests" "$FIXTURE/thinglinks-job-admin/src/main/resources"
for file in .thinglinks-product.env .gitignore LICENSE NOTICE CHANGELOG.md SUPPORT.md CONTRIBUTING.md .github/SECURITY.md \
  README.md README.zh-CN.md README.ja.md README.ko.md licenses/README.md licenses/Apache-2.0.txt pom.xml; do
  [ -f "$SOURCE_ROOT/$file" ] || continue
  mkdir -p "$FIXTURE/$(dirname "$file")"
  cp "$SOURCE_ROOT/$file" "$FIXTURE/$file"
done
cp "$SOURCE_ROOT/thinglinks-job-admin/pom.xml" "$FIXTURE/thinglinks-job-admin/pom.xml"
cp "$SOURCE_ROOT/thinglinks-job-admin/src/main/resources/application.yml" \
  "$FIXTURE/thinglinks-job-admin/src/main/resources/application.yml"
cp "$SOURCE_ROOT/scripts/product-config.sh" "$FIXTURE/scripts/product-config.sh"
cp "$SOURCE_ROOT/scripts/tests/product-config-test.sh" "$FIXTURE/scripts/tests/product-config-test.sh"
chmod +x "$FIXTURE/scripts/product-config.sh" "$FIXTURE/scripts/tests/product-config-test.sh"

git -C "$FIXTURE" init --quiet
git -C "$FIXTURE" add .

PRODUCT="$FIXTURE/scripts/product-config.sh"
fingerprint() {
  shasum -a 256 "$FIXTURE/.thinglinks-product.env" "$FIXTURE/pom.xml" \
    "$FIXTURE/thinglinks-job-admin/pom.xml"
}

"$PRODUCT" check >/dev/null
before="$(fingerprint)"
if "$PRODUCT" set-version 'bad/version' >/dev/null 2>&1; then
  fail_test '非法组件版本未被拒绝'
fi
[ "$before" = "$(fingerprint)" ] || fail_test '非法版本修改了受管文件'

"$PRODUCT" set-version 9.9.9 >/dev/null
grep -Fq 'THINGLINKS_COMPONENT_VERSION=9.9.9' "$FIXTURE/.thinglinks-product.env" || fail_test '组件版本未写入清单'
grep -Fq '<revision>9.9.9</revision>' "$FIXTURE/pom.xml" || fail_test '组件版本未写入根 POM'

"$PRODUCT" set-util-version 9.9.8 >/dev/null
grep -Fq '<version>9.9.8</version>' "$FIXTURE/pom.xml" || fail_test '父工程版本未更新'
grep -Fq '<thinglinks-util.version>9.9.8</thinglinks-util.version>' "$FIXTURE/pom.xml" || fail_test 'Util 版本未更新'

"$PRODUCT" set-java-version 21 >/dev/null
grep -Fq '<maven.compiler.release>21</maven.compiler.release>' "$FIXTURE/pom.xml" || fail_test 'Java release 未更新'

first_render="$(fingerprint)"
"$PRODUCT" render >/dev/null
[ "$first_render" = "$(fingerprint)" ] || fail_test 'render 不是幂等操作'

cp "$FIXTURE/pom.xml" "$TEST_ROOT/pom.backup"
perl -0pi -e 's{<revision>9\.9\.9</revision>}{<revision>0.0.0</revision>}' "$FIXTURE/pom.xml"
if "$PRODUCT" check >/dev/null 2>&1; then
  fail_test 'POM 版本漂移未被拒绝'
fi
cp "$TEST_ROOT/pom.backup" "$FIXTURE/pom.xml"

printf '%s\n' 'ThingLinksJobPro' > "$FIXTURE/ThingLinksJobPro.txt"
if "$PRODUCT" check >/dev/null 2>&1; then
  fail_test '散落的发行版本标识未被拒绝'
fi
rm -f "$FIXTURE/ThingLinksJobPro.txt"

"$PRODUCT" check >/dev/null
[ ! -e "$FIXTURE/.thinglinks-product.lock" ] || fail_test '产品配置写锁未清理'

rollback_before="$(fingerprint)"
printf '%s\n' 'ThingLinksJobPro' > "$FIXTURE/rollback-marker.txt"
if "$PRODUCT" set-version 8.8.8 >/dev/null 2>&1; then
  fail_test '写入后检查失败未被拒绝'
fi
[ "$rollback_before" = "$(fingerprint)" ] || fail_test '写入后检查失败未恢复受管文件'
[ ! -e "$FIXTURE/.thinglinks-product.lock" ] || fail_test '回滚后产品配置写锁未清理'
rm -f "$FIXTURE/rollback-marker.txt"
"$PRODUCT" check >/dev/null

LT_ROOT="$FIXTURE"
LT_TMP="$TEST_ROOT/license-test"
LT_PRODUCT="$PRODUCT"
LT_JOB=1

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

printf 'Job 产品配置隔离回归测试通过。\n'
