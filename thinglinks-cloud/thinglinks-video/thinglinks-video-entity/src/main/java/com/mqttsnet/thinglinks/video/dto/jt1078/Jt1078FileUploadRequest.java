package com.mqttsnet.thinglinks.video.dto.jt1078;

import lombok.Builder;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * JT/T 1078 文件上传指令（0x9206）的参数。
 *
 * <p>字段多且顺序敏感，用对象承载而不是排一长串入参——
 * 十三个位置参数里把「码流类型」和「存储位置」填反了不会有任何报错，
 * 只是终端传回来的是另一份文件。</p>
 *
 * @author mqttsnet
 */
@Data
@Builder
public class Jt1078FileUploadRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** FTP 服务器地址。JT/T 1078 的文件上传走 FTP，不是终端直接推给平台 */
    private String ftpHost;
    /** FTP 端口 */
    private Integer ftpPort;
    /** FTP 用户名 */
    private String username;
    /** FTP 口令 */
    private String password;
    /** 上传路径 */
    private String uploadPath;
    /** 逻辑通道号 */
    private Integer channelNo;
    /** 开始时间 yyMMddHHmmss */
    private String startTime;
    /** 结束时间 yyMMddHHmmss */
    private String endTime;
    /** 报警标志 8 字节，留空表示不按报警过滤 */
    private byte[] alarmFlag;
    /** 资源类型 0 音视频 1 音频 2 视频 3 视频或音视频 */
    private Byte dataType;
    /** 码流类型 0 主或子 1 主 2 子 */
    private Byte streamType;
    /** 存储位置 0 主或灾备 1 主 2 灾备 */
    private Byte storageType;
    /** 任务执行条件位域：位0 WIFI、位1 有线、位2 移动网络 */
    private Byte condition;
}
