package com.mqttsnet.thinglinks.link.facade.impl;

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
import com.mqttsnet.thinglinks.link.facade.DeviceMcpFacade;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 设备-MCP 远程实现。
 *
 * @author mqttsnet
 * @date 2026-08-18
 */
@Service
public class DeviceMcpFacadeImpl implements DeviceMcpFacade {

    @Autowired
    @Lazy
    private DeviceMcpApi deviceMcpApi;

    @Override
    public R<DeviceDetailsResultVO> getDevice(String deviceIdentification) {
        return deviceMcpApi.getDevice(deviceIdentification);
    }

    @Override
    public R<List<DeviceMcpResultVO>> listDevices(String productIdentification, Long groupId,
                                                   Integer connectStatus, Integer limit) {
        return deviceMcpApi.listDevices(productIdentification, groupId, connectStatus, limit);
    }

    @Override
    public R<List<DeviceCommandMcpResultVO>> listDeviceCommands(String deviceIdentification, Integer status, Integer limit) {
        return deviceMcpApi.listDeviceCommands(deviceIdentification, status, limit);
    }

    @Override
    public R<DeviceShadowMcpResultVO> getDeviceShadowSnapshot(String deviceIdentification, String serviceCode,
                                                               Long startTime, Long endTime) {
        return deviceMcpApi.getDeviceShadowSnapshot(deviceIdentification, serviceCode, startTime, endTime);
    }

    @Override
    public R<DeviceTimeseriesResultVO> queryTimeseries(String deviceIdentification, String serviceCode,
                                                        List<String> propertyCodes, Long startTime, Long endTime,
                                                        Integer maxPoints, Boolean raw) {
        return deviceMcpApi.queryTimeseries(deviceIdentification, serviceCode, propertyCodes,
                startTime, endTime, maxPoints, raw);
    }

    @Override
    public R<DeviceMetricStatsResultVO> queryMetricStats(String deviceIdentification, String serviceCode,
                                                          List<String> propertyCodes, Long startTime, Long endTime) {
        return deviceMcpApi.queryMetricStats(deviceIdentification, serviceCode, propertyCodes, startTime, endTime);
    }

    @Override
    public R<DeviceComparisonResultVO> compareDevices(List<String> deviceIdentifications, String serviceCode,
                                                       String propertyCode, Long startTime, Long endTime) {
        return deviceMcpApi.compareDevices(deviceIdentifications, serviceCode, propertyCode, startTime, endTime);
    }

    @Override
    public R<List<DeviceLocationMcpResultVO>> listDeviceLocations(String deviceIdentifications, String provinceCode,
                                                                  String cityCode, String regionCode, Integer limit) {
        return deviceMcpApi.listDeviceLocations(deviceIdentifications, provinceCode, cityCode, regionCode, limit);
    }

}
