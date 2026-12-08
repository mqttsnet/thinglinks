package com.mqttsnet.thinglinks.video.enumeration.gb28181;

/**
 * 语音广播状态
 *
 * @author mqttsnet
 */
public enum AudioBroadcastCatchStatusEnum {

    /**
     * 发送语音广播消息等待对方回复语音广播
     */
    Ready,
    /**
     * 收到回复等待invite消息
     */
    WaiteInvite,
    /**
     * 收到invite消息
     */
    Ok,
    /**
     * 双屏障已合成，唯一调用方已取得 RTP 启动资格，但媒体调用尚未确认成功
     */
    Starting,
    /**
     * 正常结束，终态记录按短 TTL 保留
     */
    Ended,
    /**
     * 启动或会话处理失败，终态记录按短 TTL 保留
     */
    Failed,
}
