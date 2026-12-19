import assert from 'node:assert/strict';
import childProcess from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import test from 'node:test';

import { checkProductConfig, runCli } from '../scripts/product-config.mjs';

const { execFileSync } = childProcess;
const PRODUCT_LOCK_REF = 'refs/thinglinks/product-config-lock/thinglinks-web-visualize';
const OPEN_SOURCE_PACKAGE_LICENSE = 'Apache-2.0';
const LICENSE_FILE_PACKAGE_LICENSE = 'SEE LICENSE IN LICENSE';
const PRODUCT_JOURNAL_FILE = 'thinglinks-product-config-thinglinks-web-visualize.journal.json';

const MANIFEST = `# 产品编码
THINGLINKS_PRODUCT_CODE=thinglinks
# 产品名称
THINGLINKS_PRODUCT_NAME=ThingLinks
# 产品中文名称
THINGLINKS_PRODUCT_NAME_ZH=ThingLinks物联网平台
# 组件编码
THINGLINKS_COMPONENT_CODE=thinglinks-web-visualize
# 组件名称
THINGLINKS_COMPONENT_NAME="ThingLinks Web Visualize"
# 组件版本
THINGLINKS_COMPONENT_VERSION=1.0.8
# 包名称
THINGLINKS_NPM_PACKAGE_NAME=thinglinks-web-visualize
# 发行编码
THINGLINKS_EDITION_CODE=commercial
# 发行中文名称
THINGLINKS_EDITION_NAME_ZH=商业版
# 发行英文名称
THINGLINKS_EDITION_NAME_EN=Commercial
# 发行日文名称
THINGLINKS_EDITION_NAME_JA=商用版
# 授权模型
THINGLINKS_LICENSE_MODEL=commercial
# 授权文件
THINGLINKS_LICENSE_FILE=LICENSE
# Web 客户端标识
THINGLINKS_WEB_CLIENT_ID=thinglinks_web
# 消息命名空间
THINGLINKS_MQ_NAMESPACE=thinglinks
# 产品公共站点
THINGLINKS_PUBLIC_SITE_URL=https://thinglinks.mqttsnet.com
# 清单版本
THINGLINKS_PRODUCT_MANIFEST_VERSION=1
# 仓库独立维护路径
THINGLINKS_SYNC_PROTECTED_PATHS=.thinglinks-product.env,LICENSE
`;

const PROTECTED_LINE = 'THINGLINKS_SYNC_PROTECTED_PATHS=.thinglinks-product.env,LICENSE';
// 开源版的 LICENSE 是未经修改的 Apache License 2.0 原文；随包分发的副本与之相同。
const APACHE_LICENSE_TEXT = fs.readFileSync(
  new URL('../public/licenses/Apache-2.0.txt', import.meta.url),
  'utf8',
);
const COMMERCIAL_LICENSE_TITLE = 'thinglinks 商业版许可协议';
const OPEN_SOURCE_MANIFEST = MANIFEST.replace(
  'THINGLINKS_EDITION_CODE=commercial',
  'THINGLINKS_EDITION_CODE=community',
)
  .replace('THINGLINKS_EDITION_NAME_ZH=商业版', 'THINGLINKS_EDITION_NAME_ZH=开源版')
  .replace('THINGLINKS_EDITION_NAME_EN=Commercial', 'THINGLINKS_EDITION_NAME_EN="Open Source"')
  .replace('THINGLINKS_EDITION_NAME_JA=商用版', 'THINGLINKS_EDITION_NAME_JA=オープンソース版')
  .replace('THINGLINKS_LICENSE_MODEL=commercial', 'THINGLINKS_LICENSE_MODEL=open-source');

function writeLicenseFiles(root, manifest) {
  const openSource = manifest.includes('THINGLINKS_LICENSE_MODEL=open-source');
  fs.writeFileSync(
    path.join(root, 'LICENSE'),
    openSource ? APACHE_LICENSE_TEXT : `${COMMERCIAL_LICENSE_TITLE}\n`,
  );
  return ['LICENSE'];
}

function createFixture(t, manifest = MANIFEST) {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'thinglinks-product-config-'));
  t.after(() => fs.rmSync(root, { recursive: true, force: true }));
  fs.writeFileSync(path.join(root, '.thinglinks-product.env'), manifest);
  fs.writeFileSync(
    path.join(root, 'package.json'),
    `${JSON.stringify(
      {
        name: 'thinglinks-web-visualize',
        version: '1.0.8',
        license: manifest.includes('THINGLINKS_LICENSE_MODEL=open-source')
          ? OPEN_SOURCE_PACKAGE_LICENSE
          : LICENSE_FILE_PACKAGE_LICENSE,
      },
      null,
      2,
    )}\n`,
  );
  const trackedFiles = ['.thinglinks-product.env', 'package.json', ...writeLicenseFiles(root, manifest)];
  execFileSync('git', ['init', '--quiet'], { cwd: root });
  execFileSync('git', ['add', ...trackedFiles], { cwd: root });
  return root;
}

function writeProductLockOwner(root, owner) {
  return execFileSync('git', ['hash-object', '-w', '--stdin'], {
    cwd: root,
    encoding: 'utf8',
    input: `${JSON.stringify(owner)}\n`,
  }).trim();
}

function updateProductLockRef(root, oid, oldOid = '') {
  execFileSync('git', ['update-ref', PRODUCT_LOCK_REF, oid, oldOid], {
    cwd: root,
    stdio: ['ignore', 'pipe', 'pipe'],
  });
}

function getProductLockOid(root) {
  try {
    return execFileSync('git', ['rev-parse', '--verify', PRODUCT_LOCK_REF], {
      cwd: root,
      encoding: 'utf8',
      stdio: ['ignore', 'pipe', 'pipe'],
    }).trim();
  } catch {
    return null;
  }
}

function writeProductLock(root, pid, token) {
  const oid = writeProductLockOwner(root, { pid, token, createdAt: Date.now() });
  updateProductLockRef(root, oid);
  return oid;
}

function getDeadPid() {
  const candidate = Math.max(999_999, process.pid + 100_000);
  try {
    process.kill(candidate, 0);
  } catch (error) {
    if (error.code === 'ESRCH') return candidate;
    throw error;
  }
  throw new Error(`测试 PID ${candidate} 当前仍存活`);
}

test('非法版本在写入前失败且不污染清单和 package.json', (t) => {
  const root = createFixture(t);
  const manifestBefore = fs.readFileSync(path.join(root, '.thinglinks-product.env'), 'utf8');
  const packageBefore = fs.readFileSync(path.join(root, 'package.json'), 'utf8');

  assert.throws(() => runCli(['set-version', 'not-a-version'], root), /版本号格式不正确/);
  assert.equal(fs.readFileSync(path.join(root, '.thinglinks-product.env'), 'utf8'), manifestBefore);
  assert.equal(fs.readFileSync(path.join(root, 'package.json'), 'utf8'), packageBefore);
});

test('合法版本一次更新清单和 package.json', (t) => {
  const root = createFixture(t);

  runCli(['set-version', '1.2.3-beta.1'], root);

  assert.match(
    fs.readFileSync(path.join(root, '.thinglinks-product.env'), 'utf8'),
    /^THINGLINKS_COMPONENT_VERSION=1\.2\.3-beta\.1$/m,
  );
  assert.equal(
    JSON.parse(fs.readFileSync(path.join(root, 'package.json'), 'utf8')).version,
    '1.2.3-beta.1',
  );
});

