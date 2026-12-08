import { mount } from '@vue/test-utils';
import VideoCell from '/@/views/video/device/live/components/VideoCell.vue';

jest.mock('/@/components/video/player', () => {
  const { defineComponent, onBeforeUnmount } = jest.requireActual('vue');
  return {
    VideoPlayer: defineComponent({
      name: 'VideoPlayer',
      emits: ['ready', 'playing', 'mediaReady', 'mediaUnavailable', 'playerChange', 'error'],
      setup(_props: unknown, { emit }: { emit: (event: string) => void }) {
        onBeforeUnmount(() => emit('mediaUnavailable'));
      },
      template: '<div data-testid="player-stub" />',
    }),
  };
});

jest.mock('/@/components/Icon', () => ({
  Icon: { template: '<span aria-hidden="true" />' },
}));

jest.mock('/@/hooks/web/useI18n', () => ({
  useI18n: () => ({ t: (key: string) => key }),
}));

function mountCell() {
  return mount(VideoCell, {
    props: {
      cellIndex: 0,
      source: {
        sourceType: 'channel',
        channelIdentification: 'channel-1',
        accessProtocol: 'GB28181',
      },
      playUrl: 'https://media.example.invalid/live.flv',
      playerType: 'flv',
      playerToken: 'load-A',
      status: 'playing',
    },
    global: {
      stubs: {
        ATooltip: { template: '<span><slot /></span>' },
        AButton: { template: '<button><slot /></button>' },
        ASpin: { template: '<span />' },
      },
    },
  });
}

describe('VideoCell media lifecycle bridge', () => {
  it('does not treat player construction ready as media readiness', async () => {
    const wrapper = mountCell();
    wrapper.getComponent({ name: 'VideoPlayer' }).vm.$emit('ready');
    await wrapper.vm.$nextTick();

    expect(wrapper.emitted('media-ready')).toBeUndefined();
  });

  it('forwards only real playing/readiness events with the exact source identity', async () => {
    const wrapper = mountCell();
    const player = wrapper.getComponent({ name: 'VideoPlayer' });

    player.vm.$emit('playing');
    player.vm.$emit('mediaReady');
    await wrapper.vm.$nextTick();

    const identity = {
      playUrl: 'https://media.example.invalid/live.flv',
      playerType: 'flv',
      playerToken: 'load-A',
    };
    expect(wrapper.emitted('playing')).toEqual([[identity]]);
    expect(wrapper.emitted('media-ready')).toEqual([[identity]]);
  });

  it('forwards unavailable, player change, and error signals so the parent can clear readiness', async () => {
    const wrapper = mountCell();
    const player = wrapper.getComponent({ name: 'VideoPlayer' });
    const failure = new Error('decoder failed');
    const warn = jest.spyOn(console, 'warn').mockImplementation(() => undefined);

    try {
      player.vm.$emit('mediaUnavailable');
      player.vm.$emit('playerChange', 'hls');
      player.vm.$emit('error', failure);
      await wrapper.vm.$nextTick();

      expect(wrapper.emitted('media-unavailable')).toEqual([
        [
          {
            playUrl: 'https://media.example.invalid/live.flv',
            playerType: 'flv',
            playerToken: 'load-A',
          },
        ],
      ]);
      expect(wrapper.emitted('player-change')).toHaveLength(1);
      expect(wrapper.emitted('error')).toEqual([
        [
          {
            error: failure,
            playUrl: 'https://media.example.invalid/live.flv',
            playerType: 'flv',
            playerToken: 'load-A',
          },
        ],
      ]);
    } finally {
      warn.mockRestore();
    }
  });

  it('keeps the old identity when a replaced player emits during unmount', async () => {
    const wrapper = mountCell();

    await wrapper.setProps({
      playerToken: 'load-B',
    });

    expect(wrapper.emitted('media-unavailable')).toEqual([
      [
        {
          playUrl: 'https://media.example.invalid/live.flv',
          playerType: 'flv',
          playerToken: 'load-A',
        },
      ],
    ]);
  });
});
