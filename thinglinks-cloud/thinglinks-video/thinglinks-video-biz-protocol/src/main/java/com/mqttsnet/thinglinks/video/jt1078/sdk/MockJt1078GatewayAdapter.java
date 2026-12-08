package com.mqttsnet.thinglinks.video.jt1078.sdk;

import java.util.OptionalInt;
import com.mqttsnet.thinglinks.video.dto.jt1078.Jt1078FileUploadRequest;
import com.mqttsnet.thinglinks.video.jt1078.config.Jt1078Config;
import lombok.extern.slf4j.Slf4j;

import java.time.LocalDateTime;

/**
 * Description:
 * JT/T 1078 网关适配器 Mock 实现。
 * 用于开发和测试阶段，当未接入真实 JT808 网关时，
 * 所有方法仅记录日志并返回成功。
 *
 * <p>通过配置 {@code thinglinks.video.jt1078.mock-gateway=true} 激活。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-03-30
 */
@Slf4j
public class MockJt1078GatewayAdapter implements Jt1078GatewayAdapter {

    private Jt1078DeviceCallback callback;

    @Override
    public boolean init(Jt1078Config config) {
        log.warn("[JT1078] 当前启用的是 Mock 网关适配器，只记录日志、不与真实终端通信；"
                + "要接真实设备需提供 Jt1078GatewayAdapter 实现并关闭 thinglinks.video.jt1078.mock-gateway。"
                + " signalPort={}, mediaPort={}", config.getSignalPort(), config.getMediaPort());
        return true;
    }

    @Override
    public void destroy() {
        log.info("[JT1078-Mock] 销毁Mock网关适配器");
    }

    @Override
    public boolean sendRealPlayRequest(String simNumber, Integer channelNo, String streamType,
                                       String mediaServerIp, Integer mediaServerPort) {
        log.info("[JT1078-Mock] 发送实时音视频请求: simNumber={}, channelNo={}, streamType={}, mediaServerIp={}, mediaServerPort={}",
                simNumber, channelNo, streamType, mediaServerIp, mediaServerPort);
        return true;
    }

    @Override
    public boolean sendRealPlayControl(String simNumber, Integer channelNo, Integer controlType) {
        log.info("[JT1078-Mock] 发送实时音视频控制: simNumber={}, channelNo={}, controlType={}",
                simNumber, channelNo, controlType);
        return true;
    }

    @Override
    public boolean sendPlaybackRequest(String simNumber, Integer channelNo,
                                       LocalDateTime startTime, LocalDateTime endTime,
                                       String mediaServerIp, Integer mediaServerPort) {
        log.info("[JT1078-Mock] 发送历史视频回放请求: simNumber={}, channelNo={}, startTime={}, endTime={}, mediaServerIp={}, mediaServerPort={}",
                simNumber, channelNo, startTime, endTime, mediaServerIp, mediaServerPort);
        return true;
    }

    @Override
    public boolean sendPlaybackControl(String simNumber, Integer channelNo, Integer controlType, Integer speed) {
        log.info("[JT1078-Mock] 发送历史视频回放控制: simNumber={}, channelNo={}, controlType={}, speed={}",
                simNumber, channelNo, controlType, speed);
        return true;
    }

    @Override
    public boolean sendTalkRequest(String simNumber, Integer channelNo,
                                   String mediaServerIp, Integer mediaServerPort) {
        log.info("[JT1078-Mock] 发送语音对讲请求: simNumber={}, channelNo={}, mediaServerIp={}, mediaServerPort={}",
                simNumber, channelNo, mediaServerIp, mediaServerPort);
        return true;
    }

    @Override
    public boolean sendListenRequest(String simNumber, Integer channelNo,
                                     String mediaServerIp, Integer mediaServerPort) {
        log.info("[JT1078-Mock] 车内监听请求: simNumber={}, channelNo={}, mediaServerIp={}, mediaServerPort={}",
                simNumber, channelNo, mediaServerIp, mediaServerPort);
        return true;
    }

    @Override
    public boolean sendPtzRotate(String simNumber, Integer channelNo, byte direction, int speed) {
        log.info("[JT1078-Mock] 云台旋转: simNumber={}, channelNo={}, direction={}, speed={}",
                simNumber, channelNo, direction, speed);
        return true;
    }

    @Override
    public boolean sendPtzFocus(String simNumber, Integer channelNo, byte adjustType) {
        log.info("[JT1078-Mock] 云台调焦: simNumber={}, channelNo={}, adjustType={}",
                simNumber, channelNo, adjustType);
        return true;
    }

    @Override
    public boolean sendPtzIris(String simNumber, Integer channelNo, byte adjustType) {
        log.info("[JT1078-Mock] 云台光圈: simNumber={}, channelNo={}, adjustType={}",
                simNumber, channelNo, adjustType);
        return true;
    }

    @Override
    public boolean sendPtzWiper(String simNumber, Integer channelNo, boolean on) {
        log.info("[JT1078-Mock] 云台雨刷: simNumber={}, channelNo={}, on={}", simNumber, channelNo, on);
        return true;
    }

    @Override
    public boolean sendPtzInfrared(String simNumber, Integer channelNo, boolean on) {
        log.info("[JT1078-Mock] 红外补光: simNumber={}, channelNo={}, on={}", simNumber, channelNo, on);
        return true;
    }

    @Override
    public boolean sendPtzZoom(String simNumber, Integer channelNo, byte adjustType) {
        log.info("[JT1078-Mock] 云台变倍: simNumber={}, channelNo={}, adjustType={}",
                simNumber, channelNo, adjustType);
        return true;
    }

    @Override
    public boolean sendCaptureRequest(String simNumber, Integer channelNo, Integer count) {
        log.info("[JT1078-Mock] 发送远程抓拍请求: simNumber={}, channelNo={}, count={}",
                simNumber, channelNo, count);
        return true;
    }

    @Override
    public OptionalInt queryResourceList(String simNumber, int channelNo,
                                         String startTime, String endTime,
                                         byte dataType, byte streamType, byte storageType) {
        log.info("[JT1078-Mock] 查询终端资源列表: simNumber={}, 通道={}, 区间={}~{}",
                simNumber, channelNo, startTime, endTime);
        // 假网关没有真终端会回 0x1205，给一个流水号只会让查询方白等到超时；
        // 回空即「发不出去」，调用方当场知道这条路不通。
        return OptionalInt.empty();
    }

    @Override
    public void setDeviceCallback(Jt1078DeviceCallback callback) {
        log.info("[JT1078-Mock] 设置设备回调");
        this.callback = callback;
    }

    @Override
    public boolean sendFileUploadRequest(String simNumber, Jt1078FileUploadRequest request) {
        log.info("[JT1078-Mock] 文件上传指令: simNumber={}, channelNo={}, ftp={}:{}, path={}, {} ~ {}",
                simNumber, request.getChannelNo(), request.getFtpHost(), request.getFtpPort(),
                request.getUploadPath(), request.getStartTime(), request.getEndTime());
        return true;
    }

    @Override
    public boolean sendFileUploadControl(String simNumber, int replySerialNo, byte control) {
        log.info("[JT1078-Mock] 文件上传控制: simNumber={}, replySerialNo={}, control={}",
                simNumber, replySerialNo, control);
        return true;
    }
}
