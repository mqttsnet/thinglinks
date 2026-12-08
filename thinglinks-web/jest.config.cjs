/** @type {import('jest').Config} */
module.exports = {
  clearMocks: true,
  testEnvironment: 'jsdom',
  moduleFileExtensions: ['js', 'json', 'ts', 'tsx', 'vue'],
  testMatch: ['<rootDir>/tests/unit/**/*.spec.ts'],
  transform: {
    '^.+\\.vue$': '@vue/vue3-jest',
    // 包了一层的 ts-jest：编译后把 import.meta 换成全局替身，详见该文件注释
    '^.+\\.(ts|tsx)$': '<rootDir>/tests/unit/transformers/tsJestImportMeta.cjs',
    '^.+\\.js$': 'babel-jest',
  },
  globals: {
    'ts-jest': {
      tsconfig: '<rootDir>/tsconfig.test.json',
      diagnostics: true,
      isolatedModules: true,
    },
  },
  // 顺序敏感：jest 取首个命中的映射，专用替身要排在通用别名前面。
  moduleNameMapper: {
    // lodash-es 只发 ESM，落在 node_modules 里不会被转译。lodash 是同一个库的
    // CommonJS 构建，具名导入等价。
    '^lodash-es$': 'lodash',
    '^/@/(.*)$': '<rootDir>/src/$1',
    '^/#/(.*)$': '<rootDir>/types/$1',
    '\\.(css|less|scss|sass)$': '<rootDir>/tests/unit/stubs/styleMock.js',
    '\\.(png|jpe?g|gif|svg|webp|wasm)$': '<rootDir>/tests/unit/stubs/fileMock.js',
  },
  setupFilesAfterEnv: ['<rootDir>/tests/unit/setup.ts'],
};
