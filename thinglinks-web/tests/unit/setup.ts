import { config } from '@vue/test-utils';
import { createPinia, setActivePinia } from 'pinia';

/**
 * 每个用例前装一个干净的 Pinia。
 *
 * 组件在 onMounted 里直接调 useUserStore()，没有活动实例会抛
 * "getActivePinia was called with no active Pinia"。逐个用例挂 plugins 太啰嗦，
 * 而且每次新建实例才能保证用例之间不串 store 状态。
 *
 * 同时作为 app 插件装上：只设 active 实例虽然能跑，但 Vue 会一直警告
 * 'injection "Symbol(pinia)" not found'，噪音会盖住以后真正该看的警告。
 */
beforeEach(() => {
  const pinia = createPinia();
  setActivePinia(pinia);
  config.global.plugins = [pinia];
});

Object.defineProperty(window, 'matchMedia', {
  configurable: true,
  value: (query: string) => ({
    matches: false,
    media: query,
    onchange: null,
    addListener: jest.fn(),
    removeListener: jest.fn(),
    addEventListener: jest.fn(),
    removeEventListener: jest.fn(),
    dispatchEvent: jest.fn(),
  }),
});

Object.defineProperty(HTMLMediaElement.prototype, 'play', {
  configurable: true,
  value: jest.fn(() => Promise.resolve()),
});

Object.defineProperty(HTMLMediaElement.prototype, 'pause', {
  configurable: true,
  value: jest.fn(),
});

/**
 * `import.meta` 的替身。
 *
 * tests/unit/transformers/tsJestImportMeta.cjs 会把编译产物里的 `import.meta`
 * 重写成 `globalThis.__viteImportMeta__`，运行期的值由这里提供。
 *
 * env 按「test 模式的开发构建」取值，三者自洽：MODE='test'、DEV=true、PROD=false。
 * DEV=true 让 `enableStorageEncryption` 为 false，测试不必真的跑 AES。
 * glob 一律返回空表：路由靠它自动收模块，组件用例不需要真实路由表。
 */
(globalThis as any).__viteImportMeta__ = {
  url: 'file:///thinglinks-web/tests/unit/',
  glob: () => ({}),
  globEager: () => ({}),
  env: {
    MODE: 'test',
    DEV: true,
    PROD: false,
    SSR: false,
    BASE_URL: '/',
    VITE_GLOB_APP_TITLE: 'ThingLinks',
    VITE_GLOB_APP_SHORT_NAME: 'THINGLINKS',
    VITE_GLOB_API_URL: '/api',
    VITE_GLOB_API_URL_PREFIX: '',
    VITE_GLOB_UPLOAD_URL: '/api/upload',
    VITE_GLOB_CLIENT_ID: 'test-client',
    VITE_GLOB_CLIENT_SECRET: 'test-secret',
    VITE_GLOB_MULTI_TENANT_TYPE: 'DATASOURCE_COLUMN',
    VITE_GLOB_SHOW_CAPTCHA: 'false',
    VITE_GLOB_TIPS: '',
    VITE_GLOB_DEF_APPLICATION_ID: '1',
    VITE_GLOB_BASE_APPLICATION_ID: '2',
    VITE_GLOB_DEV_OPERATION_APPLICATION_ID: '3',
    VITE_GLOB_PREVIEW_URL_PREFIX: '',
    VITE_GLOB_TOKEN_KEY: 'token',
    VITE_GLOB_TENANT_ID_KEY: 'tenantId',
    VITE_GLOB_APPLICATION_ID_KEY: 'applicationId',
    VITE_GLOB_AUTHORIZATION_KEY: 'Authorization',
    VITE_GLOB_AXIOS_TIMEOUT: '30000',
  },
};
