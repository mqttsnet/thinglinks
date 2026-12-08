package com.mqttsnet.thinglinks.video.onvif;

import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.video.enumeration.device.DeviceControlTypeEnum;
import com.mqttsnet.thinglinks.video.onvif.OnvifEndpointResolver.OnvifEndpoint;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Description:
 * ONVIF 设备控制。
 * <p>平台的设备控制指令集来自国标，与 ONVIF 只有一部分能对上：
 * 远程启动对应 {@code SystemReboot}，强制关键帧对应 {@code SetSynchronizationPoint}，
 * 看守位对应 {@code GotoHomePosition} / {@code SetHomePosition}。
 * <p>布防撤防、告警控制、录像控制、拉框缩放在 ONVIF 里没有对应操作，这里如实拒绝——
 * 找一个形似的操作糊上去，只会让调用方以为设备照做了。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-07
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OnvifDeviceControlService {

    /**
     * 看守位控制值：转到看守位。
     */
    private static final String HOME_GOTO = "GOTO";

    /**
     * 看守位控制值：把当前位置设为看守位。
     */
    private static final String HOME_SET = "SET";

    private final OnvifEndpointResolver endpointResolver;

    private final OnvifSoapClient onvifSoapClient;

    /**
     * 重启设备。
     *
     * @param deviceIdentification 设备标识
     */
    /**
     * 把设备时间校到平台当前时间。
     *
     * @param deviceIdentification 设备编号
     */
    public void syncTime(String deviceIdentification) {
        OnvifEndpoint endpoint = endpointResolver.resolve(deviceIdentification);
        java.time.ZonedDateTime now = java.time.ZonedDateTime.now();
        onvifSoapClient.setSystemDateAndTime(
                endpoint.requireDeviceServiceUrl(deviceIdentification),
                endpoint.username(), endpoint.password(), now);
        log.info("[ONVIF] 设备校时已下发: deviceIdentification={}, utc={}",
                deviceIdentification, now.withZoneSameInstant(java.time.ZoneOffset.UTC));
    }

    public void reboot(String deviceIdentification) {
        OnvifEndpoint endpoint = endpointResolver.resolve(deviceIdentification);
        String message = onvifSoapClient.systemReboot(
                endpoint.requireDeviceServiceUrl(deviceIdentification),
                endpoint.username(), endpoint.password());
        log.info("[ONVIF] 设备重启已下发: deviceIdentification={}, deviceMessage={}",
                deviceIdentification, message);
    }

    /**
     * 请求同步点，强制设备立即产生关键帧。
     *
     * @param deviceIdentification 设备标识
     */
    public void requestKeyFrame(String deviceIdentification) {
        OnvifEndpoint endpoint = endpointResolver.resolve(deviceIdentification);
        onvifSoapClient.setSynchronizationPoint(
                endpoint.requireMediaServiceUrl(deviceIdentification),
                endpoint.username(), endpoint.password(), endpoint.profileToken());
        log.info("[ONVIF] 强制关键帧已下发: deviceIdentification={}", deviceIdentification);
    }

    /**
     * 看守位控制。
     *
     * @param deviceIdentification 设备标识
     * @param controlValue         GOTO 转到看守位 / SET 设为看守位
     */
    public void homePosition(String deviceIdentification, String controlValue) {
        OnvifEndpoint endpoint = endpointResolver.resolve(deviceIdentification);
        String ptzUrl = endpoint.requirePtzServiceUrl(deviceIdentification);
        String action = controlValue == null ? HOME_GOTO : controlValue.trim().toUpperCase();
        switch (action) {
            case HOME_GOTO -> onvifSoapClient.gotoHomePosition(ptzUrl, endpoint.username(),
                    endpoint.password(), endpoint.profileToken());
            case HOME_SET -> onvifSoapClient.setHomePosition(ptzUrl, endpoint.username(),
                    endpoint.password(), endpoint.profileToken());
            default -> throw BizException.wrap("ONVIF 看守位控制值只支持 GOTO / SET，收到: " + controlValue);
        }
        log.info("[ONVIF] 看守位控制已下发: deviceIdentification={}, action={}", deviceIdentification, action);
    }

    /**
     * 按平台的设备控制类型分发。
     *
     * @param deviceIdentification 设备标识
     * @param controlType          控制类型，取值见 DeviceControlTypeEnum
     * @param controlValue         控制值，看守位用 GOTO / SET
     */
    public void execute(String deviceIdentification, String controlType, String controlValue) {
        DeviceControlTypeEnum type = DeviceControlTypeEnum.fromValue(controlType)
                .orElseThrow(() -> BizException.wrap("未知的设备控制类型: " + controlType));
        switch (type) {
            case TELE_BOOT -> reboot(deviceIdentification);
            case I_FRAME -> requestKeyFrame(deviceIdentification);
            case HOME_POSITION -> homePosition(deviceIdentification, controlValue);
            // 以下在 ONVIF 标准里没有对应操作，硬凑一个形似的只会让调用方误以为设备照做了
            case GUARD, ALARM, RECORD, DRAG_ZOOM_IN, DRAG_ZOOM_OUT -> throw new UnsupportedOperationException(
                    "ONVIF 没有与「" + type.getDesc() + "」对应的标准操作，该指令仅国标设备支持");
            default -> throw new UnsupportedOperationException(
                    "ONVIF 不支持的设备控制类型: " + type.getValue());
        }
    }
}
