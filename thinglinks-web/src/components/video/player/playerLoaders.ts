type FlvLibrary = typeof import('flv.js').default;
type HlsLibrary = typeof import('hls.js').default;

let flvLibraryPromise: Promise<FlvLibrary> | null = null;
let hlsLibraryPromise: Promise<HlsLibrary> | null = null;

export function loadFlvLibrary(): Promise<FlvLibrary> {
  if (!flvLibraryPromise) {
    flvLibraryPromise = import('flv.js')
      .then((module) => ((module as any).default || module) as FlvLibrary)
      .catch((error) => {
        flvLibraryPromise = null;
        throw error;
      });
  }
  return flvLibraryPromise;
}

export function loadHlsLibrary(): Promise<HlsLibrary> {
  if (!hlsLibraryPromise) {
    hlsLibraryPromise = import('hls.js')
      .then((module) => module.default)
      .catch((error) => {
        hlsLibraryPromise = null;
        throw error;
      });
  }
  return hlsLibraryPromise;
}
