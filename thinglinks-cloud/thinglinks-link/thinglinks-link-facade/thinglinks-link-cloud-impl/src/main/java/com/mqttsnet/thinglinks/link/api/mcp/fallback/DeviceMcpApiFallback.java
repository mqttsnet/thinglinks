package com.mqttsnet.thinglinks.link.api.mcp.fallback;

import com.mqttsnet.thinglinks.device.vo.result.DeviceLocationMcpResultVO;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.device.vo.result.DeviceCommandMcpResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceComparisonResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceDetailsResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceMcpResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceMetricStatsResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceShadowMcpResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceTimeseriesResultVO;
import com.mqttsnet.thinglinks.link.api.mcp.DeviceMcpApi;

import java.util.List;

/**
 * 设备 MCP 接口熔断。
 *
 * <p>一律返回 {@code R.timeout()}：调用方据此报「服务暂时不可用，请稍后重试」，
 * 而不是把链路故障讲成「查不到数据」——后者会让模型断言设备没有数据。
 *
 * @author mqttsnet
 * @date 2026-08-18
 */
public class DeviceMcpApiFallback implements DeviceMcpApi {

    @Override
    public R<DeviceDetailsResultVO> getDevice(String deviceIdentification) {
        return R.timeout();
    }

    @Override
    public R<List<DeviceMcpResultVO>> listDevices(String productIdentification, Long groupId,
                                                   Integer connectStatus, Integer limit) {
        return R.timeout();
    }

    @Override
    public R<List<DeviceCommandMcpResultVO>> listDeviceCommands(String deviceIdentification, Integer status, Integer limit) {
        return R.timeout();
    }

    @Override
    public R<DeviceShadowMcpResultVO> getDeviceShadowSnapshot(String deviceIdentification, String serviceCode,
                                                               Long startTime, Long endTime) {
        return R.timeout();
    }

    @Override
    public R<DeviceTimeseriesResultVO> queryTimeseries(String deviceIdentification, String serviceCode,
                                                        List<String> propertyCodes, Long startTime, Long endTime,
                                                        Integer maxPoints, Boolean raw) {
        return R.timeout();
    }

    @Override
    public R<DeviceMetricStatsResultVO> queryMetricStats(String deviceIdentification, String serviceCode,
                                                          List<String> propertyCodes, Long startTime, Long endTime) {
        return R.timeout();
    }

    @Override
    public R<DeviceComparisonResultVO> compareDevices(List<String> deviceIdentifications, String serviceCode,
                                                       String propertyCode, Long startTime, Long endTime) {
        return R.timeout();
    }

    @Override
    public R<List<DeviceLocationMcpResultVO>> listDeviceLocations(String deviceIdentifications, String provinceCode,
                                                                  String cityCode, String regionCode, Integer limit) {
        return R.timeout();
    }

}
