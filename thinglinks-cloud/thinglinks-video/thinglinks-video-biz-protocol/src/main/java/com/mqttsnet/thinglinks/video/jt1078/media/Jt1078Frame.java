package com.mqttsnet.thinglinks.video.jt1078.media;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * Description:
 * 由若干 JT/T 1078 分包重组出的一个完整音视频帧。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-07
 */
@Getter
@AllArgsConstructor
public class Jt1078Frame {

    /** 终端手机号。 */
    private final String simNumber;

    /** 逻辑通道号。 */
    private final int channelNo;

    /** 数据类型，取值见 {@link com.mqttsnet.thinglinks.video.jt1078.codec.Jt1078Packet}。 */
    private final int dataType;

    /** 负载类型，标识编码格式。 */
    private final int payloadType;

    /** 帧时间戳（毫秒）。 */
    private final long timestamp;

    /** 完整帧数据。 */
    private final byte[] data;

    /**
     * 是否关键帧。
     *
     * @return I 帧返回 true
     */
    public boolean isKeyFrame() {
        return dataType == com.mqttsnet.thinglinks.video.jt1078.codec.Jt1078Packet.DATA_TYPE_VIDEO_I;
    }

    /**
     * 是否视频帧。
     *
     * @return 视频帧返回 true
     */
    public boolean isVideo() {
        int type = dataType;
        return type == com.mqttsnet.thinglinks.video.jt1078.codec.Jt1078Packet.DATA_TYPE_VIDEO_I
                || type == com.mqttsnet.thinglinks.video.jt1078.codec.Jt1078Packet.DATA_TYPE_VIDEO_P
                || type == com.mqttsnet.thinglinks.video.jt1078.codec.Jt1078Packet.DATA_TYPE_VIDEO_B;
    }
}
