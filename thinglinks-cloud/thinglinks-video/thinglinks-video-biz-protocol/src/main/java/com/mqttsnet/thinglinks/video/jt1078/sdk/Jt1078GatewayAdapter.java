package com.mqttsnet.thinglinks.video.jt1078.sdk;

import java.util.OptionalInt;
import com.mqttsnet.thinglinks.video.dto.jt1078.Jt1078FileUploadRequest;
import com.mqttsnet.thinglinks.video.jt1078.config.Jt1078Config;

import java.time.LocalDateTime;

/**
 * Description:
 * JT/T 1078 网关适配器接口。
 *
 * <p>JT/T 1078 协议的视频传输依赖于 JT808 网关 + 1078 视频服务器的组合架构，
 * 此接口抽象了与网关之间的通信操作，包括实时音视频请求（0x9101）、
 * 实时音视频控制（0x9102）、历史视频回放请求（0x9201）、
 * 历史视频回放控制（0x9202）、语音对讲、远程抓拍（0x8801）、
 * 资源列表查询（0x9003）等核心指令。
 *
 * <p>不同的 JT808 网关（如自研网关、第三方网关）需各自实现此接口。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-03-30
 */
public interface Jt1078GatewayAdapter {

    /**
     * 初始化网关连接。
     *
     * @param config JT/T 1078 配置
     * @return 初始化是否成功
     */
    boolean init(Jt1078Config config);

    /**
     * 销毁网关连接，释放资源。
     */
    void destroy();

    /**
     * 发送实时音视频请求（0x9101）。
     *
     * @param simNumber      终端SIM卡号
     * @param channelNo      逻辑通道号
     * @param streamType     码流类型（MAIN/SUB）
     * @param mediaServerIp  流媒体服务器IP
     * @param mediaServerPort 流媒体服务器端口
     * @return 是否发送成功
     */
    boolean sendRealPlayRequest(String simNumber, Integer channelNo, String streamType,
                                String mediaServerIp, Integer mediaServerPort);

    /**
     * 发送实时音视频控制（0x9102）。
     *
     * @param simNumber   终端SIM卡号
     * @param channelNo   逻辑通道号
     * @param controlType 控制类型（0-关闭音视频传输，1-切换码流，2-暂停，3-恢复，4-关闭双向对讲）
     * @return 是否发送成功
     */
    boolean sendRealPlayControl(String simNumber, Integer channelNo, Integer controlType);

    /**
     * 发送历史视频回放请求（0x9201）。
     *
     * @param simNumber      终端SIM卡号
     * @param channelNo      逻辑通道号
     * @param startTime      回放起始时间
     * @param endTime        回放结束时间
     * @param mediaServerIp  流媒体服务器IP
     * @param mediaServerPort 流媒体服务器端口
     * @return 是否发送成功
     */
    boolean sendPlaybackRequest(String simNumber, Integer channelNo,
                                LocalDateTime startTime, LocalDateTime endTime,
                                String mediaServerIp, Integer mediaServerPort);

    /**
     * 发送历史视频回放控制（0x9202）。
     *
     * @param simNumber   终端SIM卡号
     * @param channelNo   逻辑通道号
     * @param controlType 控制类型（0-正常播放，1-暂停，2-结束，3-快进，4-关键帧快退，5-拖动，6-关键帧播放）
     * @param speed       快进/快退倍数
     * @return 是否发送成功
     */
    boolean sendPlaybackControl(String simNumber, Integer channelNo, Integer controlType, Integer speed);

    /**
     * 发送语音对讲请求（0x9101 音频模式）。
     *
     * @param simNumber      终端SIM卡号
     * @param channelNo      逻辑通道号
     * @param mediaServerIp  流媒体服务器IP
     * @param mediaServerPort 流媒体服务器端口
     * @return 是否发送成功
     */
    boolean sendTalkRequest(String simNumber, Integer channelNo,
                            String mediaServerIp, Integer mediaServerPort);

    /**
     * 发送远程抓拍请求（0x8801）。
     *
     * @param simNumber 终端SIM卡号
     * @param channelNo 逻辑通道号
     * @param count     抓拍张数
     * @return 是否发送成功
     */
    boolean sendCaptureRequest(String simNumber, Integer channelNo, Integer count);

