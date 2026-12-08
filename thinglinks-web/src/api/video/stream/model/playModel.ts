export interface PlayStartParams {
  deviceIdentification: string;
  channelIdentification: string;
}

export interface StreamURL {
  protocol: string;
  host: string;
  port: number;
  file: string;
  url: string;
}

export interface PlayResultVO {
  deviceIdentification: string;
  channelIdentification: string;
  app: string;
  stream: string;
  mediaServerIp: string;
  flv?: StreamURL | null;
  httpsFlv?: StreamURL | null;
  wsFlv?: StreamURL | null;
  wssFlv?: StreamURL | null;
  hls?: StreamURL | null;
  httpsHls?: StreamURL | null;
  rtmp?: StreamURL | null;
  rtsp?: StreamURL | null;
  fmp4?: StreamURL | null;
  ts?: StreamURL | null;
  rtc?: StreamURL | null;
  rtcs?: StreamURL | null;
  callId: string;
}
