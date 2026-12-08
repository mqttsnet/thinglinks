package com.mqttsnet.thinglinks.video.jt1078.codec;

import java.io.ByteArrayOutputStream;

/**
 * Description:
 * JT/T 1078 音视频类下行指令的消息体构造。
 *
 * <p>只负责按标准拼装字节，不涉及会话与下发——这样消息体的正确性可以脱离网络单独验证。
 * 各指令的字段顺序与宽度取自 JT/T 1078-2016 第 5 章。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-07
 */
public final class Jt1078AvCommands {

    /** 数据类型：音视频。 */
    public static final byte DATA_TYPE_AV = 0x00;

    /** 数据类型：视频。 */
    public static final byte DATA_TYPE_VIDEO = 0x01;

    /** 数据类型：双向对讲。 */
    public static final byte DATA_TYPE_TALK = 0x02;

    /** 数据类型：监听。 */
    public static final byte DATA_TYPE_LISTEN = 0x03;

    /** 码流类型：主码流。 */
    public static final byte STREAM_TYPE_MAIN = 0x00;

    /** 码流类型：子码流。 */
    public static final byte STREAM_TYPE_SUB = 0x01;

    /** 实时传输控制：关闭音视频传输。 */
    public static final byte CONTROL_CLOSE = 0x00;

    /** 实时传输控制：切换码流。 */
    public static final byte CONTROL_SWITCH_STREAM = 0x01;

    /** 实时传输控制：暂停发送。 */
    public static final byte CONTROL_PAUSE = 0x02;

    /** 实时传输控制：恢复发送。 */
    public static final byte CONTROL_RESUME = 0x03;

    /** 实时传输控制：关闭双向对讲。 */
    public static final byte CONTROL_CLOSE_TALK = 0x04;

    private Jt1078AvCommands() {
    }

    /**
     * 构造实时音视频传输请求 0x9101 的消息体。
     *
     * <p>标准同时要求 TCP 与 UDP 两个端口字段。平台只用 TCP 收流，
     * UDP 端口填与 TCP 相同的值——留 0 会被部分终端判为字段非法而拒绝执行。
     *
     * @param mediaIp    终端应连接的媒体入流 IP
     * @param mediaPort  媒体入流端口
     * @param channelNo  逻辑通道号
     * @param dataType   数据类型
     * @param streamType 码流类型
     * @return 消息体
     */
    public static byte[] liveRequest(String mediaIp, int mediaPort, int channelNo,
                                     byte dataType, byte streamType) {
        byte[] ip = mediaIp.getBytes(Jt808Message.CHARSET);
        ByteArrayOutputStream body = new ByteArrayOutputStream(ip.length + 8);
        body.write(ip.length);
        body.write(ip, 0, ip.length);
        writeWord(body, mediaPort);
        writeWord(body, mediaPort);
        body.write(channelNo & 0xff);
        body.write(dataType);
        body.write(streamType);
        return body.toByteArray();
    }

    /**
     * 构造音视频实时传输控制 0x9102 的消息体。
     *
     * @param channelNo       逻辑通道号
     * @param control         控制指令
     * @param closeType       关闭音视频类型，仅控制指令为关闭时有意义
     * @param switchStreamType 切换后的码流类型，仅控制指令为切换码流时有意义
     * @return 消息体
     */
    public static byte[] liveControl(int channelNo, byte control, byte closeType, byte switchStreamType) {
        return new byte[]{(byte) (channelNo & 0xff), control, closeType, switchStreamType};
    }

    /**
     * 构造远程录像回放请求 0x9201 的消息体。
     *
     * @param mediaIp     媒体入流 IP
     * @param mediaPort   媒体入流端口
     * @param channelNo   逻辑通道号
     * @param dataType    音视频类型
     * @param streamType  码流类型
     * @param storageType 存储器类型，0 表示主存储器与灾备存储器均可
     * @param playbackWay 回放方式，0 表示正常回放
     * @param speed       快进快退倍数，回放方式为正常时填 0
     * @param startTime   开始时间，格式 yyMMddHHmmss
     * @param endTime     结束时间，格式 yyMMddHHmmss
     * @return 消息体
     */
    public static byte[] playbackRequest(String mediaIp, int mediaPort, int channelNo,
                                         byte dataType, byte streamType, byte storageType,
                                         byte playbackWay, byte speed,
                                         String startTime, String endTime) {
        byte[] ip = mediaIp.getBytes(Jt808Message.CHARSET);
        ByteArrayOutputStream body = new ByteArrayOutputStream(ip.length + 24);
        body.write(ip.length);
        body.write(ip, 0, ip.length);
        writeWord(body, mediaPort);
        writeWord(body, mediaPort);
        body.write(channelNo & 0xff);
        body.write(dataType);
        body.write(streamType);
        body.write(storageType);
        body.write(playbackWay);
        body.write(speed);
        byte[] start = Jt808Codec.toBcd(startTime, 6);
        byte[] end = Jt808Codec.toBcd(endTime, 6);
        body.write(start, 0, start.length);
        body.write(end, 0, end.length);
        return body.toByteArray();
    }

