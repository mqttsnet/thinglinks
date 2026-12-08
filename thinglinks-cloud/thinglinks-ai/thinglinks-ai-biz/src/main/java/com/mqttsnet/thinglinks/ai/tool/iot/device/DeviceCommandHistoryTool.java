package com.mqttsnet.thinglinks.ai.tool.iot.device;

import com.mqttsnet.thinglinks.ai.tool.ToolErrors;
import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.ai.vo.result.DeviceCommandHistoryResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceCommandMcpResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceDetailsResultVO;
import com.mqttsnet.thinglinks.link.facade.DeviceMcpFacade;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * 设备命令历史。取数走 {@link DeviceMcpFacade#listDeviceCommands}，
 * 底层为 {@code /inner/mcp/device}。
 *
 * <p><b>只读历史，不是下发入口。</b>{@code issueCommands} 就在同一个 inner controller 里，
 * 但那条路不对 MCP 开放——本服务是只读诊断入口，读到「发过什么」不等于能「再发一次」。
 * 用户要求下发命令时直接说明做不到，不要试图用别的工具绕。
 *
 * <p>诊断价值在两个时间的差：{@code issuedTime} 是平台发出的时刻，
 * {@code respondedTime} 是状态最后更新的时刻。后者为空说明设备一直没回应，
 * 这比命令状态本身更能说明「设备是不是真的收到了」。
 *
 * <p>查历史前先查一次设备详情，理由与 {@code get_device_shadow} 一致：
 * 一是确认设备存在且在数据范围内，二是顺带拿到设备名让返回值可读。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DeviceCommandHistoryTool {

    private static final int DEFAULT_LIMIT = 20;
    private static final int MAX_LIMIT = 100;

    private final DeviceMcpFacade deviceMcpFacade;

    /**
     * @param deviceIdentification 设备标识
     * @param status               命令状态，可空
     * @param limit                返回条数上限，可空
     */
    public DeviceCommandHistoryResultVO getCommandHistory(String deviceIdentification, Integer status, Integer limit) {
        Long tenantId = ContextUtil.getTenantId();
        ArgumentAssert.notNull(tenantId, "无法获取当前租户");
        ArgumentAssert.notEmpty(deviceIdentification, "设备标识不能为空");

        R<DeviceDetailsResultVO> deviceResult = deviceMcpFacade
                .getDevice(deviceIdentification);
        if (deviceResult.getCode() == R.TIMEOUT_CODE) {
            throw ToolErrors.downstreamUnavailable("设备服务");
        }
        DeviceDetailsResultVO device = deviceResult.getData();
        if (device == null) {
            throw BizException.wrap("未找到设备 " + deviceIdentification + "，请确认设备标识是否正确，或该设备不在你的数据范围内");
        }

        int normalizedLimit = limit == null || limit <= 0 ? DEFAULT_LIMIT : Math.min(limit, MAX_LIMIT);

        R<List<DeviceCommandMcpResultVO>> result = deviceMcpFacade
                .listDeviceCommands(deviceIdentification, status, normalizedLimit);
        if (result.getCode() == R.TIMEOUT_CODE) {
            throw ToolErrors.downstreamUnavailable("设备服务");
        }
        if (!result.getIsSuccess()) {
            throw BizException.wrap(StrUtil.blankToDefault(result.getMsg(), "查询设备命令历史失败，请稍后重试"));
        }
        List<DeviceCommandMcpResultVO> source = Optional.ofNullable(result.getData())
                .orElseGet(Collections::emptyList);
        boolean truncated = source.size() > normalizedLimit;
        List<DeviceCommandMcpResultVO> kept = truncated ? source.subList(0, normalizedLimit) : source;

        List<DeviceCommandHistoryResultVO.Command> commands = kept.stream()
                .filter(Objects::nonNull)
                .map(DeviceCommandHistoryTool::toCommand)
                .toList();

        log.info("[ai-mcp] getCommandHistory tenantId={} deviceIdentification={} status={} commands={} truncated={}",
                tenantId, deviceIdentification, status, commands.size(), truncated);

        return DeviceCommandHistoryResultVO.builder()
                .deviceIdentification(deviceIdentification)
                .deviceName(device.getDeviceName())
                .total(commands.size())
                .truncated(truncated)
                .commands(commands)
                .build();
    }

    private static DeviceCommandHistoryResultVO.Command toCommand(DeviceCommandMcpResultVO command) {
        return DeviceCommandHistoryResultVO.Command.builder()
                .issuedTime(command.getCreatedTime())
                .respondedTime(command.getUpdatedTime())
                .commandIdentification(command.getCommandIdentification())
                .commandTypeDesc(command.getCommandTypeDesc())
                .statusDesc(command.getStatusDesc())
                .content(command.getContent())
                .contentTruncated(command.getContentTruncated())
                .remark(command.getRemark())
                .build();
    }
}