test('版本号严格遵循 SemVer，并接受构建元数据', (t) => {
  const root = createFixture(t);

  for (const version of ['1.2.3-.', '1.2.3-foo..bar', '01.2.3', '1.02.3']) {
    assert.throws(() => runCli(['set-version', version], root), /版本号格式不正确/);
  }

  assert.doesNotThrow(() => runCli(['set-version', '1.2.3-beta.1+build.7'], root));
  assert.equal(
    JSON.parse(fs.readFileSync(path.join(root, 'package.json'), 'utf8')).version,
    '1.2.3-beta.1+build.7',
  );
});

test('render 和 set-version 在读取清单前拒绝活进程持有的仓库锁', (t) => {
  const commands = [['render'], ['set-version', '1.2.3']];

  for (const [index, command] of commands.entries()) {
    const root = createFixture(t);
    const lockOid = writeProductLock(root, process.pid, `live-${index}`);
    fs.rmSync(path.join(root, '.thinglinks-product.env'));

    assert.throws(() => runCli(command, root), new RegExp(`进程 ${process.pid}`));
    assert.equal(getProductLockOid(root), lockOid);
  }
});

test('render 和 set-version 以 CAS 回收死进程锁且成功后无锁引用残留', (t) => {
  const commands = [['render'], ['set-version', '1.2.3']];

  for (const [index, command] of commands.entries()) {
    const root = createFixture(t);
    writeProductLock(root, getDeadPid(), `stale-${index}`);

    assert.doesNotThrow(() => runCli(command, root));
    assert.equal(getProductLockOid(root), null);
  }
});

test('render 和 set-version 异常退出时按自身 OID 清理仓库锁引用', (t) => {
  const commands = [['render'], ['set-version', '1.2.3']];

  for (const [index, command] of commands.entries()) {
    const root = createFixture(t);
    writeProductLock(root, getDeadPid(), `stale-error-${index}`);
    fs.writeFileSync(path.join(root, 'package.json'), '{ invalid json');

    assert.throws(() => runCli(command, root), /package\.json 不是合法 JSON/);
    assert.equal(getProductLockOid(root), null);
  }
});

test('死锁回收的 observed OID 变化时不会删除新持有者', (t) => {
  const root = createFixture(t);
  const staleOid = writeProductLock(root, getDeadPid(), 'stale-owner');
  const liveOid = writeProductLockOwner(root, {
    pid: process.pid,
    token: 'live-owner',
    createdAt: Date.now(),
  });
  const originalExecFileSync = childProcess.execFileSync;
  let ownerChanged = false;

  childProcess.execFileSync = function (file, args, options) {
    if (
      !ownerChanged &&
      file === 'git' &&
      args[0] === 'update-ref' &&
      args[1] === '-d' &&
      args[2] === PRODUCT_LOCK_REF &&
      args[3] === staleOid
    ) {
      originalExecFileSync('git', ['update-ref', PRODUCT_LOCK_REF, liveOid, staleOid], {
        cwd: root,
        stdio: ['ignore', 'pipe', 'pipe'],
      });
      ownerChanged = true;
    }
    return originalExecFileSync(file, args, options);
  };

  try {
    assert.throws(() => runCli(['render'], root), new RegExp(`进程 ${process.pid}`));
  } finally {
    childProcess.execFileSync = originalExecFileSync;
  }

  assert.equal(ownerChanged, true);
  assert.equal(getProductLockOid(root), liveOid);
});

test('无锁引用时两个 owner blob 只有一个能以空旧值完成 CAS 抢占', (t) => {
  const root = createFixture(t);
  const firstOid = writeProductLockOwner(root, {
    pid: process.pid,
    token: 'first-contender',
    createdAt: Date.now(),
  });
  const secondOid = writeProductLockOwner(root, {
    pid: process.pid,
    token: 'second-contender',
    createdAt: Date.now(),
  });

  updateProductLockRef(root, firstOid);
  assert.throws(() => updateProductLockRef(root, secondOid), /Command failed/);
  assert.equal(getProductLockOid(root), firstOid);
});

test('首次 create-CAS 失败且竞争者随即释放时有界重试成功并清理锁引用', (t) => {
  const root = createFixture(t);
  const contenderOid = writeProductLockOwner(root, {
    pid: process.pid,
    token: 'transient-contender',
    createdAt: Date.now(),
  });
  const originalExecFileSync = childProcess.execFileSync;
  let claimAttempts = 0;
  let injectedRace = false;

  childProcess.execFileSync = function (file, args, options) {
    const isCreateClaim =
      file === 'git' && args[0] === 'update-ref' && args[1] === PRODUCT_LOCK_REF && args[3] === '';
    if (isCreateClaim) {
      claimAttempts += 1;
      if (!injectedRace) {
        originalExecFileSync('git', ['update-ref', PRODUCT_LOCK_REF, contenderOid, ''], {
          cwd: root,
          stdio: ['ignore', 'pipe', 'pipe'],
        });
        injectedRace = true;
        try {
          return originalExecFileSync(file, args, options);
        } finally {
          originalExecFileSync('git', ['update-ref', '-d', PRODUCT_LOCK_REF, contenderOid], {
            cwd: root,
            stdio: ['ignore', 'pipe', 'pipe'],
          });
        }
      }
    }
    return originalExecFileSync(file, args, options);
  };

  try {
    assert.doesNotThrow(() => runCli(['render'], root));
  } finally {
    childProcess.execFileSync = originalExecFileSync;
  }

  assert.equal(injectedRace, true);
  assert.equal(claimAttempts, 2);
  assert.equal(getProductLockOid(root), null);
});

test('create-CAS 持续失败且锁引用为空时达到上限后明确报错', (t) => {
  const root = createFixture(t);
  const originalExecFileSync = childProcess.execFileSync;
  let claimAttempts = 0;

  childProcess.execFileSync = function (file, args, options) {
    const isCreateClaim =
      file === 'git' && args[0] === 'update-ref' && args[1] === PRODUCT_LOCK_REF && args[3] === '';
    if (isCreateClaim) {
      claimAttempts += 1;
      const error = new Error('synthetic permission denied');
      error.status = 128;
      throw error;
    }
    return originalExecFileSync(file, args, options);
  };

  try {
    assert.throws(
      () => runCli(['render'], root),
      /连续 4 次 create-CAS 失败.*synthetic permission denied/,
    );
  } finally {
    childProcess.execFileSync = originalExecFileSync;
  }

  assert.equal(claimAttempts, 4);
  assert.equal(getProductLockOid(root), null);
});

test('写入前锁引用已切换时旧 writer 不修改文件且保留新 owner', (t) => {
  const root = createFixture(t);
  const packagePath = path.join(root, 'package.json');
  const packageBefore = fs.readFileSync(packagePath, 'utf8');
  const liveOid = writeProductLockOwner(root, {
    pid: process.pid,
    token: 'replacement-owner',
    createdAt: Date.now(),
  });
  const originalExecFileSync = childProcess.execFileSync;
  let ownerChanged = false;

  childProcess.execFileSync = function (file, args, options) {
    if (!ownerChanged && file === 'git' && args[0] === 'ls-files') {
      const result = originalExecFileSync(file, args, options);
      const claimedOid = originalExecFileSync('git', ['rev-parse', '--verify', PRODUCT_LOCK_REF], {
        cwd: root,
        encoding: 'utf8',
        stdio: ['ignore', 'pipe', 'pipe'],
      }).trim();
      originalExecFileSync('git', ['update-ref', PRODUCT_LOCK_REF, liveOid, claimedOid], {
        cwd: root,
        stdio: ['ignore', 'pipe', 'pipe'],
      });
      ownerChanged = true;
      return result;
    }
    return originalExecFileSync(file, args, options);
  };

  try {
    assert.throws(() => runCli(['render'], root), /产品配置锁归属在执行期间发生变化/);
  } finally {
    childProcess.execFileSync = originalExecFileSync;
  }

  assert.equal(ownerChanged, true);
  assert.equal(fs.readFileSync(packagePath, 'utf8'), packageBefore);
  assert.equal(getProductLockOid(root), liveOid);
});

