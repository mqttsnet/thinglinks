export default {
  title: 'Recording Playback',
  // Source type
  sourceType: 'Playback Type',
  deviceRecord: 'Device Recording',
  cloudRecord: 'Cloud Recording',
  deviceRecordUnsupported:
    'The access protocol of this device cannot read on-device recordings. Use cloud recording instead.',
  deviceRecordSegments: 'On-Device Recordings',
  deviceRecordEmpty: 'No recordings on the device for the selected date',
  deviceRecordListOnly:
    'This device can only list recordings; its access protocol cannot play them back from the device.',
  // Left panel
  selectDate: 'Select Date',
  selectChannel: 'Select Channel',
  searchChannel: 'Search channel name...',
  channelList: 'Channel List',
  recordSegments: 'Record Segments',
  noChannel: 'No available channels',
  noRecord: 'No recording data for this date',
  loadingChannels: 'Loading channels...',
  loadingRecords: 'Loading records...',
  // Player
  videoPlayback: 'Video Playback',
  playerType: 'Player Type',
  selectChannelFirst: 'Select a channel and date first',
  clickToPlay: 'Click a record segment to start playback',
  // Controls
  play: 'Play',
  pause: 'Pause',
  stop: 'Stop',
  seekForward: 'Forward 30s',
  seekBackward: 'Backward 30s',
  speed: 'Speed',
  speedNormal: 'Normal',
  screenshot: 'Screenshot',
  download: 'Download',
  fullscreen: 'Fullscreen',
  // Timeline
  timeline: 'Timeline',
  timelineZoomIn: 'Zoom In',
  timelineZoomOut: 'Zoom Out',
  // Speed options
  speed025: '0.25x',
  speed05: '0.5x',
  speed1: '1x',
  speed2: '2x',
  speed4: '4x',
  // Status
  playing: 'Playing',
  paused: 'Paused',
  stopped: 'Stopped',
  loading: 'Loading',
  buffering: 'Buffering...',
  // File info
  duration: 'Duration',
  fileSize: 'File Size',
  fileFormat: 'Format',
  startTime: 'Start Time',
  endTime: 'End Time',
  // Messages
  playbackStarted: 'Playback started',
  playbackStopped: 'Playback stopped',
  notUploaded: 'Not uploaded to object storage yet',
  playbackFailed: 'Playback failed',
  seekSuccess: 'Position changed',
  seekFailed: 'Seek failed',
  speedChanged: 'Speed changed to [speed]x',
  downloadStarted: 'Download started',
  screenshotSaved: 'Screenshot saved',
  noRecordData: 'No recording data found',
  queryDeviceRecord: 'Querying device recordings...',
  queryDeviceRecordFailed: 'Failed to query device recordings',
  // Keyboard shortcuts hint
  shortcutHint: 'Shortcuts: Space=Play/Pause ←→=Seek ↑↓=Speed',
  // Fast review (GB28181 DOWNLOAD session)
  deviceFetchSpeed: 'Fetch Speed',
  deviceFetchNormal: 'Normal Playback',
  deviceFetchFast: '{n}x Fast Review',
  deviceFastHint:
    'Fast review streams the whole clip from the device; pause, seek and speed change are unavailable',
  deviceFastNoTransport: 'Not available during fast review. Switch back to normal playback.',
};
