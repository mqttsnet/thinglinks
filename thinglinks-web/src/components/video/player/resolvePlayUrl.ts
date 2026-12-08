import type { PlayerUrlSet, PlayUrlValue, ResolvablePlayerType } from './types';

export type PageProtocol = 'http:' | 'https:';
export type PlayUrlField = keyof PlayerUrlSet;
export type PlayUrlResolutionErrorCode =
  | 'MISSING_URL'
  | 'INVALID_URL'
  | 'INVALID_SCHEME'
  | 'UNSUPPORTED_PLAYER_TYPE'
  | 'UNSUPPORTED_PAGE_PROTOCOL';

export class PlayUrlResolutionError extends Error {
  readonly code: PlayUrlResolutionErrorCode;
  readonly field?: PlayUrlField;

  constructor(code: PlayUrlResolutionErrorCode, field?: PlayUrlField) {
    super(field ? `Cannot resolve a valid ${field} playback URL` : 'Unsupported page protocol');
    this.name = 'PlayUrlResolutionError';
    this.code = code;
    this.field = field;
  }
}

interface UrlRule {
  field: PlayUrlField;
  scheme: 'http' | 'https' | 'ws' | 'wss';
}

const SECURE_RULES: Record<ResolvablePlayerType, UrlRule> = {
  webrtc: { field: 'rtcs', scheme: 'https' },
  jessibuca: { field: 'wssFlv', scheme: 'wss' },
  flv: { field: 'httpsFlv', scheme: 'https' },
  hls: { field: 'httpsHls', scheme: 'https' },
};

const PLAIN_RULES: Record<ResolvablePlayerType, UrlRule> = {
  webrtc: { field: 'rtc', scheme: 'http' },
  jessibuca: { field: 'wsFlv', scheme: 'ws' },
  flv: { field: 'flv', scheme: 'http' },
  hls: { field: 'hls', scheme: 'http' },
};

function unwrapUrl(value: PlayUrlValue): string | undefined {
  if (typeof value === 'string') return value.trim() ? value : undefined;
  const nested = value?.url;
  return typeof nested === 'string' && nested.trim() ? nested : undefined;
}

export interface ResolvePlayUrlOptions {
  playerType: ResolvablePlayerType;
  pageProtocol: PageProtocol;
  urls: PlayerUrlSet;
}

/**
 * Selects one backend-provided URL without fallbacks or rewriting.
 * The caller can map the typed error code to translated UI copy.
 */
export function resolvePlayUrl(options: ResolvePlayUrlOptions): string {
  const { pageProtocol, playerType, urls } = options;
  const rules =
    pageProtocol === 'https:' ? SECURE_RULES : pageProtocol === 'http:' ? PLAIN_RULES : undefined;
  if (!rules) throw new PlayUrlResolutionError('UNSUPPORTED_PAGE_PROTOCOL');

  const rule = rules[playerType];
  if (!rule) throw new PlayUrlResolutionError('UNSUPPORTED_PLAYER_TYPE');
  const value = unwrapUrl(urls[rule.field]);
  if (!value) throw new PlayUrlResolutionError('MISSING_URL', rule.field);

  if (!/^[a-z][a-z\d+.-]*:\/\//i.test(value)) {
    throw new PlayUrlResolutionError('INVALID_URL', rule.field);
  }

  let parsed: URL;
  try {
    parsed = new URL(value);
  } catch {
    throw new PlayUrlResolutionError('INVALID_URL', rule.field);
  }
  if (!parsed.host) {
    throw new PlayUrlResolutionError('INVALID_URL', rule.field);
  }
  if (parsed.protocol.toLowerCase() !== `${rule.scheme}:`) {
    throw new PlayUrlResolutionError('INVALID_SCHEME', rule.field);
  }
  return value;
}
