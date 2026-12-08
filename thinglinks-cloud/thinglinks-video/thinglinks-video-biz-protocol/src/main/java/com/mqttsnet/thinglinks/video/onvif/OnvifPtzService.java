package com.mqttsnet.thinglinks.video.onvif;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.video.dto.device.config.OnvifDeviceConfig;
import com.mqttsnet.thinglinks.video.dto.device.config.VideoDeviceProtocolConfig;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoChannelPresetResultVO;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;

/**
 * Description:
 * ONVIF 云台控制。
 * 平台侧的方向/变倍词汇是离散的（UP、ZOOM_IN、速度 0-255），
 * ONVIF 用的是 [-1, 1] 的归一化速度矢量，这里负责两者之间的换算与服务地址解析。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-04
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OnvifPtzService {

    /**
     * 平台侧速度上限，与国标一致。
     */
    private static final double PLATFORM_SPEED_MAX = 255.0D;

    /**
     * 调用方没给速度时使用的归一化速度。
     */
    private static final double DEFAULT_NORMALIZED_SPEED = 0.5D;

    private final OnvifEndpointResolver endpointResolver;

    private final OnvifSoapClient onvifSoapClient;

    /**
     * 方向控制。
     *
     * @param deviceIdentification 设备编号
     * @param direction            方向，取值 UP/DOWN/LEFT/RIGHT 及其四个斜向组合
     * @param speed                平台速度，0-255
     */
    /**
     * 绝对定位。
     *
     * @param deviceIdentification 设备编号
     * @param pan                  水平坐标，-1~1
     * @param tilt                 垂直坐标，-1~1
     * @param zoom                 变倍坐标，0~1
     * @param speed                转动速度(0-255)，null 表示交给设备默认
     */
    public void absoluteMove(String deviceIdentification, double pan, double tilt, double zoom,
                             Integer speed) {
        PtzTarget target = requirePtzTarget(deviceIdentification);
        Double normalized = speed == null ? null : normalizeSpeed(speed);
        log.info("[ONVIF] PTZ绝对定位: deviceIdentification={}, pan={}, tilt={}, zoom={}",
                deviceIdentification, pan, tilt, zoom);
        onvifSoapClient.absoluteMove(target.ptzServiceUrl(), target.username(),
                target.password(), target.profileToken(), pan, tilt, zoom, normalized);
    }

    /**
     * 相对定位。
     *
     * @param deviceIdentification 设备编号
     * @param pan                  水平位移
     * @param tilt                 垂直位移
     * @param zoom                 变倍位移
     * @param speed                转动速度(0-255)，null 表示交给设备默认
     */
    public void relativeMove(String deviceIdentification, double pan, double tilt, double zoom,
                             Integer speed) {
        PtzTarget target = requirePtzTarget(deviceIdentification);
        Double normalized = speed == null ? null : normalizeSpeed(speed);
        log.info("[ONVIF] PTZ相对定位: deviceIdentification={}, pan={}, tilt={}, zoom={}",
                deviceIdentification, pan, tilt, zoom);
        onvifSoapClient.relativeMove(target.ptzServiceUrl(), target.username(),
                target.password(), target.profileToken(), pan, tilt, zoom, normalized);
    }

    public void direction(String deviceIdentification, String direction, Integer speed) {
        PtzTarget target = requirePtzTarget(deviceIdentification);
        double normalized = normalizeSpeed(speed);
        double pan;
        double tilt;
        switch (upperCase(direction)) {
            case "UP" -> { pan = 0; tilt = normalized; }
            case "DOWN" -> { pan = 0; tilt = -normalized; }
            case "LEFT" -> { pan = -normalized; tilt = 0; }
            case "RIGHT" -> { pan = normalized; tilt = 0; }
            case "UP_LEFT", "LEFT_UP" -> { pan = -normalized; tilt = normalized; }
            case "UP_RIGHT", "RIGHT_UP" -> { pan = normalized; tilt = normalized; }
            case "DOWN_LEFT", "LEFT_DOWN" -> { pan = -normalized; tilt = -normalized; }
            case "DOWN_RIGHT", "RIGHT_DOWN" -> { pan = normalized; tilt = -normalized; }
            default -> throw BizException.wrap("ONVIF 不支持的PTZ方向: " + direction);
        }
        log.info("[ONVIF] PTZ方向控制: deviceIdentification={}, direction={}, pan={}, tilt={}",
                deviceIdentification, direction, pan, tilt);
        onvifSoapClient.continuousMove(target.ptzServiceUrl(), target.username(),
                target.password(), target.profileToken(), pan, tilt, 0D);
    }

    /**
     * 变倍控制。
     *
     * @param deviceIdentification 设备编号
     * @param zoomType             变倍方向，ZOOM_IN 放大 / ZOOM_OUT 缩小
     * @param speed                平台速度，0-255
     */
    public void zoom(String deviceIdentification, String zoomType, Integer speed) {
        PtzTarget target = requirePtzTarget(deviceIdentification);
        double normalized = normalizeSpeed(speed);
        double zoom = switch (upperCase(zoomType)) {
            case "ZOOM_IN", "IN" -> normalized;
            case "ZOOM_OUT", "OUT" -> -normalized;
            default -> throw BizException.wrap("ONVIF 不支持的变倍方向: " + zoomType);
        };
        log.info("[ONVIF] PTZ变倍: deviceIdentification={}, zoomType={}, zoom={}",
                deviceIdentification, zoomType, zoom);
        onvifSoapClient.continuousMove(target.ptzServiceUrl(), target.username(),
                target.password(), target.profileToken(), 0D, 0D, zoom);
    }

    /**
     * 停止云台动作。
     *
     * @param deviceIdentification 设备编号
     */
    public void stop(String deviceIdentification) {
        PtzTarget target = requirePtzTarget(deviceIdentification);
        log.info("[ONVIF] PTZ停止: deviceIdentification={}", deviceIdentification);
        onvifSoapClient.stop(target.ptzServiceUrl(), target.username(),
                target.password(), target.profileToken());
    }

    /**
     * 预置位操作。
     *
     * @param deviceIdentification 设备编号
     * @param command              SET 设置 / CALL 调用 / DELETE 删除
     * @param presetId             预置位编号
     */
    public void preset(String deviceIdentification, String command, Integer presetId) {
        if (presetId == null) {
            throw BizException.wrap("ONVIF 预置位编号不能为空");
        }
        presetByToken(deviceIdentification, command, String.valueOf(presetId));
    }

    /**
     * 按设备原生 token 做预置位操作。
     * <p>ONVIF 的 token 是设备自己给的字符串，不保证是数字，所以这才是这个协议的原生入口；
     * {@link #preset} 只是给沿用整数编号的老调用方留的一层薄壳。
     *
     * @param deviceIdentification 设备编号
     * @param command              SET 设置 / CALL 调用 / DELETE 删除
     * @param presetToken          预置位 Token
     */
    public void presetByToken(String deviceIdentification, String command, String presetToken) {
        if (StrUtil.isBlank(presetToken)) {
            throw BizException.wrap("ONVIF 预置位标识不能为空");
        }
        PtzTarget target = requirePtzTarget(deviceIdentification);
        log.info("[ONVIF] PTZ预置位: deviceIdentification={}, command={}, presetToken={}",
                deviceIdentification, command, presetToken);
        switch (upperCase(command)) {
            case "SET" -> onvifSoapClient.setPreset(target.ptzServiceUrl(), target.username(),
                    target.password(), target.profileToken(), presetToken);
            case "CALL" -> onvifSoapClient.gotoPreset(target.ptzServiceUrl(), target.username(),
                    target.password(), target.profileToken(), presetToken);
            case "DELETE" -> onvifSoapClient.removePreset(target.ptzServiceUrl(), target.username(),
                    target.password(), target.profileToken(), presetToken);
            default -> throw BizException.wrap("ONVIF 不支持的预置位命令: " + command);
        }
    }

    /**
     * 列出设备上已有的预置位。
     * <p>与国标不同，ONVIF 的名字存在设备上，这里读到的就是设备上的真名。
     *
     * @param deviceIdentification  设备编号
     * @param channelIdentification 通道编号，仅用于回填结果，ONVIF 一台设备一路码流
     * @return 预置位列表
     */
    public List<VideoChannelPresetResultVO> listPresets(String deviceIdentification,
                                                        String channelIdentification) {
        PtzTarget target = requirePtzTarget(deviceIdentification);
        return onvifSoapClient.getPresets(target.ptzServiceUrl(), target.username(),
                        target.password(), target.profileToken())
                .stream()
                .map(preset -> VideoChannelPresetResultVO.builder()
                        .deviceIdentification(deviceIdentification)
                        .channelIdentification(channelIdentification)
                        .presetToken(preset.token())
                        // token 是数字就顺手填上编号，不是数字就留空，不编造
                        .presetId(parseNumericToken(preset.token()))
                        .presetName(StrUtil.trimToNull(preset.name()))
                        .build())
                .toList();
    }

    /**
     * token 是纯数字时同时给出国标风格的编号，方便沿用编号习惯的界面显示。
     *
     * @param token 预置位 Token
     * @return 解析出的编号，非数字时返回 {@code null}
     */
    private static Integer parseNumericToken(String token) {
        try {
            return Integer.valueOf(token.trim());
        } catch (NumberFormatException notNumeric) {
            return null;
        }
    }

    /**
     * 解析 PTZ 调用目标，复用共享的服务地址解析。
     *
     * @param deviceIdentification 设备标识
     * @return PTZ 调用目标
     */
    private PtzTarget requirePtzTarget(String deviceIdentification) {
        OnvifEndpointResolver.OnvifEndpoint endpoint = endpointResolver.resolve(deviceIdentification);
        return new PtzTarget(endpoint.requirePtzServiceUrl(deviceIdentification),
                endpoint.username(), endpoint.password(), endpoint.profileToken());
    }

    /**
     * 一次 PTZ 调用所需的全部要素。
     *
     * @param ptzServiceUrl PTZ 服务地址
     * @param username      ONVIF 用户名
     * @param password      ONVIF 密码
     * @param profileToken  PTZ Profile Token
     */
    private record PtzTarget(String ptzServiceUrl, String username, String password, String profileToken) {
    }

    /**
     * 大写化并去空白，入参为空时返回空串以便走到默认分支报错。
     *
     * @param raw 原始取值
     * @return 规范化取值
     */
    private String upperCase(String raw) {
        return raw == null ? "" : raw.trim().toUpperCase();
    }

    /**
     * 把平台的 0-255 速度换算成 ONVIF 的 [0, 1] 归一化速度。
     *
     * @param speed 平台速度
     * @return 归一化速度
     */
    private double normalizeSpeed(Integer speed) {
        if (speed == null || speed <= 0) {
            return DEFAULT_NORMALIZED_SPEED;
        }
        return Math.min(1.0D, speed / PLATFORM_SPEED_MAX);
    }
}
