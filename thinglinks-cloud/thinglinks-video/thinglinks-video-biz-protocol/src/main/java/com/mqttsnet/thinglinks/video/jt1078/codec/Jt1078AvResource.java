package com.mqttsnet.thinglinks.video.jt1078.codec;

import java.time.LocalDateTime;

/**
 * Description:
 * 终端上传的一条音视频资源（0x1205 里的一个资源项，定长 28 字节）。
 *
 * @param channelNo     逻辑通道号
 * @param startTime     资源起始时间
 * @param endTime       资源结束时间
 * @param alarmFlag     报警标志位域，原样透传
 * @param dataType      音视频资源类型：0 音视频、1 音频、2 视频、3 视频或音视频
 * @param streamType    码流类型：0 所有、1 主码流、2 子码流
 * @param storageType   存储器类型：0 所有、1 主存储器、2 灾备存储器
 * @param fileSizeBytes 文件大小，字节
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-11
 */
public record Jt1078AvResource(int channelNo,
                               LocalDateTime startTime,
                               LocalDateTime endTime,
                               long alarmFlag,
                               int dataType,
                               int streamType,
                               int storageType,
                               long fileSizeBytes) {

    /** 一个资源项在报文里的固定长度。 */
    public static final int ITEM_LENGTH = 28;
}
