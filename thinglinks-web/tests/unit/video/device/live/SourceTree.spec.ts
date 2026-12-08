import { flushPromises, shallowMount } from '@vue/test-utils';
import { tree as groupTree } from '/@/api/video/device/group';
import { listByGroup } from '/@/api/video/device/groupRelation';
import { page as channelPage } from '/@/api/video/device/channel';
import SourceTree from '/@/views/video/device/live/components/SourceTree.vue';

jest.mock('/@/api/video/device/group', () => ({ tree: jest.fn() }));
jest.mock('/@/api/video/device/groupRelation', () => ({ listByGroup: jest.fn() }));
jest.mock('/@/api/video/device/channel', () => ({ page: jest.fn() }));
jest.mock('/@/api/video/media/proxy', () => ({ page: jest.fn() }));
jest.mock('/@/api/video/media/push', () => ({ page: jest.fn() }));
jest.mock('/@/hooks/web/useI18n', () => ({
  useI18n: () => ({ t: (key: string) => key }),
  // 真实模块同时导出具名的 t，router/routes/basic.ts 在模块作用域直接调它
  t: (key: string) => key,
}));
jest.mock('/@/components/Icon', () => ({ Icon: { template: '<span />' } }));
jest.mock('ant-design-vue', () => ({
  Empty: { PRESENTED_IMAGE_SIMPLE: 'simple' },
  // hooks/web/useMessage 在模块作用域就调 notification.config，
  // 它经 store/modules/user → utils/http/axios 被传递加载进来
  notification: { config: jest.fn() },
}));
jest.mock('/@/utils/thinglinks/common', () => ({ isTruthyStatus: Boolean }));

const mockedGroupTree = groupTree as jest.MockedFunction<typeof groupTree>;
const mockedListByGroup = listByGroup as jest.MockedFunction<typeof listByGroup>;
const mockedChannelPage = channelPage as jest.MockedFunction<typeof channelPage>;

function gbChannel(channelIdentification: string) {
  return {
    deviceIdentification: 'device-1',
    channelIdentification,
    channelName: channelIdentification,
    onlineStatus: true,
    hasAudio: true,
    ptzCapability: true,
    talkCapability: true,
    accessProtocol: 'GB28181',
  };
}

describe('SourceTree channel capability propagation', () => {
  beforeEach(() => {
    jest.clearAllMocks();
    mockedGroupTree.mockResolvedValue([{ id: 'group-1', groupName: 'Group 1' }] as any);
    mockedListByGroup.mockResolvedValue([{ deviceIdentification: 'device-1' }] as any);
    mockedChannelPage.mockResolvedValue({ records: [gbChannel('group-channel')] } as any);
  });

  it('preserves talk capability and access protocol in group and region sources', async () => {
    const wrapper = shallowMount(SourceTree, {
      global: {
        stubs: {
          ASelect: true,
          AInput: true,
          AEmpty: true,
          ATree: true,
          ASpin: true,
          AButton: true,
        },
      },
    });
    await flushPromises();
    await wrapper.vm.$nextTick();
    await flushPromises();
    const vm = wrapper.vm as any;
    expect(mockedGroupTree).toHaveBeenCalledTimes(1);
    expect(mockedChannelPage).toHaveBeenCalledTimes(1);
    expect(mockedListByGroup).toHaveBeenCalledTimes(1);
    const groupList = Array.isArray(vm.filteredGroupList)
      ? vm.filteredGroupList
      : vm.filteredGroupList.value;
    const groupSource = groupList[0].children[0].sourceData;

    expect(groupSource).toMatchObject({
      sourceType: 'channel',
      talkCapability: true,
      accessProtocol: 'GB28181',
    });
    vm.handleSourceClick(groupSource);
    expect(wrapper.emitted('play-source')).toEqual([[groupSource]]);

    mockedChannelPage.mockResolvedValueOnce({ records: [gbChannel('region-channel')] } as any);
    const dataRef: Record<string, unknown> = { value: '440100', children: [] };
    await vm.onRegionLoadData({ dataRef });

    expect((dataRef.children as any[])[0].sourceData).toMatchObject({
      sourceType: 'channel',
      talkCapability: true,
      accessProtocol: 'GB28181',
    });
    wrapper.unmount();
  });
});
