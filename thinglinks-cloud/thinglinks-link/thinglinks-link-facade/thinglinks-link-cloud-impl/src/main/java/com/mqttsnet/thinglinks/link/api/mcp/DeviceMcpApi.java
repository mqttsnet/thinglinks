package com.mqttsnet.thinglinks.link.api.mcp;

import com.mqttsnet.thinglinks.device.vo.result.DeviceLocationMcpResultVO;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.device.vo.result.DeviceCommandMcpResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceComparisonResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceDetailsResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceMcpResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceMetricStatsResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceShadowMcpResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceTimeseriesResultVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;

import java.util.List;

/**
 * 设备-MCP 接口。对应 {@code DeviceMcpInnerController}。
 *
 * @author mqttsnet
 * @date 2026-08-18
 */
@HttpExchange("/inner/mcp/device")
public interface DeviceMcpApi {

    @Operation(summary = "MCP设备详情")
    @GetExchange(url = "/getDevice")
    R<DeviceDetailsResultVO> getDevice(
            @Parameter(description = "设备标识", required = true) @RequestParam("deviceIdentification") String deviceIdentification);

    @Operation(summary = "MCP设备清单")
    @GetExchange(url = "/listDevices")
    R<List<DeviceMcpResultVO>> listDevices(
            @RequestParam(value = "productIdentification", required = false) String productIdentification,
            @RequestParam(value = "groupId", required = false) Long groupId,
            @RequestParam(value = "connectStatus", required = false) Integer connectStatus,
            @RequestParam(value = "limit", required = false) Integer limit);

    @Operation(summary = "MCP设备命令历史")
    @GetExchange(url = "/listDeviceCommands")
    R<List<DeviceCommandMcpResultVO>> listDeviceCommands(
            @RequestParam("deviceIdentification") String deviceIdentification,
            @RequestParam(value = "status", required = false) Integer status,
            @RequestParam(value = "limit", required = false) Integer limit);

    @Operation(summary = "MCP设备影子快照")
    @GetExchange(url = "/getDeviceShadowSnapshot")
    R<DeviceShadowMcpResultVO> getDeviceShadowSnapshot(
            @RequestParam("deviceIdentification") String deviceIdentification,
            @RequestParam(value = "serviceCode", required = false) String serviceCode,
            @RequestParam(value = "startTime", required = false) Long startTime,
            @RequestParam(value = "endTime", required = false) Long endTime);

    @Operation(summary = "MCP设备时序数据")
    @GetExchange(url = "/queryTimeseries")
    R<DeviceTimeseriesResultVO> queryTimeseries(
            @RequestParam("deviceIdentification") String deviceIdentification,
            @RequestParam(value = "serviceCode", required = false) String serviceCode,
            @RequestParam(value = "propertyCodes", required = false) List<String> propertyCodes,
            @RequestParam("startTime") Long startTime,
            @RequestParam("endTime") Long endTime,
            @RequestParam(value = "maxPoints", required = false) Integer maxPoints,
            @RequestParam(value = "raw", required = false) Boolean raw);

    @Operation(summary = "MCP属性区间统计")
    @GetExchange(url = "/queryMetricStats")
    R<DeviceMetricStatsResultVO> queryMetricStats(
            @RequestParam("deviceIdentification") String deviceIdentification,
            @RequestParam(value = "serviceCode", required = false) String serviceCode,
            @RequestParam(value = "propertyCodes", required = false) List<String> propertyCodes,
            @RequestParam("startTime") Long startTime,
            @RequestParam("endTime") Long endTime);

    @Operation(summary = "MCP多设备横向对比")
    @GetExchange(url = "/compareDevices")
    R<DeviceComparisonResultVO> compareDevices(
            @RequestParam("deviceIdentifications") List<String> deviceIdentifications,
            @RequestParam(value = "serviceCode", required = false) String serviceCode,
            @RequestParam("propertyCode") String propertyCode,
            @RequestParam("startTime") Long startTime,
            @RequestParam("endTime") Long endTime);

    @Operation(summary = "MCP设备位置")
    @GetExchange(url = "/listDeviceLocations")
    R<List<DeviceLocationMcpResultVO>> listDeviceLocations(
            @RequestParam(value = "deviceIdentifications", required = false) String deviceIdentifications,
            @RequestParam(value = "provinceCode", required = false) String provinceCode,
            @RequestParam(value = "cityCode", required = false) String cityCode,
            @RequestParam(value = "regionCode", required = false) String regionCode,
            @RequestParam(value = "limit", required = false) Integer limit);

}