test('临时文件准备后锁引用切换时每次 rename 前阻止旧 writer 落盘', (t) => {
  const root = createFixture(t);
  const manifestPath = path.join(root, '.thinglinks-product.env');
  const packagePath = path.join(root, 'package.json');
  const manifestBefore = fs.readFileSync(manifestPath, 'utf8');
  const packageBefore = fs.readFileSync(packagePath, 'utf8');
  const liveOid = writeProductLockOwner(root, {
    pid: process.pid,
    token: 'prepared-replacement',
    createdAt: Date.now(),
  });
  const originalWriteFileSync = fs.writeFileSync;
  let ownerChanged = false;

  fs.writeFileSync = function (file, data, options) {
    const result = originalWriteFileSync(file, data, options);
    if (
      !ownerChanged &&
      typeof file === 'string' &&
      file.startsWith(root) &&
      file.includes('.tmp-')
    ) {
      const claimedOid = getProductLockOid(root);
      updateProductLockRef(root, liveOid, claimedOid);
      ownerChanged = true;
    }
    return result;
  };

  try {
    assert.throws(() => runCli(['set-version', '1.2.3'], root), /产品配置锁归属在执行期间发生变化/);
  } finally {
    fs.writeFileSync = originalWriteFileSync;
  }

  assert.equal(ownerChanged, true);
  assert.equal(fs.readFileSync(manifestPath, 'utf8'), manifestBefore);
  assert.equal(fs.readFileSync(packagePath, 'utf8'), packageBefore);
  assert.equal(
    fs.readdirSync(root).some((entry) => entry.includes('.tmp-') || entry.includes('.rollback-')),
    false,
  );
  assert.equal(getProductLockOid(root), liveOid);
});

test('临时文件 fsync 失败时不残留未登记的 tmp 文件', (t) => {
  const root = createFixture(t);
  const manifestPath = path.join(root, '.thinglinks-product.env');
  const packagePath = path.join(root, 'package.json');
  const manifestBefore = fs.readFileSync(manifestPath, 'utf8');
  const packageBefore = fs.readFileSync(packagePath, 'utf8');
  const originalOpenSync = fs.openSync;
  const originalFsyncSync = fs.fsyncSync;
  const fdPaths = new Map();
  let injected = false;

  fs.openSync = function (file, flags, mode) {
    const fd = originalOpenSync(file, flags, mode);
    fdPaths.set(fd, path.resolve(String(file)));
    return fd;
  };
  fs.fsyncSync = function (fd) {
    const target = fdPaths.get(fd);
    if (!injected && target?.startsWith(root) && target.includes('.tmp-')) {
      injected = true;
      const error = new Error('synthetic temporary fsync EIO');
      error.code = 'EIO';
      throw error;
    }
    return originalFsyncSync(fd);
  };

  try {
    assert.throws(
      () => runCli(['set-version', '1.2.3'], root),
      /synthetic temporary fsync EIO/,
    );
  } finally {
    fs.openSync = originalOpenSync;
    fs.fsyncSync = originalFsyncSync;
  }

  assert.equal(injected, true);
  assert.equal(fs.readFileSync(manifestPath, 'utf8'), manifestBefore);
  assert.equal(fs.readFileSync(packagePath, 'utf8'), packageBefore);
  assert.deepEqual(
    fs.readdirSync(root).filter((entry) => entry.includes('.tmp-')),
    [],
  );
});

test('首个 rename 后锁引用切换时不再写后续目标或执行无锁回滚', (t) => {
  const root = createFixture(t);
  const manifestPath = path.join(root, '.thinglinks-product.env');
  const packagePath = path.join(root, 'package.json');
  const packageBefore = fs.readFileSync(packagePath, 'utf8');
  const liveOid = writeProductLockOwner(root, {
    pid: process.pid,
    token: 'rename-replacement',
    createdAt: Date.now(),
  });
  const originalRenameSync = fs.renameSync;
  let ownerChanged = false;

  fs.renameSync = function (source, target) {
    const result = originalRenameSync(source, target);
    if (
      !ownerChanged &&
      typeof source === 'string' &&
      source.includes('.tmp-') &&
      target === manifestPath
    ) {
      const claimedOid = getProductLockOid(root);
      updateProductLockRef(root, liveOid, claimedOid);
      ownerChanged = true;
    }
    return result;
  };

  try {
    assert.throws(() => runCli(['set-version', '1.2.3'], root), /锁归属已变化.*未执行回滚/);
  } finally {
    fs.renameSync = originalRenameSync;
  }

  assert.equal(ownerChanged, true);
  assert.match(fs.readFileSync(manifestPath, 'utf8'), /^THINGLINKS_COMPONENT_VERSION=1\.2\.3$/m);
  assert.equal(fs.readFileSync(packagePath, 'utf8'), packageBefore);
  assert.equal(
    fs.readdirSync(root).some((entry) => entry.includes('.tmp-') || entry.includes('.rollback-')),
    false,
  );
  assert.equal(getProductLockOid(root), liveOid);
});

test('首个目标 rename 后目录 fsync EIO 时回滚已替换文件', (t) => {
  const root = createFixture(t);
  const manifestPath = path.join(root, '.thinglinks-product.env');
  const packagePath = path.join(root, 'package.json');
  const manifestBefore = fs.readFileSync(manifestPath, 'utf8');
  const packageBefore = fs.readFileSync(packagePath, 'utf8');
  const gitDir = execFileSync('git', ['rev-parse', '--git-dir'], {
    cwd: root,
    encoding: 'utf8',
  }).trim();
  const journalPath = path.resolve(root, gitDir, PRODUCT_JOURNAL_FILE);
  const originalOpenSync = fs.openSync;
  const originalFsyncSync = fs.fsyncSync;
  const originalRenameSync = fs.renameSync;
  const fdPaths = new Map();
  let firstTargetRenamed = false;
  let injected = false;

  fs.openSync = function (file, flags, mode) {
    const fd = originalOpenSync(file, flags, mode);
    fdPaths.set(fd, path.resolve(String(file)));
    return fd;
  };
  fs.renameSync = function (source, target) {
    const result = originalRenameSync(source, target);
    if (target === manifestPath && String(source).includes('.tmp-')) {
      firstTargetRenamed = true;
    }
    return result;
  };
  fs.fsyncSync = function (fd) {
    if (!injected && firstTargetRenamed && fdPaths.get(fd) === root) {
      injected = true;
      const error = new Error('synthetic first target directory fsync EIO');
      error.code = 'EIO';
      throw error;
    }
    return originalFsyncSync(fd);
  };

  try {
    assert.throws(
      () => runCli(['set-version', '1.2.3'], root),
      /synthetic first target directory fsync EIO/,
    );
  } finally {
    fs.openSync = originalOpenSync;
    fs.fsyncSync = originalFsyncSync;
    fs.renameSync = originalRenameSync;
  }

  assert.equal(firstTargetRenamed, true);
  assert.equal(injected, true);
  assert.equal(fs.readFileSync(manifestPath, 'utf8'), manifestBefore);
  assert.equal(fs.readFileSync(packagePath, 'utf8'), packageBefore);
  assert.equal(fs.existsSync(journalPath), false);
});