    /**
     * 请求终端上传车内音频，单向监听（0x9101，数据类型=3）。
     *
     * <p>与对讲的区别只在数据类型：监听只有终端到平台这一个方向，平台不需要回送音频；
     * 对讲要求平台同时把坐席的声音送回终端。
     *
     * @param simNumber       终端SIM卡号
     * @param channelNo       逻辑通道号
     * @param mediaServerIp   平台媒体入流地址
     * @param mediaServerPort 平台媒体入流端口
     * @return 是否发送成功
     */
    boolean sendListenRequest(String simNumber, Integer channelNo,
                              String mediaServerIp, Integer mediaServerPort);

    /**
     * 云台旋转（0x9301）。
     *
     * <p>方向只有四个正交方向，没有斜向；停止也走这条指令，方向传
     * {@link com.mqttsnet.thinglinks.video.jt1078.codec.Jt1078PtzCommands#ROTATE_STOP}。
     *
     * @param simNumber 终端SIM卡号
     * @param channelNo 逻辑通道号
     * @param direction 方向，取 {@code Jt1078PtzCommands.ROTATE_*}
     * @param speed     速度 0-255
     * @return 是否发送成功
     */
    /**
     * 下发文件上传指令（0x9206）。终端会把指定时段的音视频传到给定的 FTP 服务器。
     *
     * @param simNumber   终端手机号
     * @param request     上传参数
     * @return 已写入链路返回 true
     */
    boolean sendFileUploadRequest(String simNumber, Jt1078FileUploadRequest request);

    /**
     * 下发文件上传控制（0x9207）。
     *
     * @param simNumber     终端手机号
     * @param replySerialNo 上传指令的流水号
     * @param control       0 暂停 1 继续 2 取消
     * @return 已写入链路返回 true
     */
    boolean sendFileUploadControl(String simNumber, int replySerialNo, byte control);

    boolean sendPtzRotate(String simNumber, Integer channelNo, byte direction, int speed);

    /**
     * 云台调整焦距（0x9302）。
     *
     * @param simNumber  终端SIM卡号
     * @param channelNo  逻辑通道号
     * @param adjustType 调整方式：0=调远，1=调近
     * @return 是否发送成功
     */
    boolean sendPtzFocus(String simNumber, Integer channelNo, byte adjustType);

    /**
     * 云台调整光圈（0x9303）。
     *
     * @param simNumber  终端SIM卡号
     * @param channelNo  逻辑通道号
     * @param adjustType 调整方式：0=调大，1=调小
     * @return 是否发送成功
     */
    boolean sendPtzIris(String simNumber, Integer channelNo, byte adjustType);

    /**
     * 云台雨刷控制（0x9304）。
     *
     * @param simNumber 终端SIM卡号
     * @param channelNo 逻辑通道号
     * @param on        true 开、false 关
     * @return 是否发送成功
     */
    boolean sendPtzWiper(String simNumber, Integer channelNo, boolean on);

    /**
     * 红外补光控制（0x9305）。
     *
     * @param simNumber 终端SIM卡号
     * @param channelNo 逻辑通道号
     * @param on        true 开、false 关
     * @return 是否发送成功
     */
    boolean sendPtzInfrared(String simNumber, Integer channelNo, boolean on);

    /**
     * 云台变倍控制（0x9306）。
     *
     * @param simNumber  终端SIM卡号
     * @param channelNo  逻辑通道号
     * @param adjustType 调整方式：0=放大，1=缩小
     * @return 是否发送成功
     */
    boolean sendPtzZoom(String simNumber, Integer channelNo, byte adjustType);

    /**
     * 查询终端音视频资源列表（0x9205）。
     *
     * @param simNumber   终端SIM卡号
     * @param channelNo   逻辑通道号，0 表示全部通道
     * @param startTime   开始时间 yyMMddHHmmss，空串表示不限
     * @param endTime     结束时间 yyMMddHHmmss，空串表示不限
     * @param dataType    音视频资源类型
     * @param streamType  码流类型
     * @param storageType 存储器类型
     * @return 本条指令的流水号；终端不在线时为空。
     *         必须把流水号交出来——终端在 0x1205 里回填它，那是把应答认回这次查询的唯一依据
     */
    OptionalInt queryResourceList(String simNumber, int channelNo,
                                  String startTime, String endTime,
                                  byte dataType, byte streamType, byte storageType);

    /**
     * 设置设备事件回调。
     *
     * @param callback 设备事件回调
     */
    void setDeviceCallback(Jt1078DeviceCallback callback);
}
