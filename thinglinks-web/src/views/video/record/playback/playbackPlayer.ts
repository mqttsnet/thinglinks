import type { PlaybackResultVO } from '/@/api/video/record/model/playbackModel';
import { PlayUrlResolutionError, resolvePlayUrl } from '/@/components/video/player/resolvePlayUrl';
import type { PageProtocol } from '/@/components/video/player/resolvePlayUrl';
import type {
  PlayerInstance,
  PlayerType,
  ResolvablePlayerType,
} from '/@/components/video/player/types';
import { VideoPlayerType } from '/@/enums/video/player';

export type PlaybackMode = 'device' | 'cloud';

const BASE_PLAYBACK_PLAYER_TYPES: ResolvablePlayerType[] = [
  VideoPlayerType.JESSIBUCA,
  VideoPlayerType.FLV,
  VideoPlayerType.HLS,
];

export function resolveDevicePlaybackUrl(
  result: PlaybackResultVO,
  playerType: ResolvablePlayerType,
  pageProtocol: PageProtocol,
): string {
  return resolvePlayUrl({
    playerType,
    pageProtocol,
    urls: result,
  });
}

export interface DevicePlaybackSelection {
  playerType: ResolvablePlayerType;
  url: string;
  recovered: boolean;
}

export function resolveDevicePlaybackSelection(
  result: PlaybackResultVO,
  currentPlayerType: ResolvablePlayerType,
  pageProtocol: PageProtocol,
): DevicePlaybackSelection {
  const candidates = [
    currentPlayerType,
    ...BASE_PLAYBACK_PLAYER_TYPES,
    VideoPlayerType.WEBRTC,
  ].filter(
    (playerType, index, values): playerType is ResolvablePlayerType =>
      values.indexOf(playerType) === index,
  );
  let firstResolutionError: PlayUrlResolutionError | null = null;

  for (const playerType of candidates) {
    try {
      return {
        playerType,
        url: resolveDevicePlaybackUrl(result, playerType, pageProtocol),
        recovered: playerType !== currentPlayerType,
      };
    } catch (error) {
      if (!(error instanceof PlayUrlResolutionError)) throw error;
      firstResolutionError ??= error;
    }
  }

  throw firstResolutionError ?? new PlayUrlResolutionError('MISSING_URL');
}

export function getPlaybackPlayerTypes(
  mode: PlaybackMode,
  result: PlaybackResultVO | null,
  pageProtocol: PageProtocol,
): PlayerType[] {
  if (mode !== 'device' || !result) return [...BASE_PLAYBACK_PLAYER_TYPES];

  const candidates: ResolvablePlayerType[] = [
    ...BASE_PLAYBACK_PLAYER_TYPES,
    VideoPlayerType.WEBRTC,
  ];
  return candidates.filter((playerType) => {
    try {
      resolveDevicePlaybackUrl(result, playerType, pageProtocol);
      return true;
    } catch (error) {
      if (!(error instanceof PlayUrlResolutionError)) throw error;
      return false;
    }
  });
}

export async function destroyPlaybackPlayer(
  player: Pick<PlayerInstance, 'destroy'> | null | undefined,
): Promise<void> {
  try {
    await Promise.resolve().then(() => player?.destroy?.());
  } catch {
    // Player teardown is best-effort and must never block backend-session cleanup.
  }
}

export function getPlaybackPlayerTypeForMode(
  nextMode: PlaybackMode,
  currentPlayerType: PlayerType,
): PlayerType {
  return nextMode === 'cloud' && currentPlayerType === VideoPlayerType.WEBRTC
    ? VideoPlayerType.JESSIBUCA
    : currentPlayerType;
}

export function toPlaybackSeekOffset(
  timelineSeconds: number,
  playbackStartSeconds: number,
): number {
  return Math.max(0, Math.floor(timelineSeconds - playbackStartSeconds));
}
