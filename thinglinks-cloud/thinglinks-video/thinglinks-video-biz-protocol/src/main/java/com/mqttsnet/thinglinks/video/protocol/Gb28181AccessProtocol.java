package com.mqttsnet.thinglinks.video.protocol;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.thinglinks.video.gb28181.SipLayer;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.video.dto.gb28181.subscribe.DeviceSubscribeEventType;
import com.mqttsnet.thinglinks.video.dto.media.stream.StreamInfo;
import com.mqttsnet.thinglinks.video.enumeration.device.AccessProtocolEnum;
import com.mqttsnet.thinglinks.video.gb28181.cmd.QueryCommander;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolAdapter;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolVersionResolver;
import com.mqttsnet.thinglinks.video.service.device.DeviceControlService;
import com.mqttsnet.thinglinks.video.service.device.DeviceSubscriptionLifecycleService;
import com.mqttsnet.thinglinks.video.service.device.PresetQueryService;
import com.mqttsnet.thinglinks.video.service.device.PtzService;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.service.stream.PlayService;
import com.mqttsnet.thinglinks.video.service.stream.PlaybackService;
import com.mqttsnet.thinglinks.video.service.stream.RecordInfoService;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoChannelPresetResultVO;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import com.mqttsnet.thinglinks.video.vo.result.record.DeviceRecordResultVO;
import com.mqttsnet.thinglinks.video.vo.save.device.DeviceControlSaveVO;
import com.mqttsnet.thinglinks.video.vo.save.device.PtzControlSaveVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.Optional;
import com.mqttsnet.thinglinks.video.vo.result.device.ProtocolAccessResultVO;
import java.util.List;
import org.springframework.util.StringUtils;
import com.mqttsnet.thinglinks.video.config.gb28181.SipConfig;

