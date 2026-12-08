package com.mqttsnet.thinglinks.video.onvif;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.video.dto.device.config.OnvifDeviceConfig;
import com.mqttsnet.thinglinks.video.dto.device.config.VideoDeviceProtocolConfig;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.Optional;

/**
 * Description:
 * ONVIF 服务地址解析。
 * 云台、设备控制、媒体操作各自要发到设备自报的不同 XAddr，凭据则都取自同一台设备，
 * 这里一次取设备、一次解析，避免每个调用方重复读库。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-07
 */
@Service
@RequiredArgsConstructor
public class OnvifEndpointResolver {

    private final VideoDeviceService videoDeviceService;

    /**
     * 一次 ONVIF 调用所需的服务地址与凭据。
     *
     * @param deviceServiceUrl 设备服务地址
     * @param mediaServiceUrl  媒体服务地址
     * @param ptzServiceUrl    PTZ 服务地址
     * @param eventServiceUrl  事件服务地址
     * @param profileToken     媒体 Profile Token
     * @param username         ONVIF 用户名
     * @param password         ONVIF 密码
     */
    public record OnvifEndpoint(String deviceServiceUrl, String mediaServiceUrl, String ptzServiceUrl,
                                String eventServiceUrl, String searchServiceUrl, String replayServiceUrl,
                                String profileToken,
                                String username, String password) {

        /**
         * 取 PTZ 服务地址，未上报时说清楚。
         *
         * @param deviceIdentification 设备标识，用于异常文案
         * @return PTZ 服务地址
         */
        public String requirePtzServiceUrl(String deviceIdentification) {
            if (StrUtil.isBlank(ptzServiceUrl)) {
                throw BizException.wrap("该 ONVIF 设备未上报 PTZ 服务地址，不支持云台控制: " + deviceIdentification);
            }
            if (StrUtil.isBlank(profileToken)) {
                throw BizException.wrap("该 ONVIF 设备缺少 PTZ Profile Token: " + deviceIdentification);
            }
            return ptzServiceUrl;
        }

        /**
         * 取事件服务地址，未上报时说清楚。设备不支持 Events 服务就订阅不了告警。
         *
         * @param deviceIdentification 设备标识，用于异常文案
         * @return 事件服务地址
         */
        public String requireEventServiceUrl(String deviceIdentification) {
            if (StrUtil.isBlank(eventServiceUrl)) {
                throw BizException.wrap("该 ONVIF 设备未上报事件服务地址，不支持告警订阅: " + deviceIdentification);
            }
            return eventServiceUrl;
        }

        /**
         * 取录像检索服务地址，设备不支持 Profile G 时抛错。
         *
         * @param deviceIdentification 设备标识
         * @return 检索服务地址
         */
        public String requireSearchServiceUrl(String deviceIdentification) {
            if (searchServiceUrl == null || searchServiceUrl.isBlank()) {
                throw BizException.wrap("设备未提供 ONVIF 录像检索服务（Profile G），无法查询设备端录像: "
                        + deviceIdentification);
            }
            return searchServiceUrl;
        }

        /**
         * 取录像回放服务地址，设备不支持 Profile G 回放时抛错。
         *
         * @param deviceIdentification 设备标识
         * @return 回放服务地址
         */
        public String requireReplayServiceUrl(String deviceIdentification) {
            if (replayServiceUrl == null || replayServiceUrl.isBlank()) {
                throw BizException.wrap("设备未提供 ONVIF 录像回放服务（Profile G），无法从设备起播: "
                        + deviceIdentification);
            }
            return replayServiceUrl;
        }

        /**
         * 取媒体服务地址，未上报时说清楚。
         *
         * @param deviceIdentification 设备标识，用于异常文案
         * @return 媒体服务地址
         */
        public String requireMediaServiceUrl(String deviceIdentification) {
            if (StrUtil.isBlank(mediaServiceUrl)) {
                throw BizException.wrap("该 ONVIF 设备未上报媒体服务地址: " + deviceIdentification);
            }
            return mediaServiceUrl;
        }

        /**
         * 取设备服务地址。导入时一定写入过，缺失说明配置被改坏了。
         *
         * @param deviceIdentification 设备标识，用于异常文案
         * @return 设备服务地址
         */
        public String requireDeviceServiceUrl(String deviceIdentification) {
            if (StrUtil.isBlank(deviceServiceUrl)) {
                throw BizException.wrap("该 ONVIF 设备缺少设备服务地址，请重新走 ONVIF 导入: " + deviceIdentification);
            }
            return deviceServiceUrl;
        }
    }

    /**
     * 解析设备的 ONVIF 服务地址与凭据。
     *
     * @param deviceIdentification 设备标识
     * @return ONVIF 服务地址集合
     */
    public OnvifEndpoint resolve(String deviceIdentification) {
        VideoDeviceResultVO device = Optional.ofNullable(
                        videoDeviceService.getByDeviceIdentification(deviceIdentification))
                .orElseThrow(() -> BizException.wrap("ONVIF 设备不存在: " + deviceIdentification));
        OnvifDeviceConfig config = Optional.ofNullable(device.getProtocolConfig())
                .map(VideoDeviceProtocolConfig::getOnvif)
                .orElseThrow(() -> BizException.wrap(
                        "设备缺少 ONVIF 协议配置，请重新走 ONVIF 导入: " + deviceIdentification));
        return new OnvifEndpoint(config.getDeviceServiceUrl(), config.getMediaServiceUrl(),
                config.getPtzServiceUrl(), config.getEventServiceUrl(), config.getSearchServiceUrl(),
                config.getReplayServiceUrl(), config.getPtzProfileToken(),
                config.getUsername(), device.getAuthSecret());
    }
}
