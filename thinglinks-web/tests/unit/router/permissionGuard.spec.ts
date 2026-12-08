import { expect, jest, test } from '@jest/globals';
import { createMemoryHistory, createRouter } from 'vue-router';
import type { RouteRecordRaw } from 'vue-router';
import { createPermissionGuard } from '/@/router/guard/permissionGuard';
import { basicRoutes } from '/@/router/routes';
import { PAGE_NOT_FOUND_NAME } from '/@/router/constant';

const mockBuildRoutes = jest.fn(async () => [
  { path: '/devices/:id', name: 'DeviceDetail', component: { render: () => null } },
]);

jest.mock('/@/hooks/web/useI18n', () => ({ t: (key: string) => key }));
jest.mock('/@/store/modules/permission', () => ({
  usePermissionStoreWithOut: () => ({
    getIsDynamicAddedRoute: false,
    buildRoutesAction: mockBuildRoutes,
    setDynamicAddedRoute(added: boolean) {
      this.getIsDynamicAddedRoute = added;
    },
  }),
}));
jest.mock('/@/store/modules/user', () => ({
  useUserStoreWithOut: () => ({ getToken: 'test', getUserInfo: {}, getLastUpdateTime: 1 }),
}));

test('首次直达授权菜单时重新匹配动态路由，并保留路径参数、查询和锚点', async () => {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: basicRoutes as unknown as RouteRecordRaw[],
  });
  createPermissionGuard(router);

  const url = '/devices/42?tab=events&filter=a%26b&tag=a&tag=b#latest';
  expect(router.resolve(url).name).toBe(PAGE_NOT_FOUND_NAME);
  await router.push(url);
  expect(mockBuildRoutes).toHaveBeenCalledTimes(1);
  expect(router.currentRoute.value).toMatchObject({
    name: 'DeviceDetail',
    fullPath: url,
    params: { id: '42' },
    query: { tab: 'events', filter: 'a&b', tag: ['a', 'b'] },
    hash: '#latest',
  });
  expect(router.resolve('/outside-this-menu').name).toBe(PAGE_NOT_FOUND_NAME);
});