test('journal 删除后的目录 fsync EIO 不回滚已提交文件或形成混合版本', (t) => {
  const root = createFixture(t);
  const manifestPath = path.join(root, '.thinglinks-product.env');
  const packagePath = path.join(root, 'package.json');
  const journalPath = path.resolve(
    root,
    execFileSync('git', ['rev-parse', '--git-path', PRODUCT_JOURNAL_FILE], {
      cwd: root,
      encoding: 'utf8',
    }).trim(),
  );
  const originalOpenSync = fs.openSync;
  const originalFsyncSync = fs.fsyncSync;
  const originalUnlinkSync = fs.unlinkSync;
  const fdPaths = new Map();
  let journalRemoved = false;
  let injected = false;

  fs.openSync = function (file, flags, mode) {
    const fd = originalOpenSync(file, flags, mode);
    fdPaths.set(fd, path.resolve(String(file)));
    return fd;
  };
  fs.unlinkSync = function (file) {
    const result = originalUnlinkSync(file);
    if (path.resolve(String(file)) === journalPath) journalRemoved = true;
    return result;
  };
  fs.fsyncSync = function (fd) {
    const target = fdPaths.get(fd);
    if (journalRemoved && target === path.dirname(journalPath)) {
      injected = true;
      const error = new Error('synthetic journal directory fsync EIO');
      error.code = 'EIO';
      throw error;
    }
    return originalFsyncSync(fd);
  };

  try {
    assert.throws(
      () => runCli(['set-version', '1.2.3'], root),
      /原子更新已提交.*journal 删除已持久化/,
    );
  } finally {
    fs.openSync = originalOpenSync;
    fs.fsyncSync = originalFsyncSync;
    fs.unlinkSync = originalUnlinkSync;
  }

  assert.equal(injected, true);
  assert.match(fs.readFileSync(manifestPath, 'utf8'), /^THINGLINKS_COMPONENT_VERSION=1\.2\.3$/m);
  assert.equal(JSON.parse(fs.readFileSync(packagePath, 'utf8')).version, '1.2.3');
  assert.equal(fs.existsSync(journalPath), false);
});

test('未完成的多文件更新由持久 journal 在下一次写入前恢复', (t) => {
  const root = createFixture(t);
  const manifestPath = path.join(root, '.thinglinks-product.env');
  const packagePath = path.join(root, 'package.json');
  const gitDir = execFileSync('git', ['rev-parse', '--git-dir'], {
    cwd: root,
    encoding: 'utf8',
  }).trim();
  const journalPath = path.resolve(root, gitDir, PRODUCT_JOURNAL_FILE);
  const originalRenameSync = fs.renameSync;
  let packageWriteFailed = false;

  fs.renameSync = function (source, target) {
    if (target === packagePath && String(source).includes('.tmp-')) {
      packageWriteFailed = true;
      throw new Error('synthetic package rename failure');
    }
    if (packageWriteFailed && target === manifestPath && String(source).includes('.rollback-')) {
      throw new Error('synthetic rollback failure');
    }
    return originalRenameSync(source, target);
  };

  try {
    assert.throws(() => runCli(['set-version', '1.2.3'], root), /回滚未完成/);
  } finally {
    fs.renameSync = originalRenameSync;
  }

  assert.equal(fs.existsSync(journalPath), true);
  assert.match(fs.readFileSync(manifestPath, 'utf8'), /^THINGLINKS_COMPONENT_VERSION=1\.2\.3$/m);

  assert.doesNotThrow(() => runCli(['render'], root));
  assert.equal(fs.existsSync(journalPath), false);
  assert.match(fs.readFileSync(manifestPath, 'utf8'), /^THINGLINKS_COMPONENT_VERSION=1\.0\.8$/m);
  assert.equal(JSON.parse(fs.readFileSync(packagePath, 'utf8')).version, '1.0.8');
});

test('journal 和目标文件在 rename 前同步文件、rename 后同步父目录', (t) => {
  const root = createFixture(t);
  const manifestPath = path.join(root, '.thinglinks-product.env');
  const packagePath = path.join(root, 'package.json');
  const gitDir = execFileSync('git', ['rev-parse', '--git-dir'], {
    cwd: root,
    encoding: 'utf8',
  }).trim();
  const journalPath = path.resolve(root, gitDir, PRODUCT_JOURNAL_FILE);
  const originalOpenSync = fs.openSync;
  const originalFsyncSync = fs.fsyncSync;
  const originalRenameSync = fs.renameSync;
  const originalUnlinkSync = fs.unlinkSync;
  const fdPaths = new Map();
  const events = [];

  fs.openSync = function (file, flags, mode) {
    const fd = originalOpenSync(file, flags, mode);
    fdPaths.set(fd, path.resolve(String(file)));
    return fd;
  };
  fs.fsyncSync = function (fd) {
    events.push({ type: 'fsync', path: fdPaths.get(fd) });
    return originalFsyncSync(fd);
  };
  fs.renameSync = function (source, target) {
    events.push({
      type: 'rename',
      source: path.resolve(String(source)),
      target: path.resolve(String(target)),
    });
    return originalRenameSync(source, target);
  };
  fs.unlinkSync = function (target) {
    events.push({ type: 'unlink', target: path.resolve(String(target)) });
    return originalUnlinkSync(target);
  };

  try {
    runCli(['set-version', '1.2.3'], root);
  } finally {
    fs.openSync = originalOpenSync;
    fs.fsyncSync = originalFsyncSync;
    fs.renameSync = originalRenameSync;
    fs.unlinkSync = originalUnlinkSync;
  }

  for (const target of [journalPath, manifestPath, packagePath]) {
    const renameIndex = events.findIndex(
      (event) => event.type === 'rename' && event.target === target,
    );
    assert.notEqual(renameIndex, -1, `缺少 ${target} 的 rename`);
    const rename = events[renameIndex];
    assert.equal(
      events
        .slice(0, renameIndex)
        .some((event) => event.type === 'fsync' && event.path === rename.source),
      true,
      `${target} rename 前应 fsync 临时文件`,
    );
    assert.deepEqual(
      events[renameIndex + 1],
      { type: 'fsync', path: path.dirname(target) },
      `${target} rename 后应立即 fsync 父目录`,
    );
  }

  const journalUnlinkIndex = events.findIndex(
    (event) => event.type === 'unlink' && event.target === journalPath,
  );
  assert.notEqual(journalUnlinkIndex, -1, '成功事务应删除 journal');
  assert.deepEqual(events[journalUnlinkIndex + 1], {
    type: 'fsync',
    path: path.dirname(journalPath),
  });
});

test('临时文件清理后同步父目录', (t) => {
  const root = createFixture(t);
  const gitDir = execFileSync('git', ['rev-parse', '--git-dir'], {
    cwd: root,
    encoding: 'utf8',
  }).trim();
  const journalPath = path.resolve(root, gitDir, PRODUCT_JOURNAL_FILE);
  const originalOpenSync = fs.openSync;
  const originalFsyncSync = fs.fsyncSync;
  const originalRenameSync = fs.renameSync;
  const originalUnlinkSync = fs.unlinkSync;
  const fdPaths = new Map();
  const events = [];

  fs.openSync = function (file, flags, mode) {
    const fd = originalOpenSync(file, flags, mode);
    fdPaths.set(fd, path.resolve(String(file)));
    return fd;
  };
  fs.fsyncSync = function (fd) {
    events.push({ type: 'fsync', path: fdPaths.get(fd) });
    return originalFsyncSync(fd);
  };
  fs.renameSync = function (source, target) {
    if (path.resolve(String(target)) === journalPath) {
      throw new Error('synthetic journal rename failure');
    }
    return originalRenameSync(source, target);
  };
  fs.unlinkSync = function (target) {
    events.push({ type: 'unlink', target: path.resolve(String(target)) });
    return originalUnlinkSync(target);
  };

  try {
    assert.throws(() => runCli(['render'], root), /synthetic journal rename failure/);
  } finally {
    fs.openSync = originalOpenSync;
    fs.fsyncSync = originalFsyncSync;
    fs.renameSync = originalRenameSync;
    fs.unlinkSync = originalUnlinkSync;
  }

  const temporaryUnlinks = events
    .map((event, index) => ({ event, index }))
    .filter(({ event }) => event.type === 'unlink' && event.target.includes('.tmp-'));
  assert.notEqual(temporaryUnlinks.length, 0);
  for (const { event, index } of temporaryUnlinks) {
    assert.deepEqual(events[index + 1], {
      type: 'fsync',
      path: path.dirname(event.target),
    });
  }
});

