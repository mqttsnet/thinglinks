package com.mqttsnet.thinglinks.video.protocol;

import com.mqttsnet.thinglinks.video.dto.media.stream.StreamInfo;
import com.mqttsnet.thinglinks.video.enumeration.device.AccessProtocolEnum;
import com.mqttsnet.thinglinks.video.service.stream.RtspPlayService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import com.mqttsnet.thinglinks.video.onvif.OnvifPtzService;
import com.mqttsnet.thinglinks.video.enumeration.device.PtzCommandEnum;
import com.mqttsnet.thinglinks.video.vo.save.device.PtzControlSaveVO;
import com.mqttsnet.thinglinks.video.onvif.OnvifDeviceControlService;
import com.mqttsnet.thinglinks.video.vo.save.device.DeviceControlSaveVO;
import com.mqttsnet.thinglinks.video.onvif.OnvifAlarmService;
import com.mqttsnet.thinglinks.video.onvif.OnvifPlaybackService;
import com.mqttsnet.thinglinks.video.onvif.OnvifRecordingSearchService;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoChannelPresetResultVO;
import com.mqttsnet.thinglinks.video.vo.result.record.DeviceRecordResultVO;

/**
 * ONVIF 协议接入实现。
 *
 * <p>ONVIF 标准 = SOAP 控制 + RTSP 取流。设备发现 / Profile 选择 / PTZ 等控制走 SOAP，
 * 实时拉流复用 RTSP 路径——所以 startRealPlay 直接委托给 {@link RtspPlayService}，
 * 前提是设备入库时把 {@code GetStreamUri} 拿到的 RTSP URL 写入 {@code protocol_config.streamSource.url}
 * （由 {@code OnvifService.importDevice} 负责）。
 *
 * <p>PTZ 等扩展能力的协议层调用预留 TODO，当前阶段先打通"发现 → 拉流 → 播放"主链路。
 *
 * @author mqttsnet
 * @since 2026-04-25
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OnvifAccessProtocol implements DeviceAccessProtocol {

    private final RtspPlayService rtspPlayService;
    private final OnvifPtzService onvifPtzService;
    private final OnvifDeviceControlService onvifDeviceControlService;
    private final OnvifAlarmService onvifAlarmService;
    private final OnvifRecordingSearchService onvifRecordingSearchService;
    private final OnvifPlaybackService onvifPlaybackService;

    @Override
    public AccessProtocolEnum getProtocolType() {
        return AccessProtocolEnum.ONVIF;
    }

    @Override
    public StreamInfo startRealPlay(String deviceIdentification, String channelIdentification) {
        log.debug("ONVIF startRealPlay: deviceIdentification={}, channelIdentification={}",
                deviceIdentification, channelIdentification);
        return rtspPlayService.play(deviceIdentification, channelIdentification);
    }

    @Override
    public void stopRealPlay(String deviceIdentification, String channelIdentification) {
        log.debug("ONVIF stopRealPlay: deviceIdentification={}, channelIdentification={}",
                deviceIdentification, channelIdentification);
        rtspPlayService.stop(deviceIdentification, channelIdentification);
    }

    @Override
    public Optional<StreamInfo> getStreamInfo(String deviceIdentification, String channelIdentification) {
        return rtspPlayService.getStreamInfo(deviceIdentification, channelIdentification);
    }

    @Override
    public StreamInfo startPlayback(String deviceIdentification, String channelIdentification,
                                    LocalDateTime startTime, LocalDateTime endTime) {
        return onvifPlaybackService.startPlayback(
                deviceIdentification, channelIdentification, startTime, endTime);
    }

    @Override
    public void stopPlayback(String deviceIdentification, String channelIdentification) {
        onvifPlaybackService.stopPlayback(deviceIdentification, channelIdentification);
    }

    @Override
    public void ptzDirection(String deviceIdentification, String channelIdentification,
                             String direction, Integer speed) {
        onvifPtzService.direction(deviceIdentification, direction, speed);
    }

    @Override
    public void ptzStop(String deviceIdentification, String channelIdentification) {
        onvifPtzService.stop(deviceIdentification);
    }

    @Override
    public void syncDeviceTime(String deviceIdentification, String channelIdentification) {
        onvifDeviceControlService.syncTime(deviceIdentification);
    }

    @Override
    public void ptzAbsoluteMove(String deviceIdentification, String channelIdentification,
                                double pan, double tilt, double zoom, Double speed) {
        onvifPtzService.absoluteMove(deviceIdentification, pan, tilt, zoom,
                speed == null ? null : speed.intValue());
    }

    @Override
    public void ptzRelativeMove(String deviceIdentification, String channelIdentification,
                                double pan, double tilt, double zoom, Double speed) {
        onvifPtzService.relativeMove(deviceIdentification, pan, tilt, zoom,
                speed == null ? null : speed.intValue());
    }

    @Override
    public void ptzZoom(String deviceIdentification, String channelIdentification,
                        String zoomType, Integer speed) {
        onvifPtzService.zoom(deviceIdentification, zoomType, speed);
    }

    @Override
    public void ptzPreset(String deviceIdentification, String channelIdentification,
                          String command, Integer presetId) {
        onvifPtzService.preset(deviceIdentification, command, presetId);
    }

    /**
     * ONVIF 的预置位 token 是设备给的字符串，不能走默认实现的"当整数解析"，必须原样传下去。
     */
    @Override
    public void ptzPresetByToken(String deviceIdentification, String channelIdentification,
                                 String command, String presetToken) {
        onvifPtzService.presetByToken(deviceIdentification, command, presetToken);
    }

    @Override
    public boolean supportsPresetQuery() {
        return true;
    }

    @Override
    public List<VideoChannelPresetResultVO> listPresets(String deviceIdentification,
                                                        String channelIdentification) {
        return onvifPtzService.listPresets(deviceIdentification, channelIdentification);
    }

    @Override
    public void executePtzControl(PtzControlSaveVO saveVO) {
        PtzCommandEnum command = PtzCommandEnum.fromValue(saveVO.getCommand())
                .orElseThrow(() -> new UnsupportedOperationException(
                        "ONVIF不支持的PTZ命令: " + saveVO.getCommand()));
        String deviceIdentification = saveVO.getDeviceIdentification();
        String channelIdentification = saveVO.getChannelIdentification();
        switch (command) {
            case DIRECTION -> ptzDirection(deviceIdentification, channelIdentification,
                    saveVO.getDirection(), saveVO.getMoveSpeed());
            case ZOOM -> ptzZoom(deviceIdentification, channelIdentification,
                    onvifZoomType(saveVO.getZoomDirection()), saveVO.getZoomSpeed());
            case STOP -> ptzStop(deviceIdentification, channelIdentification);
            case PRESET_SET -> ptzPreset(deviceIdentification, channelIdentification,
                    "SET", saveVO.getPresetId());
            case PRESET_CALL -> ptzPreset(deviceIdentification, channelIdentification,
                    "CALL", saveVO.getPresetId());
            case PRESET_DELETE -> ptzPreset(deviceIdentification, channelIdentification,
                    "DELETE", saveVO.getPresetId());
            case ABSOLUTE_MOVE -> ptzAbsoluteMove(deviceIdentification, channelIdentification,
                    requirePosition(saveVO.getPanPosition(), "水平坐标"),
                    requirePosition(saveVO.getTiltPosition(), "垂直坐标"),
                    requirePosition(saveVO.getZoomPosition(), "变倍坐标"),
                    toPositionSpeed(saveVO.getMoveSpeed()));
            case RELATIVE_MOVE -> ptzRelativeMove(deviceIdentification, channelIdentification,
                    requirePosition(saveVO.getPanPosition(), "水平坐标"),
                    requirePosition(saveVO.getTiltPosition(), "垂直坐标"),
                    requirePosition(saveVO.getZoomPosition(), "变倍坐标"),
                    toPositionSpeed(saveVO.getMoveSpeed()));
            default -> throw new UnsupportedOperationException(
                    "ONVIF不支持的PTZ命令: " + command.getValue());
        }
    }

    /**
     * 定位的三个坐标都是必填。
     *
     * <p>通用入口 {@code /ptz/control} 的 VO 里这些字段是可空的（其他命令不用它们），
     * 所以定位命令必须在这里自己判空——缺一个轴就当 0 处理的话，
     * 用户只填了水平坐标，云台会顺带把垂直角度归零。</p>
     *
     * @param value 坐标值
     * @param name  字段名，用于错误提示
     * @return 坐标值
     */
    private double requirePosition(Double value, String name) {
        if (value == null) {
            throw new UnsupportedOperationException("定位命令缺少" + name + "，三个轴都必须给出");
        }
        return value;
    }

    /**
     * 把 0-255 的平台速度转成定位命令的可选 Speed。
     *
     * @param moveSpeed 平台速度，可空
     * @return 速度，null 表示交给设备默认
     */
    private Double toPositionSpeed(Integer moveSpeed) {
        return moveSpeed == null ? null : moveSpeed.doubleValue();
    }

    /**
     * 把平台的变倍方向编码换成 ONVIF 侧的取值。
     *
     * @param zoomDirection 变倍方向，1=缩小，2=放大
     * @return ONVIF 变倍方向
     */
    private String onvifZoomType(Integer zoomDirection) {
        if (Integer.valueOf(2).equals(zoomDirection)) {
            return "ZOOM_IN";
        }
        if (Integer.valueOf(1).equals(zoomDirection)) {
            return "ZOOM_OUT";
        }
        throw new IllegalArgumentException("无效的ONVIF变倍方向: " + zoomDirection);
    }

    @Override
    public void reboot(String deviceIdentification, String channelIdentification) {
        onvifDeviceControlService.reboot(deviceIdentification);
    }

    @Override
    public void subscribeAlarm(String deviceIdentification) {
        onvifAlarmService.subscribe(deviceIdentification);
    }

    @Override
    public void executeDeviceControl(DeviceControlSaveVO saveVO) {
        onvifDeviceControlService.execute(saveVO.getDeviceIdentification(),
                saveVO.getControlType(), saveVO.getControlValue());
    }

    @Override
    public List<DeviceRecordResultVO> listDeviceRecords(String deviceIdentification, String channelIdentification,
                                                        LocalDateTime startTime, LocalDateTime endTime) {
        return onvifRecordingSearchService.listRecords(
                deviceIdentification, channelIdentification, startTime, endTime);
    }

    @Override
    public boolean supportsRealPlay() {
        return true;
    }

    @Override
    public boolean supportsPlayback() {
        return true;
    }

    @Override
    public boolean supportsPlayback(String deviceIdentification) {
        return onvifPlaybackService.isSupported(deviceIdentification);
    }

    @Override
    public boolean supportsDeviceRecordSearch(String deviceIdentification) {
        return onvifRecordingSearchService.isSupported(deviceIdentification);
    }

    @Override
    public boolean supportsPtz() {
        // 协议层支持；具体设备是否有云台取决于它导入时上报的 PTZ 服务地址，
        // 没有的设备会在调用时收到明确报错，而不是这里一刀切返回 false。
        return true;
    }

    @Override
    public boolean supportsBroadcast() {
        return false;
    }
}
