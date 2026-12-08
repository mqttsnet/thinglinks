import { mount } from '@vue/test-utils';
import ControlPanel from '/@/views/video/device/live/components/ControlPanel.vue';
import type { StreamSource } from '/@/views/video/device/live/types';

jest.mock('/@/components/Icon', () => ({
  Icon: { template: '<span aria-hidden="true" />' },
}));

jest.mock('/@/hooks/web/useI18n', () => ({
  useI18n: () => ({ t: (key: string) => key }),
  // 真实模块同时导出具名的 t，router/routes/basic.ts 在模块作用域直接调它
  t: (key: string) => key,
}));

jest.mock('/@/hooks/web/useMessage', () => ({
  useMessage: () => ({ createMessage: { info: jest.fn() } }),
}));

jest.mock('/@/api/video/device/ptz', () => ({ ptzControl: jest.fn() }));

const stubs = {
  AButton: { template: '<button><slot name="icon" /><slot /></button>' },
  ARadioGroup: { template: '<div><slot /></div>' },
  ARadioButton: { template: '<button><slot /></button>' },
  ASlider: { template: '<input type="range" />' },
  ASelect: {
    props: ['value', 'options', 'disabled'],
    emits: ['change'],
    template: [
      '<select data-testid="microphone-select" :value="value" :disabled="disabled"',
      ' @change="$emit(\'change\', $event.target.value)">',
      '<option v-for="item in options" :key="item.value" :value="item.value">',
      '{{ item.label }}</option></select>',
    ].join(''),
  },
  ATypographyParagraph: { template: '<p />' },
};

function mountPanel(overrides: Record<string, unknown> = {}) {
  return mount(ControlPanel, {
    props: {
      activeSource: {
        sourceType: 'channel',
        deviceIdentification: 'device-1',
        channelIdentification: 'channel-1',
        channelName: 'Front door',
        talkCapability: true,
        accessProtocol: 'GB28181',
      },
      playerType: 'jessibuca',
      cellStatus: 'playing',
      mediaReady: true,
      talkState: 'idle',
      talkElapsed: 0,
      talkDisabledReason: null,
      talkError: null,
      audioInputs: [],
      selectedAudioInputId: '',
      ...overrides,
    },
    global: { stubs },
  });
}

