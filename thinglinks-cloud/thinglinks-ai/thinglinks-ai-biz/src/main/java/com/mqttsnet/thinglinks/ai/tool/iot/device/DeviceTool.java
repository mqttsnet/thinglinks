package com.mqttsnet.thinglinks.ai.tool.iot.device;

import com.mqttsnet.thinglinks.ai.tool.ToolErrors;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.ai.vo.result.DeviceDetailResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceDetailsResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceResultVO;
import com.mqttsnet.thinglinks.link.facade.DeviceMcpFacade;
import com.mqttsnet.thinglinks.product.vo.result.ProductResultVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.List;
import java.util.Optional;

/**
 * 设备详情查询。取数走 {@link DeviceMcpFacade#getDevice}，
 * 底层为 {@code /inner/mcp/device}。
 *
 * <p><b>本服务第一个由模型指定查询目标的工具。</b>可见范围是<b>当前租户内的全部设备</b>：
 * 跨租户由数据源切换保证查不到，租户内不再按组织收窄——组织级数据权限拦截器对 MCP 请求本就不生效
 * （工具开发规则第 2.3 条），而未挂组织是常态，按组织收窄会让这类用户一台设备都查不到。
 * 同一批 facade 方法在北向 API 上已按同样的租户级范围开放给第三方集成商，此处未放大暴露面。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DeviceTool {

    /**
     * 子设备标识返回上限。网关下挂几百个子设备是常态，全列出来会挤爆上下文
     */
    private static final int MAX_SUB_DEVICES = 50;

    private final DeviceMcpFacade deviceMcpFacade;

    public DeviceDetailResultVO getDevice(String deviceIdentification) {
        Long tenantId = ContextUtil.getTenantId();
        ArgumentAssert.notNull(tenantId, "无法获取当前租户");
        ArgumentAssert.notEmpty(deviceIdentification, "设备标识不能为空");

        R<DeviceDetailsResultVO> result = deviceMcpFacade.getDevice(deviceIdentification);
        if (result.getCode() == R.TIMEOUT_CODE) {
            throw ToolErrors.downstreamUnavailable("设备服务");
        }
        DeviceDetailsResultVO device = result.getData();
        if (device == null) {
            // 查不到与「在别的租户下」在这里是同一件事：切库之后就不存在跨租户可见性，
            // 因此不区分两者，也不透露标识是否被占用
            throw BizException.wrap("未找到设备 " + deviceIdentification + "，请确认设备标识是否正确");
        }

        List<String> subDevices = Optional.ofNullable(device.getSubDeviceResultVOList())
                .orElse(Collections.emptyList())
                .stream()
                .map(DeviceResultVO::getDeviceIdentification)
                .limit(MAX_SUB_DEVICES)
                .toList();
        int subDeviceCount = Optional.ofNullable(device.getSubDeviceResultVOList())
                .map(List::size).orElse(0);

        log.info("[ai-mcp] getDevice tenantId={} deviceIdentification={} subDevices={}",
                tenantId, deviceIdentification, subDeviceCount);

        return DeviceDetailResultVO.builder()
                .deviceIdentification(device.getDeviceIdentification())
                .deviceName(device.getDeviceName())
                .description(device.getDescription())
                .productIdentification(device.getProductIdentification())
                .productName(Optional.ofNullable(device.getProductResultVO())
                        .map(ProductResultVO::getProductName).orElse(null))
                .boundProductVersionNo(device.getBoundProductVersionNo())
                .deviceStatus(device.getDeviceStatus())
                .connectStatus(device.getConnectStatus())
                .lastHeartbeatTime(device.getLastHeartbeatTime())
                .nodeType(device.getNodeType())
                .gatewayId(device.getGatewayId())
                .swVersion(device.getSwVersion())
                .fwVersion(device.getFwVersion())
                .deviceSdkVersion(device.getDeviceSdkVersion())
                .deviceTags(device.getDeviceTags())
                .subDeviceCount(subDeviceCount)
                .subDeviceIdentifications(subDevices)
                .build();
    }
}
