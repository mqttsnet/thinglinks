const fs = require('node:fs');
const crypto = require('node:crypto');
const path = require('node:path');

const MANIFEST_FILE = '.thinglinks-product.env';
const BASE_LICENSE_FILE = 'LICENSE';
const VERSION_PATTERN = /^\d+\.\d+\.\d+([-.][0-9A-Za-z.-]+)?$/;
const IDENTITY_EDITION_TOKEN_PATTERN =
  /(^|[^A-Za-z0-9])(?:pro|community|commercial|enterprise)(?=[^A-Za-z0-9]|$)/i;
const IDENTITY_EDITION_NAME_PATTERN = /旗舰版|商业版|社区版|开源版|企业版/;
const IDENTITY_EDITION_PHRASE_PATTERN =
  /(^|[^A-Za-z0-9])(?:professional|open\s+source)\s+edition(?=[^A-Za-z0-9]|$)/i;
const COMPACT_EDITION_SUFFIX_PATTERN = /(?:pro|community|commercial|enterprise)$/i;
const CAMEL_EDITION_PATTERN = /(?:Pro|Community|Commercial|Enterprise)(?=[A-Z0-9]|$)/;
const LICENSE_MODELS = new Set(['open-source', 'commercial']);
const OPEN_SOURCE_PACKAGE_LICENSE = 'Apache-2.0';
const LICENSE_FILE_PACKAGE_LICENSE = 'SEE LICENSE IN LICENSE';
const EDITION_LICENSE_MODELS = new Map([
  ['community', new Set(['open-source'])],
  ['commercial', new Set(['commercial'])],
]);
const EDITION_DISPLAY_NAMES = new Map([
  [
    'community',
    {
      THINGLINKS_EDITION_NAME_ZH: '开源版',
      THINGLINKS_EDITION_NAME_EN: 'Open Source',
      THINGLINKS_EDITION_NAME_JA: 'オープンソース版',
    },
  ],
  [
    'commercial',
    {
      THINGLINKS_EDITION_NAME_ZH: '商业版',
      THINGLINKS_EDITION_NAME_EN: 'Commercial',
      THINGLINKS_EDITION_NAME_JA: '商用版',
    },
  ],
]);
// 授权一致性：LICENSE 与授权说明文件必须属于本发行版本，防止跨版本同步时混入另一版本的授权内容。
// 开源授权模型的 LICENSE 必须是未经修改的 Apache License 2.0 原文：去除 BOM、统一换行后比对 SHA-256。
const APACHE_LICENSE_SHA256 = 'cfc7749b96f63bd31c3c42b5c471bf756814053e847c10f3eb003417bc523d30';
const COMMERCIAL_LICENSE_TITLE = 'thinglinks 商业版许可协议';
const COMMERCIAL_LICENSE_NAME_PATTERN =
  /thinglinks\s*(?:商业版许可协议|Commercial\s+License|商用版ライセンス|상용\s*라이선스)/i;
// 已停用的许可名称和授权文件，任何发行版本的授权说明文件都不得再出现。
const RETIRED_LICENSE_NAME_PATTERN =
  /thinglinks\s*(?:开源许可协议|Open\s+Source\s+License|オープンソースライセンス|오픈\s*소스\s*라이선스)|LICENSE-COMMERCIAL/i;
const EDITION_LICENSE_DOCS = [
  'README.md',
  'README.zh-CN.md',
  'README.ja.md',
  'README.ko.md',
  'licenses/README.md',
  'NOTICE',
];
// 商业授权模型的 README 与 licenses/README.md 必须引用商业版许可，防止被另一发行版本的同名文件覆盖。
const COMMERCIAL_LICENSE_STATEMENT_DOCS = [
  'README.md',
  'README.zh-CN.md',
  'README.ja.md',
  'README.ko.md',
  'licenses/README.md',
];
// 不要求列入同步保护、但同样不得出现另一发行版本授权名称的文件。
const LICENSE_SCAN_ONLY_FILES = ['public/licenses/NOTICE.txt'];

const REQUIRED_KEYS = [
  'THINGLINKS_PRODUCT_CODE',
  'THINGLINKS_PRODUCT_NAME',
  'THINGLINKS_PRODUCT_NAME_ZH',
  'THINGLINKS_COMPONENT_CODE',
  'THINGLINKS_COMPONENT_NAME',
  'THINGLINKS_COMPONENT_VERSION',
  'THINGLINKS_NPM_PACKAGE_NAME',
  'THINGLINKS_EDITION_CODE',
  'THINGLINKS_EDITION_NAME_ZH',
  'THINGLINKS_EDITION_NAME_EN',
  'THINGLINKS_EDITION_NAME_JA',
  'THINGLINKS_LICENSE_MODEL',
  'THINGLINKS_LICENSE_FILE',
  'THINGLINKS_WEB_CLIENT_ID',
  'THINGLINKS_MQ_NAMESPACE',
  'THINGLINKS_PRODUCT_MANIFEST_VERSION',
  'THINGLINKS_SYNC_PROTECTED_PATHS',
];
const REQUIRED_KEY_SET = new Set(REQUIRED_KEYS);

