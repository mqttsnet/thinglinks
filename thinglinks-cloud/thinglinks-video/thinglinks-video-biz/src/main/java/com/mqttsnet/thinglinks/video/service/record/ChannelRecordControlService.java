package com.mqttsnet.thinglinks.video.service.record;

/**
 * 设备端录像开关的下发通道。
 * <p>
 * 录像计划要"让设备自己录"，得给设备发一条控制命令，而命令的构造与发送属于协议层能力。
 * 这里在 biz 侧留一个窄接口，与 {@link com.mqttsnet.thinglinks.video.service.stream.ChannelStreamLifecycleService}
 * 同构：video-server 由协议层直接下发，执行方（不含协议层）则由 boot-impl 的适配器
 * 转成对 video-server 的内网调用。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-08
 */
public interface ChannelRecordControlService {

    /**
     * 让设备开始或停止录像。
     * <p>不抛异常：设备离线、协议不支持、SIP 超时都归为"没下发成功"，
     * 调度不该因为其中一台设备而中断整轮。
     *
     * @param deviceIdentification  设备国标编号
     * @param channelIdentification 通道国标编号
     * @param start                 true 开始录像，false 停止录像
     * @return 设备确认收到命令返回 true
     */
    boolean setDeviceRecording(String deviceIdentification, String channelIdentification, boolean start);
}
