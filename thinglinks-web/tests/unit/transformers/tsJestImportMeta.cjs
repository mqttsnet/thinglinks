/**
 * ts-jest 外面包一层，把编译产物里的 `import.meta` 换成全局替身。
 *
 * 起因：ts-jest 把 TS 编译成 CommonJS，但 `import.meta` 是 ESM 专属语法，
 * 它原样留在产物里，Node 加载时直接抛
 * `SyntaxError: Cannot use 'import.meta' outside a module`。
 * 本仓有 20 个模块用到它（`utils/env` 读 Vite 环境变量、router 用
 * `import.meta.glob` 自动收路由），任何传递依赖到这些模块的组件用例都会在
 * 加载阶段挂掉，逐个 mock 是打地鼠。
 *
 * 替身由 tests/unit/setup.ts 挂在 globalThis 上。
 */
const { default: tsJest } = require('ts-jest');

const base = tsJest.createTransformer();

/** 只替换独立的 `import.meta`，不碰 `import.metaFoo` 这类标识符 */
const IMPORT_META = /\bimport\s*\.\s*meta\b/g;
const REPLACEMENT = 'globalThis.__viteImportMeta__';

function patch(output) {
  if (typeof output === 'string') {
    return output.replace(IMPORT_META, REPLACEMENT);
  }
  if (output && typeof output.code === 'string') {
    return { ...output, code: output.code.replace(IMPORT_META, REPLACEMENT) };
  }
  return output;
}

module.exports = {
  ...base,
  process(sourceText, sourcePath, options) {
    return patch(base.process(sourceText, sourcePath, options));
  },
  getCacheKey(sourceText, sourcePath, options) {
    const inner = base.getCacheKey ? base.getCacheKey(sourceText, sourcePath, options) : '';
    // 换了替换规则要让缓存失效，否则读到上一次没替换的产物
    return `${inner}:import-meta:${REPLACEMENT}`;
  },
};
