package com.mqttsnet.thinglinks.converter;

import com.mqttsnet.thinglinks.device.vo.result.DeviceLocationMcpResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceLocationResultVO;

/**
 * 设备位置的 MCP 出参裁剪。
 *
 * <p>去掉的是主键 {@code id}：位置记录的自增主键对调用方没有意义，
 * 关联设备一律用 {@code deviceIdentification}，多带一个 id 只会诱导按它去查别的接口。
 *
 * <p>经纬度不做任何取整或格式化，理由见 {@link DeviceLocationMcpResultVO}。
 *
 * @author mqttsnet
 * @date 2026-08-19
 */
public class DeviceLocationMcpConverter {

    private DeviceLocationMcpConverter() {
    }

    public static DeviceLocationMcpResultVO toMcp(DeviceLocationResultVO location) {
        if (location == null) {
            return null;
        }
        return DeviceLocationMcpResultVO.builder()
                .deviceIdentification(location.getDeviceIdentification())
                .latitude(location.getLatitude())
                .longitude(location.getLongitude())
                .fullName(location.getFullName())
                .provinceCode(location.getProvinceCode())
                .cityCode(location.getCityCode())
                .regionCode(location.getRegionCode())
                .remark(location.getRemark())
                .build();
    }
}