    /**
     * 构造远程录像回放控制 0x9202 的消息体。
     *
     * @param channelNo   逻辑通道号
     * @param control     回放控制，0 开始 1 暂停 2 结束 3 快进 4 关键帧快退 5 拖动 6 关键帧播放
     * @param speed       快进快退倍数
     * @param dragTime    拖动位置，格式 yyMMddHHmmss；非拖动时传空串
     * @return 消息体
     */
    public static byte[] playbackControl(int channelNo, byte control, byte speed, String dragTime) {
        ByteArrayOutputStream body = new ByteArrayOutputStream(9);
        body.write(channelNo & 0xff);
        body.write(control);
        body.write(speed);
        byte[] drag = Jt808Codec.toBcd(dragTime == null ? "" : dragTime, 6);
        body.write(drag, 0, drag.length);
        return body.toByteArray();
    }

    /**
     * 构造查询资源列表 0x9205 的消息体。
     *
     * @param channelNo   逻辑通道号，0 表示全部通道
     * @param startTime   开始时间，格式 yyMMddHHmmss
     * @param endTime     结束时间，格式 yyMMddHHmmss
     * @param dataType    音视频资源类型
     * @param streamType  码流类型
     * @param storageType 存储器类型
     * @return 消息体
     */
    public static byte[] queryResourceList(int channelNo, String startTime, String endTime,
                                           byte dataType, byte streamType, byte storageType) {
        ByteArrayOutputStream body = new ByteArrayOutputStream(24);
        body.write(channelNo & 0xff);
        byte[] start = Jt808Codec.toBcd(startTime, 6);
        byte[] end = Jt808Codec.toBcd(endTime, 6);
        body.write(start, 0, start.length);
        body.write(end, 0, end.length);
        // 报警标志 BYTE[8]，全 0 表示不按报警类型过滤。
        body.write(new byte[8], 0, 8);
        body.write(dataType);
        body.write(streamType);
        body.write(storageType);
        return body.toByteArray();
    }

    /**
     * 文件上传指令（0x9206）。
     *
     * <p>JT/T 1078 的文件上传走 <b>FTP</b>：平台把 FTP 服务器的地址与凭据下发给终端，
     * 终端自己把文件传上去，平台再从 FTP 取。不是终端直接 POST 给平台。</p>
     *
     * <p>体里连着四段「长度 + 内容」（地址、用户名、密码、路径），长度都是单字节，
     * 所以每段最长 255。超了会被静默截断成另一个地址或另一份凭据——
     * 这里显式拒绝，不让它悄悄发出去。</p>
     *
     * @param ftpHost     FTP 服务器地址
     * @param ftpPort     FTP 端口
     * @param username    用户名
     * @param password    口令
     * @param uploadPath  上传路径
     * @param channelNo   逻辑通道号
     * @param startTime   开始时间 yyMMddHHmmss
     * @param endTime     结束时间 yyMMddHHmmss
     * @param alarmFlag   报警标志 8 字节，null 表示不按报警过滤
     * @param dataType    资源类型 0 音视频 1 音频 2 视频 3 视频或音视频
     * @param streamType  码流类型 0 主或子 1 主 2 子
     * @param storageType 存储位置 0 主或灾备 1 主 2 灾备
     * @param condition   任务执行条件位域：位0 WIFI、位1 有线、位2 移动网络
     * @return 消息体
     */
    public static byte[] fileUploadRequest(String ftpHost, int ftpPort, String username,
                                           String password, String uploadPath, int channelNo,
                                           String startTime, String endTime, byte[] alarmFlag,
                                           byte dataType, byte streamType, byte storageType,
                                           byte condition) {
        ByteArrayOutputStream body = new ByteArrayOutputStream(64);
        writeLengthPrefixed(body, ftpHost, "FTP服务器地址");
        writeWord(body, ftpPort);
        writeLengthPrefixed(body, username, "FTP用户名");
        writeLengthPrefixed(body, password, "FTP口令");
        writeLengthPrefixed(body, uploadPath, "上传路径");
        body.write(channelNo & 0xff);
        byte[] start = Jt808Codec.toBcd(startTime, 6);
        byte[] end = Jt808Codec.toBcd(endTime, 6);
        body.write(start, 0, start.length);
        body.write(end, 0, end.length);
        byte[] alarm = alarmFlag == null ? new byte[8] : alarmFlag;
        if (alarm.length != 8) {
            throw new IllegalArgumentException("报警标志必须是 8 字节，实际: " + alarm.length);
        }
        body.write(alarm, 0, 8);
        body.write(dataType);
        body.write(streamType);
        body.write(storageType);
        body.write(condition);
        return body.toByteArray();
    }

    /**
     * 文件上传控制（0x9207）。
     *
     * @param replySerialNo 要控制的那次上传指令的流水号
     * @param control       0 暂停 1 继续 2 取消
     * @return 消息体
     */
    public static byte[] fileUploadControl(int replySerialNo, byte control) {
        ByteArrayOutputStream body = new ByteArrayOutputStream(3);
        writeWord(body, replySerialNo);
        body.write(control);
        return body.toByteArray();
    }

    /**
     * 写一段「单字节长度 + GBK 内容」。
     *
     * @param out   输出
     * @param value 内容
     * @param name  字段名，用于越界提示
     */
    private static void writeLengthPrefixed(ByteArrayOutputStream out, String value, String name) {
        byte[] raw = (value == null ? "" : value).getBytes(Jt808Message.CHARSET);
        if (raw.length > 255) {
            throw new IllegalArgumentException(name + "超过 255 字节，实际: " + raw.length);
        }
        out.write(raw.length);
        out.write(raw, 0, raw.length);
    }

    private static void writeWord(ByteArrayOutputStream out, int value) {
        out.write((value >> 8) & 0xff);
        out.write(value & 0xff);
    }
}
