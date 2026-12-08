export type PlayerType = 'jessibuca' | 'flv' | 'hls' | 'webrtc' | 'native';

export type ResolvablePlayerType = Exclude<PlayerType, 'native'>;

export type PlayUrlValue = string | { url?: string | null } | null | undefined;

export interface PlayerUrlSet {
  rtc?: PlayUrlValue;
  rtcs?: PlayUrlValue;
  flv?: PlayUrlValue;
  httpsFlv?: PlayUrlValue;
  wsFlv?: PlayUrlValue;
  wssFlv?: PlayUrlValue;
  hls?: PlayUrlValue;
  httpsHls?: PlayUrlValue;
}

export interface PlayerProps {
  url: string;
  playerType?: PlayerType;
  autoplay?: boolean;
  muted?: boolean;
  controls?: boolean;
  width?: string | number;
  height?: string | number;
}

export interface PlayerInstance {
  play: (url?: string) => void | Promise<void>;
  pause: () => void;
  destroy: () => void;
  setVolume: (volume: number) => void;
  fullscreen: () => void;
  screenshot: (filename?: string) => void;
}
