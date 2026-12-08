export type BroadcastWireStatus =
  | 'Ready'
  | 'WaiteInvite'
  | 'WaitingInvite'
  | 'Starting'
  | 'Ok'
  | 'Ended'
  | 'Failed';

export interface BroadcastStartParams {
  deviceIdentification: string;
  channelIdentification: string;
}

export interface BroadcastStopParams extends BroadcastStartParams {
  sessionId: string;
}

export interface BroadcastStartResult {
  sessionId: string;
  mediaIdentification: string;
  publishUrl: string;
  app: 'talk' | string;
  stream: string;
  tokenExpiresAt: string;
  waitInviteTimeoutSeconds: number;
}

export interface BroadcastStatusResult {
  sessionId: string;
  status: BroadcastWireStatus;
  publishReady: boolean;
  deviceReady: boolean;
  elapsedSeconds: number;
  errorCode?: string | null;
  errorMsg?: string | null;
}

export interface BroadcastEnvelope<T> {
  code: number | string;
  data: T;
  msg?: string;
  errorMsg?: string;
  timestamp?: number;
}