test('目录 fsync 不支持时兼容，真实 I/O 错误不被吞掉', (t) => {
  const unsupportedRoot = createFixture(t);
  const originalOpenSync = fs.openSync;
  const originalFsyncSync = fs.fsyncSync;
  const fdPaths = new Map();

  fs.openSync = function (file, flags, mode) {
    const fd = originalOpenSync(file, flags, mode);
    fdPaths.set(fd, path.resolve(String(file)));
    return fd;
  };
  fs.fsyncSync = function (fd) {
    if (fs.statSync(fdPaths.get(fd)).isDirectory()) {
      const error = new Error('synthetic unsupported directory fsync');
      error.code = 'EINVAL';
      throw error;
    }
    return originalFsyncSync(fd);
  };

  try {
    assert.doesNotThrow(() => runCli(['render'], unsupportedRoot));
  } finally {
    fs.openSync = originalOpenSync;
    fs.fsyncSync = originalFsyncSync;
  }

  const ioErrorRoot = createFixture(t);
  let injected = false;
  fs.openSync = function (file, flags, mode) {
    const fd = originalOpenSync(file, flags, mode);
    fdPaths.set(fd, path.resolve(String(file)));
    return fd;
  };
  fs.fsyncSync = function (fd) {
    if (!injected && !fs.statSync(fdPaths.get(fd)).isDirectory()) {
      injected = true;
      const error = new Error('synthetic fsync EIO');
      error.code = 'EIO';
      throw error;
    }
    return originalFsyncSync(fd);
  };

  try {
    assert.throws(() => runCli(['render'], ioErrorRoot), /synthetic fsync EIO/);
  } finally {
    fs.openSync = originalOpenSync;
    fs.fsyncSync = originalFsyncSync;
  }
  assert.equal(injected, true);
});

test('release 的 delete-CAS 失败时报告归属变化并保留新 owner', (t) => {
  const root = createFixture(t);
  const liveOid = writeProductLockOwner(root, {
    pid: process.pid,
    token: 'release-replacement',
    createdAt: Date.now(),
  });
  const originalExecFileSync = childProcess.execFileSync;
  let ownerChanged = false;

  childProcess.execFileSync = function (file, args, options) {
    if (
      !ownerChanged &&
      file === 'git' &&
      args[0] === 'update-ref' &&
      args[1] === '-d' &&
      args[2] === PRODUCT_LOCK_REF
    ) {
      const owner = JSON.parse(
        originalExecFileSync('git', ['cat-file', 'blob', args[3]], {
          cwd: root,
          encoding: 'utf8',
          stdio: ['ignore', 'pipe', 'pipe'],
        }),
      );
      assert.equal(owner.pid, process.pid);
      assert.equal(typeof owner.token, 'string');
      assert.equal(Number.isSafeInteger(owner.createdAt), true);
      originalExecFileSync('git', ['update-ref', PRODUCT_LOCK_REF, liveOid, args[3]], {
        cwd: root,
        stdio: ['ignore', 'pipe', 'pipe'],
      });
      ownerChanged = true;
    }
    return originalExecFileSync(file, args, options);
  };

  try {
    assert.throws(() => runCli(['render'], root), /产品配置锁归属在执行期间发生变化/);
  } finally {
    childProcess.execFileSync = originalExecFileSync;
  }

  assert.equal(ownerChanged, true);
  assert.equal(getProductLockOid(root), liveOid);
});

test('检查覆盖未跟踪且未忽略的发行标识文件', (t) => {
  const root = createFixture(t);
  fs.writeFileSync(path.join(root, 'local-note.md'), '临时说明：ThingLinks-Web-Pro');

  assert.throws(() => checkProductConfig(root), /local-note\.md/);
});

test('普通待扫描符号链接指向仓外时拒绝且不解析外部内容', (t) => {
  const root = createFixture(t);
  const outside = fs.mkdtempSync(path.join(os.tmpdir(), 'thinglinks-scan-outside-'));
  t.after(() => fs.rmSync(outside, { recursive: true, force: true }));
  const outsideFile = path.join(outside, 'external.md');
  fs.writeFileSync(outsideFile, 'Community Edition');
  fs.symlinkSync(outsideFile, path.join(root, 'linked-note.md'));
  execFileSync('git', ['add', 'linked-note.md'], { cwd: root });

  assert.throws(() => checkProductConfig(root), /linked-note\.md.*符号链接/);
});

test('检查识别 BifroMQ 插件旧发行名称', (t) => {
  const root = createFixture(t);
  fs.writeFileSync(path.join(root, 'plugin-note.md'), '旧名称：BifroMQ-Plugin-Pro');

  assert.throws(() => checkProductConfig(root), /plugin-note\.md/);
});

test('检查识别代码命名和中英文发行版本标识', (t) => {
  const markers = [
    'class WebProConfig {}',
    'class WebProFeature {}',
    'const webProConfig = {};',
    'class ThingLinksJobProFeature {}',
    'class BifromqPluginProAuth {}',
    'const thinglinksProConfig = {};',
    'const thinglinksproConfig = {};',
    'const thinglinksJobProFeature = {};',
    'const webproConfig = {};',
    'const cloudproConfig = {};',
    'const utilproConfig = {};',
    'const bifromqPluginProAuth = {};',
    'const marker = "CloudPro";',
    'ThingLinksPro,',
    'const packageName = "thinglinks-pro";',
    'thinglinks_pro,',
    'thinglinkspro;',
    'console.log(data, "data-pro");',
    'console.debug(payload, "payload_pro");',
    '旧模块：thinglinks-job-pro',
    '商业版',
    'Commercial Edition',
    '社区版',
    'Community Edition',
    '开源版',
    'Pro Edition',
    'Professional Edition',
    'Open Source Edition',
  ];

  for (const [index, marker] of markers.entries()) {
    const root = createFixture(t);
    const file = `marker-${index}.txt`;
    fs.writeFileSync(path.join(root, file), marker);
    assert.throws(() => checkProductConfig(root), new RegExp(file));
  }
});

test('检查识别日文和韩文发行版本标识', (t) => {
  const markers = ['コミュニティ版', 'エンタープライズ版', '상용 버전', '커뮤니티 에디션'];

  for (const [index, marker] of markers.entries()) {
    const root = createFixture(t);
    fs.writeFileSync(path.join(root, `localized-marker-${index}.md`), marker);
    assert.throws(() => checkProductConfig(root), new RegExp(`localized-marker-${index}\\.md`));
  }
});