const NEUTRAL_IDENTITY_KEYS = [
  'THINGLINKS_PRODUCT_CODE',
  'THINGLINKS_PRODUCT_NAME',
  'THINGLINKS_PRODUCT_NAME_ZH',
  'THINGLINKS_COMPONENT_CODE',
  'THINGLINKS_COMPONENT_NAME',
  'THINGLINKS_NPM_PACKAGE_NAME',
  'THINGLINKS_WEB_CLIENT_ID',
  'THINGLINKS_MQ_NAMESPACE',
];

function productError(message) {
  return new Error(`错误：${message}`);
}

function normalizeProductRelativePath(filePath) {
  return filePath.replaceAll('\\', '/').replace(/^\.\//, '').replace(/\/$/, '');
}

function validateProductVersion(version) {
  if (!VERSION_PATTERN.test(version)) {
    throw productError('Web 版本号格式不正确，应为 x.y.z 或带预发布后缀的语义化版本');
  }
}

function derivePackageLicense(licenseModel) {
  if (licenseModel === 'open-source') return OPEN_SOURCE_PACKAGE_LICENSE;
  if (licenseModel === 'commercial') {
    return LICENSE_FILE_PACKAGE_LICENSE;
  }
  throw productError(`无法为授权模型 ${licenseModel} 派生 package license`);
}

function hasIdentityEditionMarker(value) {
  return (
    IDENTITY_EDITION_TOKEN_PATTERN.test(value) ||
    IDENTITY_EDITION_NAME_PATTERN.test(value) ||
    IDENTITY_EDITION_PHRASE_PATTERN.test(value) ||
    COMPACT_EDITION_SUFFIX_PATTERN.test(value) ||
    CAMEL_EDITION_PATTERN.test(value)
  );
}

function parseManifestValue(rawValue, source, lineNumber, key) {
  const value = rawValue.trim();
  const startsWithQuote = value.startsWith('"') || value.startsWith("'");
  const endsWithQuote = value.endsWith('"') || value.endsWith("'");
  if (startsWithQuote || endsWithQuote) {
    if (!startsWithQuote || !endsWithQuote || value[0] !== value[value.length - 1]) {
      throw productError(`${source}:${lineNumber} 配置项 ${key} 的单/双引号必须同种且成对闭合`);
    }
    return value.slice(1, -1);
  }
  return value;
}

function parseSyncProtectedPaths(rawValue) {
  const protectedPaths = rawValue.split(',');
  const seen = new Set();

  for (const item of protectedPaths) {
    if (!item) throw productError('同步保护路径不能包含空项');
    if (/[*?[\]]/.test(item)) {
      throw productError(`同步保护路径不得包含 glob 元字符：${item}`);
    }
    if (path.isAbsolute(item) || /^[A-Za-z]:[\\/]/.test(item)) {
      throw productError(`同步保护路径不得使用绝对路径：${item}`);
    }
    if (item.startsWith('./')) {
      throw productError(`同步保护路径必须使用规范化相对路径：${item}`);
    }
    if (!/^[A-Za-z0-9._/-]+$/.test(item)) {
      throw productError(`同步保护路径包含不安全字符：${item}`);
    }

    const segments = item.split('/');
    if (segments.includes('..') || segments.includes('.') || segments.includes('')) {
      throw productError(`同步保护路径禁止越界或非规范化片段：${item}`);
    }
    if (seen.has(item)) throw productError(`同步保护路径重复：${item}`);
    seen.add(item);
  }

  return protectedPaths;
}

function parseProductManifestContent(content, source = MANIFEST_FILE) {
  const lines = content.split(/\r?\n/);
  const values = {};
  let previousContent = '';

  for (const [index, line] of lines.entries()) {
    const trimmed = line.trim();
    if (!trimmed) continue;
    if (trimmed.startsWith('#')) {
      previousContent = trimmed;
      continue;
    }
    const match = trimmed.match(/^([A-Z][A-Z0-9_]*)=(.*)$/);
    if (!match) {
      throw productError(`${source}:${index + 1} 存在不支持的语法，仅允许空行、注释和 KEY=VALUE`);
    }
    const key = match[1];
    if (!REQUIRED_KEY_SET.has(key)) {
      throw productError(`${source}:${index + 1} 包含未知配置项 ${key}`);
    }
    if (Object.hasOwn(values, key)) {
      throw productError(`${source} 中配置项 ${key} 重复定义`);
    }
    if (!previousContent.startsWith('#') || !/[\u3400-\u9fff]/.test(previousContent)) {
      throw productError(`配置项 ${key} 前必须紧邻一行中文注释`);
    }
    values[key] = parseManifestValue(match[2], source, index + 1, key);
    previousContent = trimmed;
  }

  for (const key of REQUIRED_KEYS) {
    if (!values[key]) throw productError(`产品配置项 ${key} 不能为空`);
  }
  if (!/^(community|commercial)$/.test(values.THINGLINKS_EDITION_CODE)) {
    throw productError('发行版本编码仅允许 community、commercial');
  }
  if (!LICENSE_MODELS.has(values.THINGLINKS_LICENSE_MODEL)) {
    throw productError('授权模型仅允许 open-source、commercial');
  }
  if (
    !EDITION_LICENSE_MODELS.get(values.THINGLINKS_EDITION_CODE).has(values.THINGLINKS_LICENSE_MODEL)
  ) {
    throw productError(
      `发行类型与授权模型组合不匹配：${values.THINGLINKS_EDITION_CODE} + ${values.THINGLINKS_LICENSE_MODEL}`,
    );
  }
  const expectedEditionNames = EDITION_DISPLAY_NAMES.get(values.THINGLINKS_EDITION_CODE);
  for (const [key, expected] of Object.entries(expectedEditionNames)) {
    if (values[key] !== expected) {
      throw productError(
        `发行展示名称与发行编码不匹配：${values.THINGLINKS_EDITION_CODE} 的 ${key} 应为 ${expected}`,
      );
    }
  }
  if (values.THINGLINKS_PRODUCT_MANIFEST_VERSION !== '1') {
    throw productError('产品清单格式版本仅支持 1');
  }
  validateProductVersion(values.THINGLINKS_COMPONENT_VERSION);
  for (const key of NEUTRAL_IDENTITY_KEYS) {
    if (hasIdentityEditionMarker(values[key])) {
      throw productError(`${key} 不得包含发行版本标识`);
    }
  }

  const runtimeIdentifiers = [
    ['THINGLINKS_WEB_CLIENT_ID', /^[a-z][a-z0-9_-]{1,63}$/],
    ['THINGLINKS_MQ_NAMESPACE', /^[a-z][a-z0-9-]{0,62}$/],
  ];
  for (const [key, safePattern] of runtimeIdentifiers) {
    if (!safePattern.test(values[key])) throw productError(`${key} 格式不安全`);
  }

  const licensePath = normalizeProductRelativePath(values.THINGLINKS_LICENSE_FILE);
  if (!licensePath || path.isAbsolute(licensePath) || licensePath.split('/').includes('..')) {
    throw productError('THINGLINKS_LICENSE_FILE 只能是仓库内相对文件路径');
  }
  if (licensePath !== BASE_LICENSE_FILE) {
    throw productError(`授权文件必须为 ${BASE_LICENSE_FILE}`);
  }

  const protectedPaths = parseSyncProtectedPaths(values.THINGLINKS_SYNC_PROTECTED_PATHS);
  if (!protectedPaths.includes(MANIFEST_FILE)) {
    throw productError(`THINGLINKS_SYNC_PROTECTED_PATHS 必须包含 ${MANIFEST_FILE}`);
  }
  if (!protectedPaths.includes(BASE_LICENSE_FILE)) {
    throw productError(`THINGLINKS_SYNC_PROTECTED_PATHS 必须包含 ${BASE_LICENSE_FILE}`);
  }
  if (!protectedPaths.includes(licensePath)) {
    throw productError('THINGLINKS_SYNC_PROTECTED_PATHS 必须包含 THINGLINKS_LICENSE_FILE');
  }

  return values;
}

function licenseTextSha256(licensePath) {
  const text = fs.readFileSync(licensePath, 'utf8').replace(/^\uFEFF/, '').replace(/\r\n/g, '\n');
  return crypto.createHash('sha256').update(text, 'utf8').digest('hex');
}

function assertProductLicenseConsistency(projectRoot, values, licensePath) {
  const model = values.THINGLINKS_LICENSE_MODEL;
  if (model === 'open-source') {
    if (licenseTextSha256(licensePath) !== APACHE_LICENSE_SHA256) {
      throw productError(
        '授权文件与授权模型不一致：开源授权模型的 LICENSE 必须是未经修改的 Apache License 2.0 原文',
      );
    }
  } else {
    const firstLine = fs
      .readFileSync(licensePath, 'utf8')
      .replace(/^\uFEFF/, '')
      .split(/\r?\n/, 1)[0];
    if (firstLine !== COMMERCIAL_LICENSE_TITLE) {
      throw productError(`授权文件与授权模型不一致：LICENSE 的首行应为 ${COMMERCIAL_LICENSE_TITLE}`);
    }
  }

  const protectedPaths = parseSyncProtectedPaths(values.THINGLINKS_SYNC_PROTECTED_PATHS);
  const foreignPattern =
    model === 'open-source'
      ? new RegExp(`${COMMERCIAL_LICENSE_NAME_PATTERN.source}|${RETIRED_LICENSE_NAME_PATTERN.source}`, 'i')
      : RETIRED_LICENSE_NAME_PATTERN;
  const foreignFiles = [];
  const missingStatements = [];
  for (const doc of EDITION_LICENSE_DOCS) {
    const docPath = path.join(projectRoot, doc);
    if (!fs.existsSync(docPath)) continue;
    if (!protectedPaths.includes(doc)) {
      throw productError(`同步保护路径必须包含本发行版本的授权说明文件：${doc}`);
    }
    const content = fs.readFileSync(docPath, 'utf8');
    if (foreignPattern.test(content)) foreignFiles.push(doc);
    if (
      model === 'commercial' &&
      COMMERCIAL_LICENSE_STATEMENT_DOCS.includes(doc) &&
      !COMMERCIAL_LICENSE_NAME_PATTERN.test(content)
    ) {
      missingStatements.push(doc);
    }
  }
  for (const file of LICENSE_SCAN_ONLY_FILES) {
    const filePath = path.join(projectRoot, file);
    if (!fs.existsSync(filePath)) continue;
    if (foreignPattern.test(fs.readFileSync(filePath, 'utf8'))) foreignFiles.push(file);
  }
  if (foreignFiles.length > 0) {
    throw productError(
      `发现不属于本发行版本的授权信息，请保留本仓库自身的授权内容：${foreignFiles.join('、')}`,
    );
  }
  if (missingStatements.length > 0) {
    throw productError(
      `以下授权说明文件未引用本发行版本的许可（${COMMERCIAL_LICENSE_TITLE}），可能已被另一发行版本的同名文件覆盖，请恢复为本仓库自身的内容：${missingStatements.join('、')}`,
    );
  }
}

function assertProductLicenseFile(projectRoot, values) {
  const licensePath = path.join(
    projectRoot,
    normalizeProductRelativePath(values.THINGLINKS_LICENSE_FILE),
  );
  if (!fs.existsSync(licensePath) || !fs.statSync(licensePath).isFile()) {
    throw productError(`授权文件不存在或不是普通文件：${values.THINGLINKS_LICENSE_FILE}`);
  }
  assertProductLicenseConsistency(projectRoot, values, licensePath);
}

function assertProductProtectedPaths(projectRoot, values) {
  const protectedPaths = parseSyncProtectedPaths(values.THINGLINKS_SYNC_PROTECTED_PATHS);
  for (const relativePath of protectedPaths) {
    const targetPath = path.join(projectRoot, normalizeProductRelativePath(relativePath));
    let targetStats;
    try {
      targetStats = fs.statSync(targetPath);
    } catch (error) {
      if (error.code === 'ENOENT') {
        throw productError(`同步保护路径不存在：${relativePath}`);
      }
      throw productError(`无法读取同步保护路径 ${relativePath}：${error.message}`);
    }
    if (!targetStats.isFile() && !targetStats.isDirectory()) {
      throw productError(`同步保护路径不是文件或目录：${relativePath}`);
    }
  }
}

function loadProductManifestValues(projectRoot) {
  const manifestPath = path.join(projectRoot, MANIFEST_FILE);
  if (!fs.existsSync(manifestPath)) throw productError(`缺少产品配置文件：${manifestPath}`);
  const values = parseProductManifestContent(fs.readFileSync(manifestPath, 'utf8'), manifestPath);
  assertProductLicenseFile(projectRoot, values);
  assertProductProtectedPaths(projectRoot, values);
  return values;
}

module.exports = {
  assertProductLicenseFile,
  assertProductProtectedPaths,
  derivePackageLicense,
  loadProductManifestValues,
  normalizeProductRelativePath,
  parseProductManifestContent,
  validateProductVersion,
};
