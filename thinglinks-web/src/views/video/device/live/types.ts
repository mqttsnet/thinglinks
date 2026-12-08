import { resolvePlayUrl } from '/@/components/video/player/resolvePlayUrl';
import type { PageProtocol } from '/@/components/video/player/resolvePlayUrl';
import type { TalkDisabledReason } from './hooks/useTalk';

/** Stream source types for drag-and-drop */
export type SourceType = 'channel' | 'proxy' | 'push';

export interface StreamSource {
  sourceType: SourceType;
  /** For channel: device + channel identification */
  deviceIdentification?: string;
  channelIdentification?: string;
  channelName?: string;
  hasAudio?: boolean;
  ptzCapability?: boolean;
  /** Channel capability synchronized from the GB28181 catalog; other protocols have no such source. */
  talkCapability?: boolean;
  /** Owning device protocol; decides which talk preconditions apply. */
  accessProtocol?: string;
  /** For proxy */
  proxyId?: string;
  proxyName?: string;
  /** For push */
  pushId?: string;
  /** Common */
  streamIdentification?: string;
  appId?: string;
  id?: string;
}

export type CellStatus = 'empty' | 'loading' | 'playing' | 'reconnecting' | 'error';

export interface GridCell {
  index: number;
  /** Monotonic token used to fence late async stream-start responses. */
  loadGeneration: number;
  /** Distinguishes player instances even when two loads resolve to the same URL/type. */
  playerToken: string;
  /** Non-zero while an exact transition cleanup is still in progress. */
  transitionToken: number;
  source: StreamSource | null;
  playUrl: string;
  status: CellStatus;
  errorMsg: string;
  /** Raw stream info for URL panel */
  streamInfo: any;
  /** True only after the player reports decoded/playing media. */
  mediaReady: boolean;
  /**
   * 连续自动重连的次数。播放器报错后先自动重连若干次，用尽才落到需要手动重试的
   * error 状态；一旦重新播出画面即清零，避免长时间运行后被历史故障拖成"再也不自动恢复"。
   */
  autoRetryCount: number;
}

export type LayoutType = 1 | 4 | 9 | 16 | '3-1' | '4-1';

export interface RegionTreeNode {
  key: string;
  title: string;
  value: string;
  children?: RegionTreeNode[];
  isLeaf?: boolean;
  /** For lazy-loaded channels under region */
  sourceType?: SourceType;
  sourceData?: StreamSource;
  icon?: string;
}

/** 国标的接入协议取值；对讲的前置条件按协议分支，只有它需要通道能力位与在播画面。 */
export const GB28181_PROTOCOL = 'GB28181';

/**
 * 判定对讲按钮该不该点，以及不能点时给什么理由。
 *
 * <p>前置条件按协议分开：国标的对讲复用在播那一路的媒体会话，所以既要目录同步上报的
 * 通道能力位，也要画面真的在放；车载终端这类协议是平台按指令单独建一路音频链路，
 * 既没有「按通道上报的对讲能力」这个信息源，也不需要先起预览——拿国标的前提去卡它，
 * 功能做好了用户也点不到。
 *
 * @param deviceTalkSupported 设备能力位（/videoDevice/capability 的 broadcast）。
 *        还没查到或查询失败都传 null，按不支持处理：这个开关只影响入口可见性，宁缺勿滥。
 */
export function getTalkDisabledReason(
  source: StreamSource | null,
  status: CellStatus,
  mediaReady: boolean,
  transitioning = false,
  deviceTalkSupported: boolean | null = null,
): TalkDisabledReason | null {
  if (source?.sourceType !== 'channel') return 'unsupported-channel';
  if (source.accessProtocol === GB28181_PROTOCOL) {
    if (source.talkCapability !== true) return 'unsupported-channel';
    if (transitioning) return 'preview-not-playing';
    if (status !== 'playing') return 'preview-not-playing';
    if (!mediaReady) return 'media-not-ready';
    return null;
  }
  if (deviceTalkSupported !== true) return 'protocol-no-talk';
  return null;
}

/**
 * WebRTC is a global player mode on this page, so every occupied cell must be
 * an exact device channel with the endpoint required by the current page
 * security context (rtc on HTTP, rtcs on HTTPS).
 */
export function canUseGlobalWebRtc(cells: GridCell[], pageProtocol: PageProtocol): boolean {
  const occupied = cells.filter((cell) => cell.source);
  if (!occupied.length) return false;
  return occupied.every((cell) => {
    if (cell.source?.sourceType !== 'channel' || !cell.streamInfo) return false;
    try {
      resolvePlayUrl({
        playerType: 'webrtc',
        pageProtocol,
        urls: cell.streamInfo,
      });
      return true;
    } catch (_error) {
      return false;
    }
  });
}