test('以 Pro 开头的普通单词不会被误判为发行标识', (t) => {
  const root = createFixture(t);
  fs.writeFileSync(
    path.join(root, 'protocol-note.md'),
    [
      'thinglinks-protocol-starter ProtocolMessageAdapter protocol product production',
      'Product Professional Protocol Project Process Properties',
      'ThingLinksProduct ThingLinksProfessional ThingLinksProtocol ThingLinksProject ThingLinksProcess ThingLinksProperties',
      'thinglinksProduct thinglinksProfessional thinglinksProtocol thinglinksProject thinglinksProcess thinglinksProperties',
      'thinglinksproduct thinglinksprofessional thinglinksprotocol thinglinksproject thinglinksprocess thinglinksproperties',
      'jessibuca-pro Jessibuca-Pro ant-pro-page-container-main',
      'console.log("thinglinks-protocol-starter", "jessibuca-pro", "Professional", "Product");',
    ].join('\n'),
  );

  assert.doesNotThrow(() => checkProductConfig(root));
});

test('配置上下文中的裸发行编码会被识别', (t) => {
  const markers = [
    'edition: community',
    '"editionCode": "enterprise",',
    "const productEdition = 'commercial';",
    'THINGLINKS_EDITION_CODE=community',
  ];

  for (const [index, marker] of markers.entries()) {
    const root = createFixture(t);
    const file = `edition-context-${index}.txt`;
    fs.writeFileSync(path.join(root, file), marker);
    assert.throws(() => checkProductConfig(root), new RegExp(file));
  }
});

test('普通英文中的发行单词不会被误判', (t) => {
  const root = createFixture(t);
  fs.writeFileSync(
    path.join(root, 'ordinary-english.md'),
    [
      'The community discusses enterprise architecture and commercial support.',
      'Enterprise customers can join the community for commercial integrations.',
      'This edition compares communities and enterprises without defining configuration.',
    ].join('\n'),
  );

  assert.doesNotThrow(() => checkProductConfig(root));
});

test('同步保护路径中的发行信息不会被当作散落标识', (t) => {
  const root = createFixture(t, MANIFEST.replace(PROTECTED_LINE, `${PROTECTED_LINE},README.md`));
  fs.writeFileSync(
    path.join(root, 'README.md'),
    `thinglinks 商业版 Commercial Edition\n\n[${COMMERCIAL_LICENSE_TITLE}](LICENSE)\n`,
  );
  execFileSync('git', ['add', 'README.md'], { cwd: root });

  assert.doesNotThrow(() => checkProductConfig(root));
});

test('同步保护路径拒绝空项、重复项和非规范相对路径', (t) => {
  const current =
    'THINGLINKS_SYNC_PROTECTED_PATHS=.thinglinks-product.env,LICENSE';
  const invalidCases = [
    {
      value: 'THINGLINKS_SYNC_PROTECTED_PATHS=.thinglinks-product.env,,LICENSE',
      message: /同步保护路径不能包含空项/,
    },
    {
      value:
        'THINGLINKS_SYNC_PROTECTED_PATHS=.thinglinks-product.env,LICENSE,LICENSE',
      message: /同步保护路径重复：LICENSE/,
    },
    {
      value:
        'THINGLINKS_SYNC_PROTECTED_PATHS=.thinglinks-product.env,LICENSE,/tmp/local',
      message: /同步保护路径不得使用绝对路径/,
    },
    {
      value:
        'THINGLINKS_SYNC_PROTECTED_PATHS=.thinglinks-product.env,LICENSE,../local',
      message: /同步保护路径禁止越界或非规范化片段/,
    },
    {
      value: 'THINGLINKS_SYNC_PROTECTED_PATHS=./.thinglinks-product.env,LICENSE',
      message: /同步保护路径必须使用规范化相对路径/,
    },
    {
      value:
        'THINGLINKS_SYNC_PROTECTED_PATHS=.thinglinks-product.env,LICENSE,docs//local',
      message: /同步保护路径禁止越界或非规范化片段/,
    },
    {
      value:
        'THINGLINKS_SYNC_PROTECTED_PATHS=.thinglinks-product.env,LICENSE,docs/./local',
      message: /同步保护路径禁止越界或非规范化片段/,
    },
  ];

  for (const { value, message } of invalidCases) {
    const root = createFixture(t, MANIFEST.replace(current, value));
    assert.throws(() => checkProductConfig(root), message);
  }
});

test('同步保护路径拒绝 glob 且必须保护清单和授权文件', (t) => {
  const current =
    'THINGLINKS_SYNC_PROTECTED_PATHS=.thinglinks-product.env,LICENSE';
  const invalidCases = [
    {
      value: 'THINGLINKS_SYNC_PROTECTED_PATHS=.thinglinks-product.env,LICENSE,LICENSE-*',
      message: /不得包含 glob 元字符/,
    },
    {
      value: 'THINGLINKS_SYNC_PROTECTED_PATHS=LICENSE',
      message: /必须包含 \.thinglinks-product\.env/,
    },
    {
      value: 'THINGLINKS_SYNC_PROTECTED_PATHS=.thinglinks-product.env',
      message: /必须包含 LICENSE/,
    },
  ];

  for (const { value, message } of invalidCases) {
    const root = createFixture(t, MANIFEST.replace(current, value));
    assert.throws(() => checkProductConfig(root), message);
  }
});

test('同步保护路径中的每个普通文件均在仓库中存在', (t) => {
  const current =
    'THINGLINKS_SYNC_PROTECTED_PATHS=.thinglinks-product.env,LICENSE';
  const root = createFixture(t, MANIFEST.replace(current, `${current},docs/product-boundary`));

  assert.throws(() => checkProductConfig(root), /同步保护路径不存在：docs\/product-boundary/);
});

test('同步保护路径拒绝目录，防止整个 src 或 docs 绕过扫描', (t) => {
  const current =
    'THINGLINKS_SYNC_PROTECTED_PATHS=.thinglinks-product.env,LICENSE';
  for (const directory of ['src', 'docs']) {
    const root = createFixture(t, MANIFEST.replace(current, `${current},${directory}`));
    fs.mkdirSync(path.join(root, directory));

    assert.throws(() => checkProductConfig(root), /同步保护路径.*普通文件/);
  }
});

test('授权文件和同步保护路径拒绝符号链接及仓库 realpath 越界', (t) => {
  const root = createFixture(t);
  const outside = fs.mkdtempSync(path.join(os.tmpdir(), 'thinglinks-product-outside-'));
  t.after(() => fs.rmSync(outside, { recursive: true, force: true }));
  fs.writeFileSync(path.join(outside, 'license.txt'), `${COMMERCIAL_LICENSE_TITLE}\n`);
  fs.rmSync(path.join(root, 'LICENSE'));
  fs.symlinkSync(path.join(outside, 'license.txt'), path.join(root, 'LICENSE'));

  assert.throws(() => checkProductConfig(root), /符号链接|仓库边界/);

  fs.rmSync(path.join(root, 'LICENSE'));
  fs.writeFileSync(path.join(root, 'LICENSE'), `${COMMERCIAL_LICENSE_TITLE}\n`);
  fs.symlinkSync(outside, path.join(root, 'protected-docs'));
  const manifest = fs
    .readFileSync(path.join(root, '.thinglinks-product.env'), 'utf8')
    .replace(PROTECTED_LINE, `${PROTECTED_LINE},protected-docs`);
  fs.writeFileSync(path.join(root, '.thinglinks-product.env'), manifest);

  assert.throws(() => checkProductConfig(root), /符号链接|仓库边界/);
});

