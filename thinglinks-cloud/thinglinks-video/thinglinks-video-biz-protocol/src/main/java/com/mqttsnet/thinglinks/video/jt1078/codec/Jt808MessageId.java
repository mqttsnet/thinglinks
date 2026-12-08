package com.mqttsnet.thinglinks.video.jt1078.codec;

/**
 * Description:
 * JT/T 808 消息 ID 常量。
 *
 * <p>命名遵循标准原文：{@code TERMINAL_} 前缀为终端上行消息，
 * {@code PLATFORM_} 前缀为平台下行消息。取值均为标准规定的十六进制消息 ID。
 *
 * <p>本类只收录 JT/T 1078 视频接入链路实际用到的消息，
 * 不追求覆盖 JT/T 808 全集——用不到的消息 ID 留空比列全更利于维护。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-07
 */
public final class Jt808MessageId {

    private Jt808MessageId() {
    }

    // ------------------------------------------------------------------
    // 终端上行（JT/T 808）
    // ------------------------------------------------------------------

    /** 终端通用应答。 */
    public static final int TERMINAL_COMMON_REPLY = 0x0001;

    /** 终端心跳。消息体为空。 */
    public static final int TERMINAL_HEARTBEAT = 0x0002;

    /** 终端注销。消息体为空。 */
    public static final int TERMINAL_LOGOUT = 0x0003;

    /** 终端注册。 */
    public static final int TERMINAL_REGISTER = 0x0100;

    /** 终端鉴权。 */
    public static final int TERMINAL_AUTH = 0x0102;

    /** 位置信息汇报。 */
    public static final int TERMINAL_LOCATION_REPORT = 0x0200;

    // ------------------------------------------------------------------
    // 平台下行（JT/T 808）
    // ------------------------------------------------------------------

    /** 平台通用应答。 */
    public static final int PLATFORM_COMMON_REPLY = 0x8001;

    /** 终端注册应答。 */
    public static final int PLATFORM_REGISTER_REPLY = 0x8100;

    // ------------------------------------------------------------------
    // 音视频相关（JT/T 1078）
    // ------------------------------------------------------------------

    /** 终端上传音视频资源列表。 */
    public static final int TERMINAL_AV_RESOURCE_LIST = 0x1205;

    /** 平台下发实时音视频传输请求。 */
    public static final int PLATFORM_LIVE_REQUEST = 0x9101;

    /** 平台下发音视频实时传输控制。 */
    public static final int PLATFORM_LIVE_CONTROL = 0x9102;

    /** 平台查询资源列表。 */
    public static final int PLATFORM_QUERY_AV_RESOURCE = 0x9205;

    /** 摄像头立即拍摄命令。属于 JT/T 808 本体，非 1078 扩展。 */
    public static final int PLATFORM_CAPTURE = 0x8801;

    /** 平台下发远程录像回放请求。 */
    public static final int PLATFORM_PLAYBACK_REQUEST = 0x9201;

    /** 平台下发远程录像回放控制。 */
    public static final int PLATFORM_PLAYBACK_CONTROL = 0x9202;

    /** 云台旋转（0x9301）：逻辑通道号 + 方向 + 速度 */
    /** 文件上传指令：让终端把指定时段的音视频文件传到 FTP 服务器 */
    public static final int PLATFORM_FILE_UPLOAD = 0x9206;
    /** 文件上传控制：暂停 / 继续 / 取消一次上传任务 */
    public static final int PLATFORM_FILE_UPLOAD_CONTROL = 0x9207;
    /** 文件上传完成通知（终端上行） */
    public static final int TERMINAL_FILE_UPLOAD_COMPLETE = 0x1206;
    public static final int PLATFORM_PTZ_ROTATE = 0x9301;

    /** 云台调整焦距（0x9302）：逻辑通道号 + 调整方式 */
    public static final int PLATFORM_PTZ_FOCUS = 0x9302;

    /** 云台调整光圈（0x9303）：逻辑通道号 + 调整方式 */
    public static final int PLATFORM_PTZ_IRIS = 0x9303;

    /** 云台雨刷控制（0x9304）：逻辑通道号 + 开关 */
    public static final int PLATFORM_PTZ_WIPER = 0x9304;

    /** 红外补光控制（0x9305）：逻辑通道号 + 开关 */
    public static final int PLATFORM_PTZ_INFRARED = 0x9305;

    /** 云台变倍控制（0x9306）：逻辑通道号 + 调整方式 */
    public static final int PLATFORM_PTZ_ZOOM = 0x9306;
}
