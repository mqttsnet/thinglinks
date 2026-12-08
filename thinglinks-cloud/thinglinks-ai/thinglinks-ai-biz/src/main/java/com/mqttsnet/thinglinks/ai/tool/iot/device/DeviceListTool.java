package com.mqttsnet.thinglinks.ai.tool.iot.device;

import com.mqttsnet.thinglinks.ai.tool.ToolErrors;
import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.ai.vo.result.DeviceListResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceMcpResultVO;
import com.mqttsnet.thinglinks.link.facade.DeviceMcpFacade;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * 设备清单。取数走 {@link DeviceMcpFacade#listDevices}，
 * 底层为 {@code /inner/mcp/device}。
 *
 * <p><b>这是全套工具里唯一一个不给设备标识就能拉数据的入口。</b>其余设备类工具都要先有
 * deviceIdentification，本工具是「从零开始找设备」的那一步。因此两件事是硬约束：
 * <ol>
 * <li>条数上限。一个租户几千台设备全回给模型，既读不完也会把上下文占满。</li>
 * <li>凭据零返回。源 {@code DeviceResultVO} 带着 password / encryptKey / encryptVector /
 * signKey / certSerialNumber，link 侧的转换器逐字段列举而不是整体 copy，
 * 让「漏掉凭据」成为默认行为——用 copy 的话，源 VO 哪天加个敏感字段就自动泄出去了。</li>
 * </ol>
 *
 * <p>{@code truncated} 为 true 时<b>不能回答「一共有多少台设备」</b>，也不能断定某台设备不存在。
 * 这两个误读都很自然，所以在返回值与描述里都写死。
 *
 * <p><b>没有按设备名筛选的入参，这是数据模型决定的而不是漏了。</b>{@code device_name} 是加密列
 * （{@code Device} 上带 {@code EncryptTypeHandler}），库里存密文；而 typeHandler 只对实体操作生效、
 * 对 wrapper 条件无效，传明文一行都匹配不到，改成 like 也没用——密文不保留子串。
 * 与其留一个「传了不报错但恒为空」的参数骗模型，不如不提供：
 * 模型拿不到结果会去用 productIdentification 缩范围，而不是反复换关键字试。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DeviceListTool {

    private static final int DEFAULT_LIMIT = 20;
    private static final int MAX_LIMIT = 200;

    private final DeviceMcpFacade deviceMcpFacade;

    /**
     * @param productIdentification 产品标识，可空
     * @param groupId               设备分组ID，可空
     * @param connectStatus         连接状态，可空
     * @param limit                 返回条数上限，可空
     */
    public DeviceListResultVO listDevices(String productIdentification, Long groupId,
                                          Integer connectStatus, Integer limit) {
        Long tenantId = ContextUtil.getTenantId();
        ArgumentAssert.notNull(tenantId, "无法获取当前租户");

        int normalizedLimit = limit == null || limit <= 0 ? DEFAULT_LIMIT : Math.min(limit, MAX_LIMIT);

        R<List<DeviceMcpResultVO>> result = deviceMcpFacade.listDevices(
                productIdentification, groupId, connectStatus, normalizedLimit);
        if (result.getCode() == R.TIMEOUT_CODE) {
            throw ToolErrors.downstreamUnavailable("设备服务");
        }
        if (!result.getIsSuccess()) {
            throw BizException.wrap(StrUtil.blankToDefault(result.getMsg(), "查询设备清单失败，请稍后重试"));
        }
        List<DeviceMcpResultVO> source = Optional.ofNullable(result.getData())
                .orElseGet(Collections::emptyList);
        // 下游多取一条用于判断截断，这里据此设标记并裁回上限
        // 截断判断用下游分页的真实 total，不是「返回条数是否超过 limit」——
        // 下游已改为按 limit 取数，那个比较永远为 false，truncated 会恒假
        long matched = source.stream().findFirst()
                .map(DeviceMcpResultVO::getTotal)
                .filter(Objects::nonNull)
                .orElse((long) source.size());
        List<DeviceMcpResultVO> kept = source;
        boolean truncated = matched > kept.size();

        List<DeviceListResultVO.Device> devices = kept.stream()
                .filter(Objects::nonNull)
                .map(DeviceListTool::toDevice)
                .toList();

        log.info("[ai-mcp] listDevices tenantId={} productIdentification={} groupId={} connectStatus={} devices={} matched={} truncated={}",
                tenantId, productIdentification, groupId, connectStatus, devices.size(), matched, truncated);

        return DeviceListResultVO.builder()
                .productIdentification(productIdentification)
                .groupId(groupId)
                .connectStatus(connectStatus)
                .total(devices.size())
                .truncated(truncated)
                .matched(matched)
                .devices(devices)
                .build();
    }

    private static DeviceListResultVO.Device toDevice(DeviceMcpResultVO device) {
        return DeviceListResultVO.Device.builder()
                .deviceIdentification(device.getDeviceIdentification())
                .deviceName(device.getDeviceName())
                .productIdentification(device.getProductIdentification())
                .deviceStatus(device.getDeviceStatus())
                .deviceStatusDesc(device.getDeviceStatusDesc())
                .connectStatus(device.getConnectStatus())
                .connectStatusDesc(device.getConnectStatusDesc())
                .nodeTypeDesc(device.getNodeTypeDesc())
                .lastHeartbeatTime(device.getLastHeartbeatTime())
                .gatewayId(device.getGatewayId())
                .deviceTags(device.getDeviceTags())
                .build();
    }
}