/**
 * GB/T 28181 协议路由实现。
 *
 * <p>本类只负责把统一协议契约委托给已有 GB28181 服务，不复制 SIP 业务逻辑。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class Gb28181AccessProtocol implements DeviceAccessProtocol {

    private static final int DEFAULT_SIP_PORT = 5060;
    private static final String DEFAULT_TRANSPORT = "UDP";
    private final SipConfig sipConfig;
    private final SipLayer sipLayer;

    private final PlayService playService;
    private final PlaybackService playbackService;
    private final PtzService ptzService;
    private final DeviceControlService deviceControlService;
    private final QueryCommander queryCommander;
    private final RecordInfoService recordInfoService;
    private final PresetQueryService presetQueryService;
    private final DeviceSubscriptionLifecycleService subscriptionLifecycleService;
    private final VideoDeviceService videoDeviceService;
    private final GbProtocolVersionResolver gbProtocolVersionResolver;

    @Override
    public AccessProtocolEnum getProtocolType() {
        return AccessProtocolEnum.GB28181;
    }

    @Override
    public StreamInfo startRealPlay(String deviceIdentification, String channelIdentification) {
        log.debug("GB28181 startRealPlay: deviceIdentification={}, channelIdentification={}",
                deviceIdentification, channelIdentification);
        return playService.play(deviceIdentification, channelIdentification);
    }

    @Override
    public void stopRealPlay(String deviceIdentification, String channelIdentification) {
        playService.stop(deviceIdentification, channelIdentification);
    }

    @Override
    public Optional<StreamInfo> getStreamInfo(String deviceIdentification, String channelIdentification) {
        return playService.getStreamInfo(deviceIdentification, channelIdentification);
    }

    @Override
    public StreamInfo startPlayback(String deviceIdentification, String channelIdentification,
                                    LocalDateTime startTime, LocalDateTime endTime) {
        return playbackService.playback(deviceIdentification, channelIdentification, startTime, endTime);
    }

    @Override
    public void stopPlayback(String deviceIdentification, String channelIdentification) {
        playbackService.stopPlayback(deviceIdentification, channelIdentification);
    }

    @Override
    public void pausePlayback(String deviceIdentification, String channelIdentification) {
        playbackService.pause(deviceIdentification, channelIdentification);
    }

    @Override
    public void resumePlayback(String deviceIdentification, String channelIdentification) {
        playbackService.resume(deviceIdentification, channelIdentification);
    }

    @Override
    public void setPlaybackSpeed(String deviceIdentification, String channelIdentification, Double speed) {
        playbackService.speed(deviceIdentification, channelIdentification, speed);
    }

    @Override
    public void seekPlayback(String deviceIdentification, String channelIdentification, Long seekSeconds) {
        playbackService.seek(deviceIdentification, channelIdentification, seekSeconds);
    }

    @Override
    public void executePtzControl(PtzControlSaveVO saveVO) {
        ptzService.executeCommand(saveVO);
    }

    @Override
    public void ptzDirection(String deviceIdentification, String channelIdentification,
                             String direction, Integer speed) {
        ptzService.directionControl(deviceIdentification, channelIdentification, direction, speed);
    }

    @Override
    public void ptzStop(String deviceIdentification, String channelIdentification) {
        ptzService.stopPtz(deviceIdentification, channelIdentification);
    }

    @Override
    public void ptzZoom(String deviceIdentification, String channelIdentification,
                        String zoomType, Integer speed) {
        int inOut = switch (zoomType == null ? "" : zoomType) {
            case "ZOOM_IN" -> 2;
            case "ZOOM_OUT" -> 1;
            default -> throw BizException.wrap("无效的变倍类型: " + zoomType);
        };
        ptzService.zoomControl(deviceIdentification, channelIdentification, inOut, speed);
    }

    @Override
    public void ptzPreset(String deviceIdentification, String channelIdentification,
                          String command, Integer presetId) {
        switch (command == null ? "" : command) {
            case "SET" -> ptzService.presetSet(deviceIdentification, channelIdentification, presetId);
            case "CALL" -> ptzService.presetCall(deviceIdentification, channelIdentification, presetId);
            case "DELETE" -> ptzService.presetDelete(deviceIdentification, channelIdentification, presetId);
            default -> throw BizException.wrap("无效的预置位操作: " + command);
        }
    }

    @Override
    public void reboot(String deviceIdentification, String channelIdentification) {
        deviceControlService.teleBoot(deviceIdentification, channelIdentification);
    }

    @Override
    public void guard(String deviceIdentification, String channelIdentification, Boolean enable) {
        if (Boolean.TRUE.equals(enable)) {
            deviceControlService.setGuard(deviceIdentification, channelIdentification);
        } else {
            deviceControlService.resetGuard(deviceIdentification, channelIdentification);
        }
    }

    @Override
    public void recordControl(String deviceIdentification, String channelIdentification, Boolean start) {
        if (Boolean.TRUE.equals(start)) {
            deviceControlService.startRecord(deviceIdentification, channelIdentification);
        } else {
            deviceControlService.stopRecord(deviceIdentification, channelIdentification);
        }
    }

    @Override
    public void executeDeviceControl(DeviceControlSaveVO saveVO) {
        deviceControlService.deviceControl(
                saveVO.getDeviceIdentification(), saveVO.getChannelIdentification(),
                saveVO.getControlType(), saveVO.getControlValue());
    }

    @Override
    public void queryCatalog(String deviceIdentification) {
        DeviceQueryContext context = resolveDeviceQueryContext(deviceIdentification);
        queryCommander.catalogQuery(deviceIdentification, context.host(), context.port(),
                context.transport(), context.adapter());
    }

    @Override
    public void queryDeviceInfo(String deviceIdentification) {
        DeviceQueryContext context = resolveDeviceQueryContext(deviceIdentification);
        queryCommander.deviceInfoQuery(deviceIdentification, context.host(), context.port(),
                context.transport(), context.adapter());
    }

    @Override
    public void queryRecordInfo(String deviceIdentification, String channelIdentification,
                                LocalDateTime startTime, LocalDateTime endTime, String type) {
        recordInfoService.queryRecordInfo(
                deviceIdentification, channelIdentification, startTime, endTime, type);
    }

    @Override
    public List<DeviceRecordResultVO> listDeviceRecords(String deviceIdentification,
                                                        String channelIdentification,
                                                        LocalDateTime startTime,
                                                        LocalDateTime endTime) {
        return recordInfoService.listDeviceRecords(
                deviceIdentification, channelIdentification, startTime, endTime);
    }

    @Override
    public List<VideoChannelPresetResultVO> listPresets(String deviceIdentification,
                                                        String channelIdentification) {
        return presetQueryService.listPresets(deviceIdentification, channelIdentification);
    }

    @Override
    public void subscribeAlarm(String deviceIdentification) {
        subscriptionLifecycleService.subscribeIfAbsent(deviceIdentification, DeviceSubscribeEventType.ALARM);
    }

    /**
     * SIP 没监听起来时一切能力都无从谈起：既收不到设备注册，也发不出 INVITE。
     *
     * <p>这几个能力位不能硬编码 true：否则端口被占、网卡扫不到可用地址时照样说支持，
     * 页面把入口放出来，点下去才失败。判据与 {@link #accessInfo()} 的可用性保持一致——
     * 两处标准不同的话，会出现「显示可用但所有能力都是关的」这种没人能解释的状态。
     */
    @Override
    public boolean supportsRealPlay() {
        return sipLayer.isListening();
    }

    @Override
    public boolean supportsPlayback() {
        return sipLayer.isListening();
    }

    @Override
    public boolean supportsPtz() {
        return sipLayer.isListening();
    }

    @Override
    public boolean supportsBroadcast() {
        // 这个标志喂给 /videoDevice/capability，决定前端给不给设备的对讲入口，
        // 所以它要回答的是「这台设备能不能对讲」，而不是「这个抽象接口实现了没有」。
        // 国标对讲是能用的，只是走 BroadcastController → BroadcastService 这条独立通路。
        return sipLayer.isListening();
    }

    @Override
    public boolean supportsDeviceRecordControl() {
        // RecordCmd 走的是和其它设备控制一样的 MESSAGE 通路，SIP 没起来就发不出去。
        return sipLayer.isListening();
    }

    @Override
    public boolean supportsPresetQuery() {
        // PresetQuery 同样是 MESSAGE 查询，判据与其它能力位保持一致。
        return sipLayer.isListening();
    }

    @Override
    public boolean supportsDeviceRecordSearch(String deviceIdentification) {
        return sipLayer.isListening();
    }

    /**
     * 国标对讲不走这个抽象。
     *
     * <p>接口要求返回 {@code StreamInfo}（播放描述），而对讲实际产出的是
     * {@code BroadcastStartResultVO}——推流地址、会话号、令牌有效期。
     * 形状对不上，硬转会丢掉调用方必需的会话号与有效期，
     * 所以这里明确指路而不是做一个有损的适配。
     */
    @Override
    public StreamInfo startBroadcast(String deviceIdentification, String channelIdentification) {
        throw new UnsupportedOperationException(
                "国标对讲不经过 DeviceAccessProtocol，请调 /broadcast/start；"
                        + "该接口返回推流地址与会话号，与 StreamInfo 的形状不同");
    }

    @Override
    public void stopBroadcast(String deviceIdentification, String channelIdentification) {
        throw new UnsupportedOperationException(
                "国标对讲不经过 DeviceAccessProtocol，请调 /broadcast/stop");
    }

    private DeviceQueryContext resolveDeviceQueryContext(String deviceIdentification) {
        VideoDeviceResultVO device = videoDeviceService.getByDeviceIdentification(deviceIdentification);
        if (device == null) {
            throw BizException.wrap("设备不存在: " + deviceIdentification);
        }
        int port = device.getPort() == null ? DEFAULT_SIP_PORT : device.getPort();
        String transport = StrUtil.isBlank(device.getTransport())
                ? DEFAULT_TRANSPORT : device.getTransport();
        return new DeviceQueryContext(
                device.getHost(), port, transport, gbProtocolVersionResolver.resolveAdapter(device));
    }

    private record DeviceQueryContext(String host, int port, String transport, GbProtocolAdapter adapter) {
    }

    @Override
    public ProtocolAccessResultVO accessInfo() {
        boolean sipUp = sipLayer.isListening();
        String host = StringUtils.hasText(sipConfig.getPublicHost()) ? sipConfig.getPublicHost() : null;
        Integer port = sipConfig.getPublicPort() != null && sipConfig.getPublicPort() > 0
                ? sipConfig.getPublicPort() : sipConfig.getPort();
        return ProtocolAccessResultVO.builder()
                .protocol(getProtocolType().getValue())
                .protocolName(getProtocolType().getDesc())
                .accessMode("LISTEN")
                .available(sipUp)
                .unavailableReason(sipUp ? null
                        : "SIP 未监听，设备无法注册也收不到指令，"
                        + "常见原因是端口被占用或网卡扫描不到可用地址，详见启动日志中的 SIP 相关错误")
                .endpoints(List.of(new ProtocolAccessResultVO.Endpoint(
                        "SIP 信令", host, port, "设备注册、心跳、目录与指令")))
                .capabilities(new ProtocolAccessResultVO.Capabilities(
                        supportsRealPlay(), supportsPlayback(), supportsPtz(), supportsBroadcast()))
                .guidance("在「服务配置 → 国标接入」查看域、平台编号与密码，"
                        + "把它们连同上面的地址端口填进设备的国标参数，设备会主动注册上来。")
                .mediaPath("设备直推流媒体节点，码流不经过本服务")
                .steps(List.of(
                        "在「服务配置 → 国标接入」取域、平台编号与密码",
                        "把域、编号、密码与上面的 SIP 地址端口填进设备的国标参数",
                        "设备主动 REGISTER 上来，在设备列表确认已上线",
                        "点播时平台下发 INVITE，设备把码流直接推给流媒体节点"))
                .build();
    }
}
