package com.mqttsnet.thinglinks.video.jt1078.codec;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Description:
 * JT/T 1078 音视频 RTP 数据包。
 *
 * <p>包结构见 JT/T 1078-2016 表 12。它不是标准 RTP：
 * 前面多了 4 字节固定帧头标识，SIM 卡号与逻辑通道号直接写在包头里，
 * 且<b>包头长度随数据类型变化</b>——这一点是解析这类包最容易出错的地方：
 *
 * <table border="1">
 *   <caption>不同数据类型的包头差异</caption>
 *   <tr><th>数据类型</th><th>时间戳</th><th>帧间隔字段</th><th>包头长度</th></tr>
 *   <tr><td>视频帧（I/P/B）</td><td>有，8 字节</td><td>有，4 字节</td><td>30 字节</td></tr>
 *   <tr><td>音频帧</td><td>有，8 字节</td><td>无</td><td>26 字节</td></tr>
 *   <tr><td>透传数据</td><td>无</td><td>无</td><td>18 字节</td></tr>
 * </table>
 *
 * <p>按固定长度解析会在音频包上错位，表现为「有视频没声音」或音频数据全是噪声。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-07
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Jt1078Packet {

    /** 帧头标识，固定为 ASCII "01cd"。 */
    public static final int FRAME_HEADER = 0x30316364;

    /** 数据类型：视频 I 帧。 */
    public static final int DATA_TYPE_VIDEO_I = 0b0000;

    /** 数据类型：视频 P 帧。 */
    public static final int DATA_TYPE_VIDEO_P = 0b0001;

    /** 数据类型：视频 B 帧。 */
    public static final int DATA_TYPE_VIDEO_B = 0b0010;

    /** 数据类型：音频帧。 */
    public static final int DATA_TYPE_AUDIO = 0b0011;

    /** 数据类型：透传数据。 */
    public static final int DATA_TYPE_PASSTHROUGH = 0b0100;

    /** 分包标记：原子包，不可分割。 */
    public static final int FRAGMENT_ATOMIC = 0b0000;

    /** 分包标记：分包的第一个包。 */
    public static final int FRAGMENT_FIRST = 0b0001;

    /** 分包标记：分包的最后一个包。 */
    public static final int FRAGMENT_LAST = 0b0010;

    /** 分包标记：分包的中间包。 */
    public static final int FRAGMENT_MIDDLE = 0b0011;

    /** 负载类型，取值见 JT/T 1078 表 13，H.264 为 98。 */
    private int payloadType;

    /** 包序号，按发送顺序自增。 */
    private int sequenceNo;

    /** 终端手机号（SIM 卡号）。 */
    private String simNumber;

    /** 逻辑通道号。 */
    private int channelNo;

    /** 数据类型。 */
    private int dataType;

    /** 分包处理标记。 */
    private int fragmentFlag;

    /** 时间戳（毫秒），透传数据无此字段时为 0。 */
    private long timestamp;

    /** 上一个关键帧间隔（毫秒），非视频帧为 0。 */
    private int lastIFrameInterval;

    /** 上一帧间隔（毫秒），非视频帧为 0。 */
    private int lastFrameInterval;

    /** 数据体。 */
    private byte[] payload;

    /**
     * 是否视频帧。
     *
     * @return 视频帧返回 true
     */
    public boolean isVideo() {
        return dataType == DATA_TYPE_VIDEO_I
                || dataType == DATA_TYPE_VIDEO_P
                || dataType == DATA_TYPE_VIDEO_B;
    }

    /**
     * 是否关键帧。
     *
     * @return I 帧返回 true
     */
    public boolean isKeyFrame() {
        return dataType == DATA_TYPE_VIDEO_I;
    }

    /**
     * 是否音频帧。
     *
     * @return 音频帧返回 true
     */
    public boolean isAudio() {
        return dataType == DATA_TYPE_AUDIO;
    }

    /**
     * 该包是否自身即为完整一帧。
     *
     * @return 原子包返回 true
     */
    public boolean isAtomic() {
        return fragmentFlag == FRAGMENT_ATOMIC;
    }

    /**
     * 该包是否为一帧的最后一个分片。
     *
     * @return 原子包或末包返回 true
     */
    public boolean isFrameEnd() {
        return fragmentFlag == FRAGMENT_ATOMIC || fragmentFlag == FRAGMENT_LAST;
    }
}
