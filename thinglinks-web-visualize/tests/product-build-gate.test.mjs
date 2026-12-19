import assert from 'node:assert/strict';
import fs from 'node:fs';
import test from 'node:test';

const packageInfo = JSON.parse(
  fs.readFileSync(new URL('../package.json', import.meta.url), 'utf8'),
);

test('所有直接 Vite 构建命令在启动 Vite 前仅执行一次完整产品门禁', () => {
  const buildScripts = ['build'];

  for (const scriptName of buildScripts) {
    const command = packageInfo.scripts[scriptName];
    assert.equal(
      command.match(/pnpm product:check/g)?.length,
      1,
      `${scriptName} 必须且只能执行一次产品门禁`,
    );
    assert.ok(
      command.indexOf('pnpm product:check') < command.indexOf('vite build'),
      `${scriptName} 必须在 Vite 启动前执行产品门禁`,
    );
  }
});

test('工程提供独立且不可跳过的类型检查命令', () => {
  assert.equal(packageInfo.scripts['type:check'], 'vue-tsc --noEmit');
});

test('生产构建默认关闭 mock，Iframe 示例地址与统一站点一致', () => {
  const viteSource = fs.readFileSync(new URL('../vite.config.ts', import.meta.url), 'utf8');
  const manifestSource = fs.readFileSync(
    new URL('../.thinglinks-product.env', import.meta.url),
    'utf8',
  );
  const iframeSource = fs.readFileSync(
    new URL('../src/packages/components/Informations/Mores/Iframe/config.ts', import.meta.url),
    'utf8',
  );

  assert.match(viteSource, /prodEnabled:\s*false/);
  assert.match(manifestSource, /^THINGLINKS_PUBLIC_SITE_URL=https:\/\/thinglinks\.mqttsnet\.com$/m);
  assert.match(iframeSource, /productInfo\.publicSiteUrl/);
  assert.doesNotMatch(iframeSource, /https:\/\//);
});

test('客户端标识只由产品清单注入，环境文件不重复维护', () => {
  const envSource = fs.readFileSync(new URL('../.env', import.meta.url), 'utf8');
  assert.doesNotMatch(envSource, /^VITE_GLOB_CLIENT_ID=/m);
});

test('授权文件和产品说明与清单中的授权模型一致', () => {
  const manifestSource = fs.readFileSync(
    new URL('../.thinglinks-product.env', import.meta.url),
    'utf8',
  );
  const manifest = Object.fromEntries(
    manifestSource
      .split(/\r?\n/)
      .filter((line) => line && !line.startsWith('#'))
      .map((line) => {
        const separator = line.indexOf('=');
        return [line.slice(0, separator), line.slice(separator + 1).replace(/^"|"$/g, '')];
      }),
  );
  const licenseFile = manifest.THINGLINKS_LICENSE_FILE;
  const licenseSource = fs.readFileSync(new URL(`../${licenseFile}`, import.meta.url), 'utf8');
  const readmes = ['README.md', 'README.zh-CN.md', 'README.ja.md', 'README.ko.md'];

  assert.equal(licenseFile, 'LICENSE');
  assert.doesNotMatch(licenseSource, /LICENSE-COMMERCIAL/);
  for (const file of readmes) {
    const source = fs.readFileSync(new URL(`../${file}`, import.meta.url), 'utf8');
    assert.match(source, /\]\(LICENSE\)/, file);
  }

  if (manifest.THINGLINKS_LICENSE_MODEL === 'open-source') {
    // 开源版的 LICENSE 是未经修改的 Apache License 2.0 原文，与随包分发的副本一致。
    assert.equal(packageInfo.license, 'Apache-2.0');
    const apacheSource = fs.readFileSync(
      new URL('../public/licenses/Apache-2.0.txt', import.meta.url),
      'utf8',
    );
    assert.equal(licenseSource, apacheSource);
    return;
  }

  assert.equal(manifest.THINGLINKS_LICENSE_MODEL, 'commercial');
  assert.equal(packageInfo.license, 'SEE LICENSE IN LICENSE');
  assert.match(licenseSource, /^thinglinks 商业版许可协议\n/);
});