describe('live talk push-to-talk control', () => {
  it('uses pointer capture and releases exactly once on pointer up, cancel, or lost capture', async () => {
    const wrapper = mountPanel();
    const button = wrapper.get<HTMLButtonElement>('[data-testid="talk-ptt"]');
    const setPointerCapture = jest.fn();
    Object.defineProperty(button.element, 'setPointerCapture', {
      configurable: true,
      value: setPointerCapture,
    });

    await button.trigger('pointerdown', { pointerId: 7, button: 0 });
    await button.trigger('pointerdown', { pointerId: 7, button: 0 });
    expect(setPointerCapture).toHaveBeenCalledWith(7);
    expect(wrapper.emitted('talk-start')).toHaveLength(1);

    await button.trigger('pointerup', { pointerId: 7 });
    await button.trigger('lostpointercapture', { pointerId: 7 });
    expect(wrapper.emitted('talk-stop')).toHaveLength(1);

    await button.trigger('pointerdown', { pointerId: 8, button: 0 });
    await button.trigger('pointercancel', { pointerId: 8 });
    expect(wrapper.emitted('talk-start')).toHaveLength(2);
    expect(wrapper.emitted('talk-stop')).toHaveLength(2);
  });

  it('starts on Space or Enter and always releases on keyboard keyup', async () => {
    const wrapper = mountPanel();
    const button = wrapper.get('[data-testid="talk-ptt"]');

    await button.trigger('keydown', { key: ' ', repeat: false });
    await button.trigger('keydown', { key: ' ', repeat: true });
    await button.trigger('keyup', { key: ' ' });
    await button.trigger('keydown', { key: 'Enter', repeat: false });
    await button.trigger('keyup', { key: 'Enter' });

    expect(wrapper.emitted('talk-start')).toHaveLength(2);
    expect(wrapper.emitted('talk-stop')).toHaveLength(2);
  });

  it('releases a held talk on window blur and when the document becomes hidden', async () => {
    const wrapper = mountPanel();
    const button = wrapper.get('[data-testid="talk-ptt"]');

    await button.trigger('keydown', { key: 'Enter', repeat: false });
    window.dispatchEvent(new Event('blur'));
    await wrapper.vm.$nextTick();
    expect(wrapper.emitted('talk-stop')).toHaveLength(1);

    await button.trigger('keydown', { key: 'Enter', repeat: false });
    Object.defineProperty(document, 'visibilityState', {
      configurable: true,
      value: 'hidden',
    });
    document.dispatchEvent(new Event('visibilitychange'));
    await wrapper.vm.$nextTick();
    expect(wrapper.emitted('talk-stop')).toHaveLength(2);
    wrapper.unmount();
    Object.defineProperty(document, 'visibilityState', {
      configurable: true,
      value: 'visible',
    });
  });

  it('renders an accessible disabled reason and never starts while disabled', async () => {
    const wrapper = mountPanel({ talkDisabledReason: 'media-not-ready' });
    const button = wrapper.get<HTMLButtonElement>('[data-testid="talk-ptt"]');

    expect(button.attributes('disabled')).toBeDefined();
    expect(button.attributes('aria-describedby')).toBe('talk-disabled-reason');
    expect(wrapper.get('#talk-disabled-reason').text()).toBe(
      'video.device.live.talk.disabled.mediaNotReady',
    );
    await button.trigger('pointerdown', { pointerId: 1, button: 0 });
    expect(wrapper.emitted('talk-start')).toBeUndefined();
  });

  it('renders the hook microphone list and emits an exact device selection', async () => {
    const wrapper = mountPanel({
      audioInputs: [
        { deviceId: 'mic-1', groupId: 'group-1', label: 'Desk microphone' },
        { deviceId: 'mic-2', groupId: 'group-2', label: '' },
      ],
      selectedAudioInputId: 'mic-1',
    });

    const select = wrapper.get('[data-testid="microphone-select"]');
    expect(select.text()).toContain('Desk microphone');
    expect(select.text()).toContain('video.device.live.talk.microphoneFallback 2');
    await select.setValue('mic-2');
    expect(wrapper.emitted('select-audio-input')).toEqual([['mic-2']]);
  });

  it('releases a held talk when media, source identity, or player changes', async () => {
    const wrapper = mountPanel();
    const button = wrapper.get('[data-testid="talk-ptt"]');

    await button.trigger('keydown', { key: 'Enter', repeat: false });
    await wrapper.setProps({ mediaReady: false, talkDisabledReason: 'media-not-ready' });
    expect(wrapper.emitted('talk-stop')).toHaveLength(1);

    await wrapper.setProps({ mediaReady: true, talkDisabledReason: null });
    await button.trigger('keydown', { key: 'Enter', repeat: false });
    await wrapper.setProps({
      activeSource: {
        ...(wrapper.props('activeSource') as StreamSource),
        channelIdentification: 'channel-2',
      },
    });
    expect(wrapper.emitted('talk-stop')).toHaveLength(2);

    await button.trigger('keydown', { key: 'Enter', repeat: false });
    await wrapper.setProps({ playerType: 'flv' });
    expect(wrapper.emitted('talk-stop')).toHaveLength(3);
  });

  it('releases pointer capture when readiness invalidates a held pointer talk', async () => {
    const wrapper = mountPanel();
    const button = wrapper.get<HTMLButtonElement>('[data-testid="talk-ptt"]');
    const releasePointerCapture = jest.fn();
    Object.defineProperty(button.element, 'setPointerCapture', {
      configurable: true,
      value: jest.fn(),
    });
    Object.defineProperty(button.element, 'hasPointerCapture', {
      configurable: true,
      value: () => true,
    });
    Object.defineProperty(button.element, 'releasePointerCapture', {
      configurable: true,
      value: releasePointerCapture,
    });

    await button.trigger('pointerdown', { pointerId: 11, button: 0 });
    await wrapper.setProps({ mediaReady: false, talkDisabledReason: 'media-not-ready' });

    expect(releasePointerCapture).toHaveBeenCalledWith(11);
    expect(wrapper.emitted('talk-stop')).toHaveLength(1);
  });

  it('marks the button busy and locks microphone changes while requesting', () => {
    const wrapper = mountPanel({
      talkState: 'requesting',
      audioInputs: [{ deviceId: 'mic-1', groupId: 'group-1', label: 'Desk microphone' }],
      selectedAudioInputId: 'mic-1',
    });

    expect(wrapper.get('[data-testid="talk-ptt"]').attributes('aria-busy')).toBe('true');
    expect(wrapper.get('[data-testid="microphone-select"]').attributes('disabled')).toBeDefined();
  });

  it.each(['failed', 'noAnswer'] as const)(
    'keeps microphone selection usable in the %s terminal state',
    async (talkState) => {
      const wrapper = mountPanel({
        talkState,
        audioInputs: [{ deviceId: 'mic-1', groupId: 'group-1', label: 'Desk microphone' }],
        selectedAudioInputId: 'mic-1',
      });

      const select = wrapper.get('[data-testid="microphone-select"]');
      expect(select.attributes('disabled')).toBeUndefined();
      await select.setValue('mic-1');
      expect(wrapper.emitted('select-audio-input')).toEqual([['mic-1']]);
    },
  );
});
