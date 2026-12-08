import type { PlaybackResultVO } from '/@/api/video/record/model/playbackModel';

/**
 * 倍速回看启动参数。
 *
 * <p>对应 GB/T 28181 的「历史视频回放-下载」会话（{@code InviteSessionTypeEnum.DOWNLOAD}）：
 * 设备按 N 倍速把整段录像推给流媒体，平台拿到的是一条流，不是文件。
 * 与「标准回放 + 调速」是两种会话：后者用 SIP INFO 在播放中改速率，
 * 前者在起播时就要求设备按倍速整段推送，用于快速过一遍录像。</p>
 *
 * <p>时间为 ISO-8601 字符串，与回放一致：后端 {@code DownloadSaveVO} 的
 * startTime / endTime 是 LocalDateTime，由 Jackson 按平台统一格式解析。</p>
 */
export interface DownloadStartParams {
  deviceIdentification: string;
  channelIdentification: string;
  startTime: string;
  endTime: string;
  /** 倍速，后端缺省 4 倍速 */
  downloadSpeed?: number;
}

/**
 * 返回体与回放同构：后端 DownloadController.download 返回的就是 PlaybackResultVO，
 * 直接复用，不另立一份会漂移的副本。
 */
export type DownloadResultVO = PlaybackResultVO;
