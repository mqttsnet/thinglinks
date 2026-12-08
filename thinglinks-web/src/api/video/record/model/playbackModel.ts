import type { StreamURL } from '/@/api/video/stream/model/playModel';

export interface PlaybackStartParams {
  deviceIdentification: string;
  channelIdentification: string;
  startTime: string;
  endTime: string;
}

export interface PlaybackResultVO {
  deviceIdentification: string;
  channelIdentification: string;
  app: string;
  stream: string;
  mediaServerIp: string;
  startTime: string;
  endTime: string;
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

export interface RecordQueryParams {
  deviceIdentification: string;
  channelIdentification: string;
  startTime: string;
  endTime: string;
  type?: string;
}

/**
 * 设备端录像时段。与平台侧录像文件不同，这是设备自己存的录像，平台只做检索展示。
 */
export interface DeviceRecordResultVO {
  deviceIdentification: string;
  channelIdentification: string;
  startTime: string;
  endTime: string;
  name?: string;
  recordIdentification?: string;
}

export interface RecordSegment {
  startTime: string;
  endTime: string;
  name?: string;
  fileSize?: number;
  duration?: number;
}
