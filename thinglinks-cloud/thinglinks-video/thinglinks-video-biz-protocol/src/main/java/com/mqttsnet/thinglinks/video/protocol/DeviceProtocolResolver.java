package com.mqttsnet.thinglinks.video.protocol;

import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 按持久化设备信息解析接入协议。
 */
@Component
@RequiredArgsConstructor
public class DeviceProtocolResolver {

    private final VideoDeviceService videoDeviceService;
    private final DeviceAccessProtocolFactory deviceAccessProtocolFactory;

    /**
     * 查询设备并解析协议。历史设备缺失接入协议时由工厂兼容回退到 GB28181。
     *
     * @param deviceIdentification 设备标识
     * @return 已注册的接入协议实现
     * @throws BizException 设备不存在或协议无效时抛出
     */
    public DeviceAccessProtocol resolve(String deviceIdentification) {
        VideoDeviceResultVO device = videoDeviceService.getByDeviceIdentification(deviceIdentification);
        if (device == null) {
            throw BizException.wrap("设备不存在: " + deviceIdentification);
        }
        return resolve(device);
    }

    /**
     * 用已经查出来的设备解析协议，不再回查一次库。
     *
     * <p>给已经做过权限校验的调用方用：那一步为了带数据范围已经查过设备了，
     * 再走 {@link #resolve(String)} 会对同一行发第二条 SQL，而且第二条不带数据范围——
     * 既浪费也让"到底以哪一次查到的为准"变得含糊。</p>
     *
     * @param device 已查出的设备
     * @return 已注册的接入协议实现
     */
    public DeviceAccessProtocol resolve(VideoDeviceResultVO device) {
        if (device == null) {
            throw BizException.wrap("设备不存在");
        }
        return deviceAccessProtocolFactory.getProtocolOrDefault(device.getAccessProtocol());
    }
}
