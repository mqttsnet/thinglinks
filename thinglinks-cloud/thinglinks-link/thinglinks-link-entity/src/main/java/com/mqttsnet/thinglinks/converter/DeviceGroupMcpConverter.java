package com.mqttsnet.thinglinks.converter;

import com.mqttsnet.thinglinks.device.vo.result.group.DeviceGroupMcpResultVO;
import com.mqttsnet.thinglinks.device.vo.result.group.DeviceGroupResultVO;

import java.util.Map;
import java.util.Optional;

/**
 * Description:
 * 设备分组 MCP 出参转换器。
 *
 * <p>白名单裁剪集中在这里，Service 只取数。
 * <b>加字段前想清楚：这里的每个字段都会原样发给大模型，并进入对话记录与第三方客户端。</b>
 *
 * <p>{@code appId}、{@code createdOrgId}、{@code createdBy}、{@code updatedBy} 与 {@code remark}
 * 刻意不带出来：都是平台内部标识或运维备注，对「这组有哪些设备」没有帮助。
 *
 * <p>源 {@code DeviceGroupResultVO} 实现了 {@code EchoVO}，字典回显会写进 {@code echoMap}
 * 而<b>保留原字段</b>，所以这里另立 {@code typeDesc} 装编码字符串，由 {@code @Echo} 就地替换。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026/8/17
 */
public class DeviceGroupMcpConverter {

    private DeviceGroupMcpConverter() {
    }

    /**
     * @param group       分组
     * @param deviceCount 组内设备数映射，缺失即视为空分组
     */
    public static DeviceGroupMcpResultVO toMcp(DeviceGroupResultVO group, Map<Long, Long> deviceCount) {
        if (group == null) {
            return null;
        }
        return DeviceGroupMcpResultVO.builder()
                .groupId(group.getId())
                .groupName(group.getGroupName())
                .parentId(group.getParentId())
                .type(group.getType())
                .typeDesc(code(group.getType()))
                .state(group.getState())
                // 查不到成员就是 0：空分组是有意义的结论，不该留 null 让模型以为「没查到」
                .deviceCount(Optional.ofNullable(deviceCount)
                        .map(counts -> counts.get(group.getId()))
                        .orElse(0L))
                .description(group.getDescription())
                .build();
    }

    /** {@code *Desc} 字段回显前装编码字符串，由 {@code @Echo} 就地替换成字典名称 */
    private static String code(Integer value) {
        return value == null ? null : String.valueOf(value);
    }
}
