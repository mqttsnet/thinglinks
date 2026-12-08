package com.mqttsnet.thinglinks.video.gb28181.protocol;

import com.mqttsnet.thinglinks.video.enumeration.gb28181.GbProtocolVersionEnum;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * GB28181 设备协议版本的集中解析入口。
 */
@Component
@RequiredArgsConstructor
public class GbProtocolVersionResolver {

    private final GbProtocolAdapterFactory factory;

    /**
     * 按设备配置解析协议版本，缺失、空白或未知值均回退到平台默认版本。
     *
     * @param device 设备信息，可为 null
     * @return 设备版本或 {@link GbProtocolVersionEnum#DEFAULT}
     */
    public GbProtocolVersionEnum resolveVersion(VideoDeviceResultVO device) {
        if (device == null || device.getProtocolConfig() == null) {
            return GbProtocolVersionEnum.DEFAULT;
        }
        String version = device.getProtocolConfig().gb28181OrDefault().getGbVersion();
        return GbProtocolVersionEnum.fromValueOrDefault(version);
    }

    /**
     * 按设备直接解析协议适配器，业务调用方统一使用此入口。
     *
     * @param device 设备信息，可为 null
     * @return 已注册的版本适配器
     */
    public GbProtocolAdapter resolveAdapter(VideoDeviceResultVO device) {
        return factory.getAdapterOrDefault(resolveVersion(device));
    }
}
