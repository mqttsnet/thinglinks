package com.mqttsnet.thinglinks.converter;

import com.mqttsnet.thinglinks.device.vo.result.DeviceMcpResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceResultVO;

/**
 * Description:
 * 设备清单 MCP 出参转换器。
 *
 * <p>白名单裁剪集中在这里，Service 只取数。
 * <b>加字段前想清楚：这里的每个字段都会原样发给大模型，并进入对话记录与第三方客户端。</b>
 *
 * <p>源 {@code DeviceResultVO} 里带着 {@code password} / {@code encryptKey} /
 * {@code encryptVector} / {@code signKey} / {@code certSerialNumber} / {@code userName}——
 * 全是设备接入凭据。<b>这里逐字段列举而不是 BeanUtil.copy，就是为了让漏掉凭据成为默认行为</b>：
 * copy 一写，源 VO 哪天加个敏感字段就自动泄出去了。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026/8/17
 */
public class DeviceMcpConverter {

    private DeviceMcpConverter() {
    }

    public static DeviceMcpResultVO toMcp(DeviceResultVO device) {
        if (device == null) {
            return null;
        }
        return DeviceMcpResultVO.builder()
                .deviceIdentification(device.getDeviceIdentification())
                .deviceName(device.getDeviceName())
                .productIdentification(device.getProductIdentification())
                .deviceStatus(device.getDeviceStatus())
                .deviceStatusDesc(code(device.getDeviceStatus()))
                .connectStatus(device.getConnectStatus())
                .connectStatusDesc(code(device.getConnectStatus()))
                .nodeType(device.getNodeType())
                .nodeTypeDesc(code(device.getNodeType()))
                .lastHeartbeatTime(device.getLastHeartbeatTime())
                .gatewayId(device.getGatewayId())
                .deviceTags(device.getDeviceTags())
                .createdTime(device.getCreatedTime())
                .build();
    }

    /** {@code *Desc} 字段回显前装编码字符串，由 {@code @Echo} 就地替换成字典名称 */
    private static String code(Integer value) {
        return value == null ? null : String.valueOf(value);
    }
}