test('校验清单格式版本、授权模型和运行标识', (t) => {
  const invalidCases = [
    {
      manifest: MANIFEST.replace(
        'THINGLINKS_PRODUCT_MANIFEST_VERSION=1',
        'THINGLINKS_PRODUCT_MANIFEST_VERSION=2',
      ),
      message: /清单格式版本仅支持 1/,
    },
    {
      manifest: MANIFEST.replace(
        'THINGLINKS_LICENSE_MODEL=commercial',
        'THINGLINKS_LICENSE_MODEL=private',
      ),
      message: /授权模型仅允许/,
    },
    {
      manifest: MANIFEST.replace(
        'THINGLINKS_WEB_CLIENT_ID=thinglinks_web',
        'THINGLINKS_WEB_CLIENT_ID=thinglinks_pro',
      ),
      message: /THINGLINKS_WEB_CLIENT_ID/,
    },
    {
      manifest: MANIFEST.replace(
        'THINGLINKS_MQ_NAMESPACE=thinglinks',
        'THINGLINKS_MQ_NAMESPACE=ThingLinks!',
      ),
      message: /THINGLINKS_MQ_NAMESPACE/,
    },
    {
      manifest: MANIFEST.replace(
        'THINGLINKS_PUBLIC_SITE_URL=https://thinglinks.mqttsnet.com',
        'THINGLINKS_PUBLIC_SITE_URL=http://thinglinks.mqttsnet.com',
      ),
      message: /THINGLINKS_PUBLIC_SITE_URL/,
    },
    {
      manifest: MANIFEST.replace(
        'THINGLINKS_PUBLIC_SITE_URL=https://thinglinks.mqttsnet.com',
        'THINGLINKS_PUBLIC_SITE_URL=https://thinglinks.mqttsnet.com/private?token=value',
      ),
      message: /THINGLINKS_PUBLIC_SITE_URL/,
    },
  ];

  for (const { manifest, message } of invalidCases) {
    const root = createFixture(t, manifest);
    assert.throws(() => checkProductConfig(root), message);
  }
});

test('发行类型与授权模型拒绝不匹配组合', (t) => {
  const invalidManifests = [
    MANIFEST.replace('THINGLINKS_EDITION_CODE=commercial', 'THINGLINKS_EDITION_CODE=community'),
    MANIFEST.replace('THINGLINKS_LICENSE_MODEL=commercial', 'THINGLINKS_LICENSE_MODEL=open-source'),
  ];

  for (const manifest of invalidManifests) {
    const root = createFixture(t, manifest);
    assert.throws(() => checkProductConfig(root), /发行类型与授权模型组合不匹配/);
  }
});

test('已停用的发行版本编码和授权模型被拒绝', (t) => {
  const cases = [
    {
      manifest: MANIFEST.replace(
        'THINGLINKS_EDITION_CODE=commercial',
        'THINGLINKS_EDITION_CODE=enterprise',
      ),
      message: /发行版本编码仅允许 community、commercial/,
    },
    {
      manifest: MANIFEST.replace(
        'THINGLINKS_LICENSE_MODEL=commercial',
        'THINGLINKS_LICENSE_MODEL=dual-license',
      ),
      message: /授权模型仅允许 open-source、commercial/,
    },
  ];

  for (const { manifest, message } of cases) {
    const root = createFixture(t, manifest);
    assert.throws(() => checkProductConfig(root), message);
  }
});

test('发行类型与授权模型接受开源版和商业版', (t) => {
  for (const manifest of [OPEN_SOURCE_MANIFEST, MANIFEST]) {
    const root = createFixture(t, manifest);
    assert.doesNotThrow(() => checkProductConfig(root));
  }
});

test('package license 由授权模型派生，检查拒绝篡改且 render 可恢复', (t) => {
  const cases = [
    { manifest: MANIFEST, expected: LICENSE_FILE_PACKAGE_LICENSE },
    { manifest: OPEN_SOURCE_MANIFEST, expected: OPEN_SOURCE_PACKAGE_LICENSE },
  ];

  for (const { manifest, expected } of cases) {
    const root = createFixture(t, manifest);
    const packagePath = path.join(root, 'package.json');
    const packageJson = JSON.parse(fs.readFileSync(packagePath, 'utf8'));
    // 改为另一授权模型的 package license，模拟跨版本同步带入的篡改。
    packageJson.license =
      expected === OPEN_SOURCE_PACKAGE_LICENSE ? LICENSE_FILE_PACKAGE_LICENSE : OPEN_SOURCE_PACKAGE_LICENSE;
    fs.writeFileSync(packagePath, `${JSON.stringify(packageJson, null, 2)}\n`);

    assert.throws(() => checkProductConfig(root), /package\.json license 应为/);
    runCli(['render'], root);
    assert.equal(JSON.parse(fs.readFileSync(packagePath, 'utf8')).license, expected);
  }
});

test('发行展示名称与发行编码保持固定映射', (t) => {
  const cases = [
    MANIFEST.replace('THINGLINKS_EDITION_NAME_EN=Commercial', 'THINGLINKS_EDITION_NAME_EN=Enterprise'),
    OPEN_SOURCE_MANIFEST.replace('THINGLINKS_EDITION_NAME_ZH=开源版', 'THINGLINKS_EDITION_NAME_ZH=社区版'),
  ];

  for (const manifest of cases) {
    const root = createFixture(t, manifest);
    assert.throws(() => checkProductConfig(root), /发行展示名称与发行编码不匹配/);
  }
});

test('授权文件必须存在且为仓库内普通文件', (t) => {
  const root = createFixture(t);
  fs.rmSync(path.join(root, 'LICENSE'));

  assert.throws(() => checkProductConfig(root), /授权文件不存在/);
});

test('LICENSE 的 BOM 和 CRLF 不影响识别', (t) => {
  const root = createFixture(t);
  fs.writeFileSync(path.join(root, 'LICENSE'), `\uFEFF${COMMERCIAL_LICENSE_TITLE}\r\n`);
  assert.doesNotThrow(() => checkProductConfig(root));

  const openSource = createFixture(t, OPEN_SOURCE_MANIFEST);
  fs.writeFileSync(
    path.join(openSource, 'LICENSE'),
    `\uFEFF${APACHE_LICENSE_TEXT.replace(/\n/g, '\r\n')}`,
  );
  assert.doesNotThrow(() => checkProductConfig(openSource));
});

test('授权文件必须为 LICENSE 且与授权模型一致', (t) => {
  const renamed = createFixture(
    t,
    MANIFEST.replace('THINGLINKS_LICENSE_FILE=LICENSE', 'THINGLINKS_LICENSE_FILE=LICENSE-COMMERCIAL'),
  );
  assert.throws(() => checkProductConfig(renamed), /授权文件必须为 LICENSE/);

  for (const [manifest, foreignLicense] of [
    [MANIFEST, APACHE_LICENSE_TEXT],
    [OPEN_SOURCE_MANIFEST, `${COMMERCIAL_LICENSE_TITLE}\n`],
    [OPEN_SOURCE_MANIFEST, `${APACHE_LICENSE_TEXT}\nSupplementary terms apply.\n`],
  ]) {
    const root = createFixture(t, manifest);
    fs.writeFileSync(path.join(root, 'LICENSE'), foreignLicense);
    assert.throws(() => checkProductConfig(root), /授权文件与授权模型不一致/);
  }

  const supplemented = createFixture(t, OPEN_SOURCE_MANIFEST);
  fs.appendFileSync(path.join(supplemented, 'LICENSE'), '\nSupplementary terms apply.\n');
  assert.throws(() => checkProductConfig(supplemented), /必须是未经修改的 Apache License 2\.0 原文/);
});

