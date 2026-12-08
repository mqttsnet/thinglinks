package com.mqttsnet.thinglinks.ai.tool.iot.device;

import com.mqttsnet.thinglinks.ai.tool.ToolErrors;
import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.ai.vo.result.DeviceGroupsResultVO;
import com.mqttsnet.thinglinks.device.vo.result.group.DeviceGroupMcpResultVO;
import com.mqttsnet.thinglinks.link.facade.DeviceOpenInnerFacade;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * 设备分组清单。取数走 {@link DeviceOpenInnerFacade#listDeviceGroupsByNorthbound}，
 * 底层为 {@code /inner/deviceOpen}。
 *
 * <p><b>这个工具存在的理由是「怎么选中一批设备」。</b>设备名是加密列不可搜，
 * {@code list_devices} 只剩产品与连接状态两个太粗的维度，分组是把
 * 「xx 车间那批设备」变成可查询条件的唯一途径——所以它与 {@code list_devices}
 * 的 {@code groupId} 入参是成对使用的。
 *
 * <p>分组名同样是加密列（{@code group_name} 上带 EncryptTypeHandler），只能读不能筛。
 * 所以这里不提供按名称筛选的入参，要找某个名字的分组得把清单拉回来自己认。
 *
 * <p>扁平返回带 {@code parentId}，不返回嵌套 children：分组树套进 JSON 后模型很难稳定读取。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DeviceGroupTool {

    private static final int DEFAULT_LIMIT = 50;
    private static final int MAX_LIMIT = 200;

    private final DeviceOpenInnerFacade deviceOpenInnerFacade;

    /**
     * @param type  分组类型，可空
     * @param state 是否启用，可空
     * @param limit 返回条数上限，可空
     */
    public DeviceGroupsResultVO listDeviceGroups(Integer type, Boolean state, Integer limit) {
        Long tenantId = ContextUtil.getTenantId();
        ArgumentAssert.notNull(tenantId, "无法获取当前租户");

        int normalizedLimit = limit == null || limit <= 0 ? DEFAULT_LIMIT : Math.min(limit, MAX_LIMIT);

        R<List<DeviceGroupMcpResultVO>> result =
                deviceOpenInnerFacade.listDeviceGroupsByNorthbound(type, state, normalizedLimit);
        if (result.getCode() == R.TIMEOUT_CODE) {
            throw ToolErrors.downstreamUnavailable("设备服务");
        }
        if (!result.getIsSuccess()) {
            throw BizException.wrap(StrUtil.blankToDefault(result.getMsg(), "查询设备分组清单失败，请稍后重试"));
        }
        List<DeviceGroupMcpResultVO> source = Optional.ofNullable(result.getData())
                .orElseGet(Collections::emptyList);
        // 下游多取一条用于判断截断，这里据此设标记并裁回上限
        boolean truncated = source.size() > normalizedLimit;
        List<DeviceGroupMcpResultVO> kept = truncated ? source.subList(0, normalizedLimit) : source;

        List<DeviceGroupsResultVO.Group> groups = kept.stream()
                .filter(Objects::nonNull)
                .map(DeviceGroupTool::toGroup)
                .toList();

        log.info("[ai-mcp] listDeviceGroups tenantId={} type={} state={} groups={} truncated={}",
                tenantId, type, state, groups.size(), truncated);

        return DeviceGroupsResultVO.builder()
                .type(type)
                .state(state)
                .total(groups.size())
                .truncated(truncated)
                .groups(groups)
                .build();
    }

    private static DeviceGroupsResultVO.Group toGroup(DeviceGroupMcpResultVO group) {
        return DeviceGroupsResultVO.Group.builder()
                .groupId(group.getGroupId())
                .groupName(group.getGroupName())
                .parentId(group.getParentId())
                .typeDesc(group.getTypeDesc())
                .state(group.getState())
                .deviceCount(group.getDeviceCount())
                .description(group.getDescription())
                .build();
    }
}