test('授权说明文件必须纳入同步保护，且不得混入另一发行版本的授权信息', (t) => {
  const unprotected = createFixture(t);
  fs.writeFileSync(path.join(unprotected, 'README.md'), '# thinglinks\n');
  assert.throws(
    () => checkProductConfig(unprotected),
    /同步保护路径必须包含本发行版本的授权说明文件：README\.md/,
  );

  const withProtectedReadme = (manifest) =>
    manifest.replace(PROTECTED_LINE, `${PROTECTED_LINE},README.md`);
  const foreignCases = [
    [MANIFEST, 'thinglinks 开源许可协议'],
    [MANIFEST, 'thinglinks オープンソースライセンス'],
    [MANIFEST, 'LICENSE-COMMERCIAL'],
    [MANIFEST, 'thinglinks开源许可协议'],
    [MANIFEST, 'thinglinks\nOpen Source License'],
    [MANIFEST, 'THINGLINKS OPEN SOURCE LICENSE'],
    [OPEN_SOURCE_MANIFEST, 'thinglinks Commercial License'],
    [OPEN_SOURCE_MANIFEST, 'thinglinks 상용 라이선스'],
    [OPEN_SOURCE_MANIFEST, 'thinglinks\nCommercial License'],
    [OPEN_SOURCE_MANIFEST, 'thinglinks 开源许可协议'],
    [OPEN_SOURCE_MANIFEST, 'LICENSE-COMMERCIAL'],
  ];
  for (const [manifest, text] of foreignCases) {
    const root = createFixture(t, withProtectedReadme(manifest));
    fs.writeFileSync(path.join(root, 'README.md'), `# thinglinks\n\n${text}\n`);
    assert.throws(() => checkProductConfig(root), /不属于本发行版本的授权信息/, text);
  }

  for (const [manifest, text] of [
    [MANIFEST, 'thinglinks 商业版许可协议'],
    [MANIFEST, 'thinglinks\nCommercial License'],
    [OPEN_SOURCE_MANIFEST, 'Apache License 2.0'],
  ]) {
    const root = createFixture(t, withProtectedReadme(manifest));
    fs.writeFileSync(path.join(root, 'README.md'), `# thinglinks\n\n${text}\n`);
    assert.doesNotThrow(() => checkProductConfig(root), text);
  }
});

test('商业版授权说明文件必须引用商业版许可，防止被开源版同名文件覆盖', (t) => {
  for (const doc of ['README.md', 'licenses/README.md']) {
    const root = createFixture(t, MANIFEST.replace(PROTECTED_LINE, `${PROTECTED_LINE},${doc}`));
    fs.mkdirSync(path.dirname(path.join(root, doc)), { recursive: true });
    fs.writeFileSync(path.join(root, doc), '# thinglinks\n\nLicensed under the Apache License 2.0.\n');
    assert.throws(() => checkProductConfig(root), /未引用本发行版本的许可/, doc);
  }

  const openSource = createFixture(
    t,
    OPEN_SOURCE_MANIFEST.replace(PROTECTED_LINE, `${PROTECTED_LINE},README.md`),
  );
  fs.writeFileSync(path.join(openSource, 'README.md'), '# thinglinks\n\nApache License 2.0\n');
  assert.doesNotThrow(() => checkProductConfig(openSource));
});

test('产品清单拒绝未知配置键和非注释语法', (t) => {
  const invalidManifests = [
    {
      manifest: `${MANIFEST}# 未知配置\nTHINGLINKS_UNEXPECTED=value\n`,
      message: /未知配置项 THINGLINKS_UNEXPECTED/,
    },
    {
      manifest: `${MANIFEST}source .env.local\n`,
      message: /不支持的语法/,
    },
    {
      manifest: MANIFEST.replace(
        'THINGLINKS_PRODUCT_NAME=ThingLinks',
        'THINGLINKS_PRODUCT_NAME="ThingLinks\'',
      ),
      message: /引号必须同种且成对闭合/,
    },
  ];

  for (const { manifest, message } of invalidManifests) {
    const root = createFixture(t, manifest);
    assert.throws(() => checkProductConfig(root), message);
  }
});

test('中文注释与配置键之间不允许空行', (t) => {
  const root = createFixture(
    t,
    MANIFEST.replace(
      '# 产品名称\nTHINGLINKS_PRODUCT_NAME',
      '# 产品名称\n\nTHINGLINKS_PRODUCT_NAME',
    ),
  );

  assert.throws(
    () => checkProductConfig(root),
    /配置项 THINGLINKS_PRODUCT_NAME 前必须紧邻一行中文注释/,
  );
});

test('非发行身份字段拒绝独立英文版本词和中文版本标识', (t) => {
  const invalidValues = [
    ['THINGLINKS_PRODUCT_CODE=thinglinks', 'THINGLINKS_PRODUCT_CODE=thinglinks-pro'],
    ['THINGLINKS_PRODUCT_CODE=thinglinks', 'THINGLINKS_PRODUCT_CODE=thinglinkspro'],
    ['THINGLINKS_PRODUCT_NAME=ThingLinks', 'THINGLINKS_PRODUCT_NAME="ThingLinks Community"'],
    [
      'THINGLINKS_PRODUCT_NAME_ZH=ThingLinks物联网平台',
      'THINGLINKS_PRODUCT_NAME_ZH=ThingLinks商业版',
    ],
    ['THINGLINKS_COMPONENT_CODE=thinglinks-web-visualize', 'THINGLINKS_COMPONENT_CODE=thinglinks-commercial'],
    [
      'THINGLINKS_COMPONENT_NAME="ThingLinks Web Visualize"',
      'THINGLINKS_COMPONENT_NAME="ThingLinks Enterprise"',
    ],
    ['THINGLINKS_COMPONENT_NAME="ThingLinks Web Visualize"', 'THINGLINKS_COMPONENT_NAME="ThingLinksWebPro"'],
    [
      'THINGLINKS_NPM_PACKAGE_NAME=thinglinks-web-visualize',
      'THINGLINKS_NPM_PACKAGE_NAME=thinglinks-community',
    ],
    ['THINGLINKS_WEB_CLIENT_ID=thinglinks_web', 'THINGLINKS_WEB_CLIENT_ID=thinglinks_enterprise'],
    ['THINGLINKS_MQ_NAMESPACE=thinglinks', 'THINGLINKS_MQ_NAMESPACE=thinglinks-community'],
  ];

  for (const [currentValue, invalidValue] of invalidValues) {
    const root = createFixture(t, MANIFEST.replace(currentValue, invalidValue));
    assert.throws(() => checkProductConfig(root), /不得包含发行版本标识/);
  }
});

test('稳定身份字段拒绝 Professional Edition 和 Open Source Edition', (t) => {
  const invalidNames = ['ThingLinks Professional Edition', 'ThingLinks Open Source Edition'];

  for (const name of invalidNames) {
    const root = createFixture(
      t,
      MANIFEST.replace('THINGLINKS_PRODUCT_NAME=ThingLinks', `THINGLINKS_PRODUCT_NAME="${name}"`),
    );
    assert.throws(() => checkProductConfig(root), /不得包含发行版本标识/);
  }
});

test('稳定身份字段允许 Professional Platform 和常见 Pro 前缀单词', (t) => {
  const allowedNames = [
    'ThingLinks Professional Platform',
    'ThingLinks Product',
    'ThingLinks Protocol',
    'ThingLinks Project',
    'ThingLinks Process',
    'ThingLinks Properties',
  ];

  for (const name of allowedNames) {
    const manifest = MANIFEST.replace(
      'THINGLINKS_PRODUCT_NAME=ThingLinks',
      `THINGLINKS_PRODUCT_NAME="${name}"`,
    );
    const root = createFixture(t, manifest);
    assert.doesNotThrow(() => checkProductConfig(root));
  }
});
