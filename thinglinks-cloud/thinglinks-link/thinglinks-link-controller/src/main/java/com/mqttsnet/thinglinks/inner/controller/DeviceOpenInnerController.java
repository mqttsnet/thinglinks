package com.mqttsnet.thinglinks.inner.controller;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import cn.hutool.core.util.StrUtil;
import com.alibaba.fastjson2.JSON;
import com.mqttsnet.basic.annotation.log.WebLog;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.datascope.DataScopeHelper;
import com.mqttsnet.basic.context.ContextConstants;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.interfaces.echo.EchoService;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.device.entity.DeviceAction;
import com.mqttsnet.thinglinks.device.entity.DeviceCommand;
import com.mqttsnet.thinglinks.device.service.DeviceActionService;
import com.mqttsnet.thinglinks.device.service.DeviceCommandService;
import com.mqttsnet.thinglinks.device.service.DeviceService;
import com.mqttsnet.thinglinks.device.service.DeviceShadowService;
import com.mqttsnet.thinglinks.device.service.DeviceTimeseriesService;
import com.mqttsnet.basic.base.request.PageParams;
import com.mqttsnet.thinglinks.converter.DeviceCommandMcpConverter;
import com.mqttsnet.thinglinks.converter.DeviceGroupMcpConverter;
import com.mqttsnet.thinglinks.converter.DeviceMcpConverter;
import com.mqttsnet.thinglinks.device.service.group.DeviceGroupRelService;
import com.mqttsnet.thinglinks.device.service.group.DeviceGroupService;
import com.mqttsnet.thinglinks.device.vo.query.group.DeviceGroupPageQuery;
import com.mqttsnet.thinglinks.device.vo.result.group.DeviceGroupMcpResultVO;
import com.mqttsnet.thinglinks.device.vo.result.group.DeviceGroupResultVO;
import com.mqttsnet.thinglinks.device.vo.query.DeviceCommandPageQuery;
import com.mqttsnet.thinglinks.device.vo.query.DevicePageQuery;
import com.mqttsnet.thinglinks.device.vo.query.DeviceShadowPageQuery;
import com.mqttsnet.thinglinks.device.vo.query.DeviceTimeseriesQuery;
import com.mqttsnet.thinglinks.device.vo.result.DeviceDetailsResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceCommandMcpResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceMcpResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceTimeseriesResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceComparisonResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceMetricStatsResultVO;
import com.mqttsnet.thinglinks.device.vo.save.DeviceActionSaveVO;
import com.mqttsnet.thinglinks.device.vo.save.DeviceCommandSaveVO;
import com.mqttsnet.thinglinks.device.vo.save.DeviceSaveVO;
import com.mqttsnet.thinglinks.product.vo.result.ProductResultVO;
import com.mqttsnet.thinglinks.protocol.vo.param.DeviceCommandWrapperParam;
import com.mqttsnet.thinglinks.protocol.vo.param.TopoAddSubDeviceParam;
import com.mqttsnet.thinglinks.protocol.vo.param.TopoDeleteSubDeviceParam;
import com.mqttsnet.thinglinks.protocol.vo.param.TopoDeviceDataReportParam;
import com.mqttsnet.thinglinks.protocol.vo.param.TopoQueryDeviceParam;
import com.mqttsnet.thinglinks.protocol.vo.param.TopoUpdateSubDeviceStatusParam;
import com.mqttsnet.thinglinks.protocol.vo.result.DeviceCommandResultVO;
import com.mqttsnet.thinglinks.protocol.vo.result.TopoAddDeviceResultVO;
import com.mqttsnet.thinglinks.protocol.vo.result.TopoDeviceOperationResultVO;
import com.mqttsnet.thinglinks.protocol.vo.result.TopoQueryDeviceResultVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 设备相关内部接口（inner）
 * HTTP Interface 服务间 RPC(Nacos 直连、不过网关)：透传 TenantId、无需 Token；网关拒绝外部访问。
 *
 * @author mqttsnet
 * @date 2021-06-30
 * @create [2021-06-30] [mqttsnet]
 */
@Slf4j
@Validated
@RestController
@RequiredArgsConstructor
@RequestMapping("/inner/deviceOpen")
@Tag(name = "inner-设备相关API")
public class DeviceOpenInnerController {

    /** 设备清单条数的缺省值与硬上限。这是唯一不给设备标识就能拉数据的入口，上限是硬约束 */
    private static final int DEFAULT_DEVICE_LIMIT = 20;
    private static final int MAX_DEVICE_LIMIT = 200;

    /** 命令历史条数的缺省值与硬上限 */
    private static final int DEFAULT_COMMAND_LIMIT = 20;
    private static final int MAX_COMMAND_LIMIT = 100;
    private static final int DEFAULT_GROUP_LIMIT = 50;
    private static final int MAX_GROUP_LIMIT = 200;

    /**
     * 按分组筛设备时，单次能放进 IN 条件的成员上限。超了宁可报错也不截断：
     * 返回子集而不声明，会让「这组里没有异常设备」建立在不完整集合上。
     */
    private static final int MAX_GROUP_MEMBERS = 2000;

    @Autowired
    private DeviceService deviceService;

    @Autowired
    private DeviceActionService deviceActionService;

    @Autowired
    private DeviceCommandService deviceCommandService;

    @Autowired
    private DeviceShadowService deviceShadowService;

    @Autowired
    private DeviceTimeseriesService deviceTimeseriesService;

    @Autowired
    private DeviceGroupService deviceGroupService;

    @Autowired
    private DeviceGroupRelService deviceGroupRelService;

    @Autowired
    private EchoService echoService;


    /**
     * 修改设备连接状态
     *
     * @param clientIdentifier 客户端标识
     * @param connectionStatus 新连接状态值
     * @return 更新结果
     */
    @Operation(summary = "修改设备连接状态", description = "根据客户端标识修改设备连接状态")
    @PutMapping("/updateDeviceConnectionStatus/{clientIdentifier}")
    public R<Boolean> updateDeviceConnectionStatus(@Parameter(description = "设备ID", required = true) @PathVariable("clientIdentifier") String clientIdentifier,
                                                   @Parameter(description = "新连接状态值（0:未连接、1:在线、2:离线）", required = true, example = "0,1,2") @RequestParam("connectionStatus") Integer connectionStatus) {
        log.info("updateDeviceConnectionStatus clientIdentifier:{}, connectionStatus:{}", clientIdentifier, connectionStatus);
        ArgumentAssert.notBlank(clientIdentifier, "clientIdentifier Cannot be null");
        //根据设备标识解析出租户ID 例如：clientId: 1000000000000000001@tenantId
        String tenantId = Optional.ofNullable(clientIdentifier)
                .filter(StrUtil::isNotBlank)
                .map(id -> StrUtil.subAfter(id, ContextConstants.SPECIAL_CHARACTER, true))
                .orElse(ContextConstants.BUILT_IN_TENANT_ID_STR);

        ContextUtil.setTenantIdStr(tenantId);


        DeviceResultVO deviceResultVO = deviceService.findOneByClientId(clientIdentifier);
        ArgumentAssert.notNull(deviceResultVO, "设备不存在");

        return R.success(deviceService.updateDeviceConnectionStatusById(deviceResultVO.getId(), connectionStatus));
    }

    /**
     * 基于上游事件的连接状态变更(HLC CAS).
     * <p>
     * 仅当 device.last_status_event_hlc 严格小于入参 eventHlc 时才覆盖,
     * 防止异步 / 乱序事件回退状态;返回 false 表示 CAS 拒绝(过期事件).
     * 供 mqs DeviceConnectStatusSyncer 通过 HTTP Interface 调用.
     *
     * @param clientIdentifier 客户端标识
     * @param connectionStatus 目标连接状态
     * @param eventHlc         上游因果时钟 HLC,必须 &gt; 0
     * @return true=CAS 写入生效, false=过期事件被拒绝
     */
    @Operation(summary = "基于上游事件的连接状态变更(HLC CAS)",
            description = "用于上游事件流驱动的状态同步,event-time LWW CAS 保护")
    @PutMapping("/updateDeviceConnectionStatusByEvent/{clientIdentifier}")
    public R<Boolean> updateDeviceConnectionStatusByEvent(
            @Parameter(description = "客户端标识符", required = true) @PathVariable("clientIdentifier") String clientIdentifier,
            @Parameter(description = "新连接状态值（0:未连接、1:在线、2:离线）", required = true) @RequestParam("connectionStatus") Integer connectionStatus,
            @Parameter(description = "上游因果时钟 HLC", required = true) @RequestParam("eventHlc") Long eventHlc) {
        log.info("updateDeviceConnectionStatusByEvent clientId:{} status:{} hlc:{}",
                clientIdentifier, connectionStatus, eventHlc);
        ArgumentAssert.notBlank(clientIdentifier, "clientIdentifier cannot be blank");
        ArgumentAssert.notNull(connectionStatus, "connectionStatus cannot be null");
        ArgumentAssert.isTrue(eventHlc != null && eventHlc > 0, "eventHlc must be > 0");

        String tenantId = Optional.ofNullable(clientIdentifier)
                .filter(StrUtil::isNotBlank)
                .map(id -> StrUtil.subAfter(id, ContextConstants.SPECIAL_CHARACTER, true))
                .orElse(ContextConstants.BUILT_IN_TENANT_ID_STR);
        ContextUtil.setTenantIdStr(tenantId);

        return R.success(deviceService.updateDeviceConnectionStatusByEvent(clientIdentifier, connectionStatus, eventHlc));
    }


    /**
     * （MQTT）协议新增子设备档案
     *
     * @param topoAddSubDeviceParam 子设备参数
     * @return {@link TopoAddDeviceResultVO} 新增结果
     */
    @Operation(summary = "（MQTT）协议新增子设备档案", description = "（MQTT）协议新增子设备档案")
    @PostMapping("/saveSubDeviceByMqtt")
    public R<TopoAddDeviceResultVO> saveSubDeviceByMqtt(@RequestBody TopoAddSubDeviceParam topoAddSubDeviceParam) {
        return R.success(deviceService.saveSubDeviceByMqtt(topoAddSubDeviceParam));
    }

    /**
     * （HTTP）协议新增子设备档案
     *
     * @param topoAddSubDeviceParam 子设备参数
     * @return {@link TopoAddDeviceResultVO} 新增结果
     */
    @Operation(summary = "北向API新增子设备档案", description = "北向API新增子设备档案")
    @PostMapping("/saveSubDeviceByNorthbound")
    public R<TopoAddDeviceResultVO> saveSubDeviceByNorthbound(@RequestBody TopoAddSubDeviceParam topoAddSubDeviceParam) {
        return R.success(deviceService.saveSubDeviceByNorthbound(topoAddSubDeviceParam));
    }

    /**
     * MQTT协议修改子设备连接状态
     *
     * @param topoUpdateSubDeviceStatusParam 连接状态参数
     * @return {@link TopoDeviceOperationResultVO} 修改结果
     */
    @Operation(summary = "（MQTT）协议修改子设备连接状态", description = "（MQTT）协议修改子设备连接状态")
    @PutMapping("/updateSubDeviceConnectStatusByMqtt")
    public R<TopoDeviceOperationResultVO> updateSubDeviceConnectStatusByMqtt(
            @RequestBody @Parameter(description = "连接状态参数") TopoUpdateSubDeviceStatusParam topoUpdateSubDeviceStatusParam) {
        TopoDeviceOperationResultVO topoDeviceOperationResultVO = deviceService.updateSubDeviceConnectStatusByMqtt(topoUpdateSubDeviceStatusParam);
        return R.success(topoDeviceOperationResultVO);
    }

    /**
     * 北向API-修改子设备连接状态
     *
     * @param topoUpdateSubDeviceStatusParam 连接状态参数
     * @return {@link TopoDeviceOperationResultVO} 修改结果
     */
    @Operation(summary = "北向API修改子设备连接状态", description = "北向API-修改子设备连接状态")
    @PutMapping("/updateSubDeviceConnectStatusByNorthbound")
    @WebLog("北向API修改子设备连接状态")
    public R<TopoDeviceOperationResultVO> updateSubDeviceConnectStatusByNorthbound(
            @RequestBody @Parameter(description = "连接状态参数") TopoUpdateSubDeviceStatusParam topoUpdateSubDeviceStatusParam) {
        try {
            log.info("updateSubDeviceConnectStatusByNorthbound param:{}", JSON.toJSONString(topoUpdateSubDeviceStatusParam));
            TopoDeviceOperationResultVO topoDeviceOperationResultVO = deviceService.updateSubDeviceConnectStatusByNorthbound(topoUpdateSubDeviceStatusParam);
            return R.success(topoDeviceOperationResultVO);
        } catch (Exception e) {
            log.error("修改子设备连接状态失败", e);
            return R.fail("修改子设备连接状态失败: " + e.getMessage());
        }
    }

    /**
     * MQTT协议删除子设备
     *
     * @param topoDeleteSubDeviceParam 删除参数
     * @return {@link TopoDeviceOperationResultVO} 修改结果
     */
    @Operation(summary = "（MQTT）协议删除子设备", description = "（MQTT）协议删除子设备")
    @PutMapping("/deleteSubDeviceByMqtt")
    public R<TopoDeviceOperationResultVO> deleteSubDeviceByMqtt(@RequestBody @Parameter(description = "删除参数") TopoDeleteSubDeviceParam topoDeleteSubDeviceParam) {
        TopoDeviceOperationResultVO topoDeviceOperationResultVO = deviceService.deleteSubDeviceByMqtt(topoDeleteSubDeviceParam);
        return R.success(topoDeviceOperationResultVO);
    }

    /**
     * 北向API-删除子设备
     *
     * @param topoDeleteSubDeviceParam 删除参数
     * @return {@link TopoDeviceOperationResultVO} 删除结果
     */
    @Operation(summary = "北向API删除子设备", description = "北向API-删除子设备")
    @PutMapping("/deleteSubDeviceByNorthbound")
    @WebLog("北向API删除子设备")
    public R<TopoDeviceOperationResultVO> deleteSubDeviceByNorthbound(@RequestBody @Parameter(description = "删除参数") TopoDeleteSubDeviceParam topoDeleteSubDeviceParam) {
        try {
            log.info("deleteSubDeviceByNorthbound param:{}", JSON.toJSONString(topoDeleteSubDeviceParam));
            TopoDeviceOperationResultVO topoDeviceOperationResultVO = deviceService.deleteSubDeviceByNorthbound(topoDeleteSubDeviceParam);
            return R.success(topoDeviceOperationResultVO);
        } catch (Exception e) {
            log.error("删除子设备失败", e);
            return R.fail("删除子设备失败: " + e.getMessage());
        }
    }


    /**
     * MQTT协议数据上报
     *
     * @param topoDeviceDataReportParam 数据上报参数
     * @return {@link TopoDeviceOperationResultVO} 上报结果
     */
    @Operation(summary = "（MQTT）协议数据上报", description = "（MQTT）协议数据上报")
    @PostMapping("/deviceDataReportByMqtt")
    public R<TopoDeviceOperationResultVO> deviceDataReportByMqtt(@RequestBody @Parameter(description = "数据上报参数") TopoDeviceDataReportParam topoDeviceDataReportParam) {
        TopoDeviceOperationResultVO topoDeviceOperationResultVO = deviceService.deviceDataReportByMqtt(topoDeviceDataReportParam);
        return R.success(topoDeviceOperationResultVO);
    }

    /**
     * 北向API-设备数据上报
     *
     * @param topoDeviceDataReportParam 数据上报参数
     * @return {@link TopoDeviceOperationResultVO} 上报结果
     */
    @Operation(summary = "北向API设备数据上报", description = "北向API-设备数据上报")
    @PostMapping("/deviceDataReportByNorthbound")
    @WebLog("北向API设备数据上报")
    public R<TopoDeviceOperationResultVO> deviceDataReportByNorthbound(@RequestBody @Parameter(description = "数据上报参数") TopoDeviceDataReportParam topoDeviceDataReportParam) {
        try {
            log.info("deviceDataReportByNorthbound param:{}", JSON.toJSONString(topoDeviceDataReportParam));
            TopoDeviceOperationResultVO topoDeviceOperationResultVO = deviceService.deviceDataReportByNorthbound(topoDeviceDataReportParam);
            return R.success(topoDeviceOperationResultVO);
        } catch (Exception e) {
            log.error("设备数据上报失败", e);
            return R.fail("设备数据上报失败: " + e.getMessage());
        }
    }

    /**
     * 新增设备动作
     *
     * @param deviceActionSaveVO 新增设备动作参数
     * @return {@link DeviceAction} 结果
     */
    @Operation(summary = "新增设备动作", description = "新增设备动作")
    @PostMapping("/saveDeviceAction")
    public R<DeviceAction> saveDeviceAction(@RequestBody @Parameter(description = "新增设备动作参数") DeviceActionSaveVO deviceActionSaveVO) {
        return R.success(deviceActionService.saveDeviceAction(deviceActionSaveVO));
    }

    /**
     * Creates a new device command entry in the database.
     *
     * @param deviceCommandSaveVO The device command data to be saved.
     * @return The saved device command data.
     */
    @Operation(summary = "Create Device Command", description = "Saves a new device command to the database.")
    @PostMapping("/saveDeviceCommand")
    @WebLog(value = "Save Device Command", request = false)
    public R<DeviceCommand> saveDeviceCommand(@RequestBody DeviceCommandSaveVO deviceCommandSaveVO) {
        DeviceCommand savedDeviceCommand = deviceCommandService.saveDeviceCommand(deviceCommandSaveVO);
        return R.success(savedDeviceCommand);
    }

    /**
     * Queries device information using the MQTT protocol.
     *
     * @param topoQueryDeviceParam The device query parameters.
     * @return {@link TopoQueryDeviceResultVO} The result of the device query.
     */
    @Operation(summary = "Query Device Information via MQTT Protocol", description = "Queries device information using the MQTT protocol")
    @PostMapping("/queryDeviceByMqtt")
    public R<TopoQueryDeviceResultVO> queryDeviceByMqtt(@RequestBody TopoQueryDeviceParam topoQueryDeviceParam) {
        return R.success(deviceService.queryDeviceByMqtt(topoQueryDeviceParam));
    }

    /**
     * 北向API-查询设备信息
     *
     * @param topoQueryDeviceParam 设备查询参数
     * @return {@link TopoQueryDeviceResultVO} 设备查询结果
     */
    @Operation(summary = "北向API查询设备信息", description = "北向API-查询设备信息")
    @PostMapping("/queryDeviceByNorthbound")
    @WebLog("北向API查询设备信息")
    public R<TopoQueryDeviceResultVO> queryDeviceByNorthbound(@RequestBody TopoQueryDeviceParam topoQueryDeviceParam) {
        try {
            log.info("queryDeviceByNorthbound param:{}", JSON.toJSONString(topoQueryDeviceParam));
            return R.success(deviceService.queryDeviceByNorthbound(topoQueryDeviceParam));
        } catch (Exception e) {
            log.error("查询设备信息失败", e);
            return R.fail("查询设备信息失败: " + e.getMessage());
        }
    }

    /**
     * 上报设备心跳信息
     *
     * @param clientIdentifier 客户端标识符
     * @param heartbeatTime    心跳时间(毫秒时间戳)
     * @return 上报结果
     */
    @Operation(summary = "上报设备心跳信息", description = "上报设备心跳信息")
    @PutMapping(path = "/reportDeviceHeartbeat/{clientIdentifier}")
    public R<Boolean> reportDeviceHeartbeat(@Parameter(description = "客户端标识符", required = true) @PathVariable("clientIdentifier") String clientIdentifier,
                                            @Parameter(description = "心跳时间(毫秒时间戳)", required = true) @RequestParam("heartbeatTime") Long heartbeatTime,
                                            @Parameter(description = "事件因果时钟 HLC,非空走 CAS 置在线") @RequestParam(value = "eventHlc", required = false) Long eventHlc) {
        try {
            log.info("reportDeviceHeartbeat clientIdentifier:{}, heartbeatTime:{}, eventHlc:{}", clientIdentifier, heartbeatTime, eventHlc);
            Boolean result = deviceService.reportDeviceHeartbeat(clientIdentifier, heartbeatTime, eventHlc);
            return R.success(result);
        } catch (Exception e) {
            log.error("上报设备心跳失败,clientIdentifier:{}", clientIdentifier, e);
            return R.fail("上报设备心跳失败");
        }
    }

    /**
     * 北向API-保存设备
     *
     * @param deviceSaveVO 设备保存参数
     * @return 保存的设备信息
     */
    @Operation(summary = "北向API保存设备", description = "北向API-保存设备")
    @PostMapping("/saveDeviceByNorthbound")
    public R<DeviceResultVO> saveDeviceByNorthbound(@RequestBody @Parameter(description = "设备保存参数") DeviceSaveVO deviceSaveVO) {
        try {
            log.info("saveDeviceByNorthbound deviceSaveVO:{}", JSON.toJSONString(deviceSaveVO));
            DeviceResultVO result = deviceService.saveDeviceByNorthbound(deviceSaveVO);
            echoService.action(result);
            return R.success(result);
        } catch (Exception e) {
            log.error("保存设备失败", e);
            return R.fail("保存设备失败: " + e.getMessage());
        }
    }

    /**
     * 北向API-根据设备标识查询设备详情
     *
     * @param deviceIdentification 设备标识
     * @return 设备详情信息
     */
    @Operation(summary = "北向API查询设备详情", description = "北向API-根据设备标识查询设备详情")
    @GetMapping("/getDeviceDetailByNorthbound/{deviceIdentification}")
    public R<DeviceDetailsResultVO> getDeviceDetailByNorthbound(@Parameter(description = "设备标识", required = true) @PathVariable("deviceIdentification") String deviceIdentification) {
        try {
            log.info("getDeviceDetailByNorthbound deviceIdentification:{}", deviceIdentification);
            DataScopeHelper.startDataScope("device");
            DeviceDetailsResultVO result = deviceService.findOneByDeviceIdentification(deviceIdentification);
            echoService.action(result);
            return R.success(result);
        } catch (Exception e) {
            log.error("查询设备详情失败,deviceIdentification:{}", deviceIdentification, e);
            return R.fail("查询设备详情失败: " + e.getMessage());
        }
    }


    /**
     * 下发设备命令（串行和并行）
     *
     * @param commandWrapper 命令包装参数
     * @return 下发结果
     */
    @Operation(summary = "下发设备命令", description = "下发设备命令（串行和并行）")
    @PostMapping("/issueCommands")
    public R<List<DeviceCommandResultVO>> issueCommands(@RequestBody @Parameter(description = "命令包装参数") DeviceCommandWrapperParam commandWrapper) {
        try {
            log.info("issueCommands commandWrapper:{}", JSON.toJSONString(commandWrapper));
            List<DeviceCommandResultVO> results = deviceCommandService.processDeviceCommands(commandWrapper);
            echoService.action(results);
            return R.success(results);
        } catch (Exception e) {
            log.error("下发设备命令失败", e);
            return R.fail("下发设备命令失败: " + e.getMessage());
        }
    }


    /**
     * 北向API-下发设备命令
     *
     * @param commandWrapper 命令包装参数
     * @return 下发结果
     */
    @Operation(summary = "北向下发设备命令", description = "北向API-下发设备命令")
    @PostMapping("/issueCommandByNorthbound")
    public R<?> issueCommandByNorthbound(@RequestBody @Parameter(description = "命令包装参数") DeviceCommandWrapperParam commandWrapper) {
        try {
            log.info("issueCommandByNorthbound commandWrapper:{}", JSON.toJSONString(commandWrapper));
            deviceCommandService.processDeviceCommands(commandWrapper);
            return R.success();
        } catch (Exception e) {
            log.error("下发设备命令失败", e);
            return R.fail("下发设备命令失败: " + e.getMessage());
        }
    }

    /**
     * 北向API-查询设备影子
     *
     * @param deviceIdentification 设备标识（必填）
     * @param startTime            开始时间戳（选填）
     * @param endTime              结束时间戳（选填）
     * @param serviceCode          服务编码（选填）
     * @return 设备影子信息
     */
    @Operation(summary = "北向API查询设备影子", description = "北向API-查询设备影子信息")
    @GetMapping("/queryDeviceShadowByNorthbound")
    public R<ProductResultVO> queryDeviceShadowByNorthbound(
            @Parameter(description = "设备标识", required = true, example = "7939700746264577")
            @RequestParam(value = "deviceIdentification") String deviceIdentification,
            @Parameter(description = "开始时间戳（选填），格式：19位纳秒时间戳", example = "1622552643000000000")
            @RequestParam(value = "startTime", required = false) Long startTime,
            @Parameter(description = "结束时间戳（选填），格式：19位纳秒时间戳", example = "1622552643000000000")
            @RequestParam(value = "endTime", required = false) Long endTime,
            @Parameter(description = "服务编码（选填）", example = "serviceCode1")
            @RequestParam(value = "serviceCode", required = false) String serviceCode,
            @Parameter(description = "产品版本序号（选填）。不传按设备当前绑定版本解析", example = "1900512345678901")
            @RequestParam(value = "versionNo", required = false) String versionNo) {
        try {
            log.info("queryDeviceShadowByNorthbound deviceIdentification:{}, startTime:{}, endTime:{}, serviceCode:{}, versionNo:{}", deviceIdentification, startTime, endTime, serviceCode, versionNo);
            DeviceShadowPageQuery deviceShadowPageQuery = new DeviceShadowPageQuery();
            deviceShadowPageQuery.setDeviceIdentification(deviceIdentification);
            deviceShadowPageQuery.setStartTime(startTime);
            deviceShadowPageQuery.setEndTime(endTime);
            deviceShadowPageQuery.setServiceCode(serviceCode);
            deviceShadowPageQuery.setVersionNo(versionNo);
            ProductResultVO productResultVO = deviceShadowService.queryDeviceShadow(deviceShadowPageQuery);
            echoService.action(productResultVO);
            return R.success(productResultVO);
        } catch (Exception e) {
            log.error("查询设备影子失败", e);
            return R.fail("查询设备影子失败: " + e.getMessage());
        }
    }

    /**
     * 北向API-查询设备时序数据
     *
     * <p>与影子接口的分工：影子回答「现在（或某一刻）是多少」，这个回答「这段时间怎么变的」。
     * 降采样窗口不开放给调用方，由服务端按跨度与点数上限推——让调用方指定窗口，
     * 就会出现「1 天的区间按 1 秒分窗、被点数上限截断后只覆盖前 100 秒」的结果。
     *
     * @param deviceIdentification 设备标识（必填）
     * @param serviceCode          服务编码（产品只有一个服务时可省）
     * @param propertyCodes        属性编码清单（选填），为空取该服务的前若干个属性
     * @param startTime            开始时间戳，19 位纳秒（必填）
     * @param endTime              结束时间戳，19 位纳秒（必填）
     * @param maxPoints            期望的最大数据点数（选填）
     * @return 降采样后的时序数据
     */
    @Operation(summary = "北向API查询设备时序数据", description = "北向API-按时间区间查询设备属性的变化，服务端降采样")
    @GetMapping("/queryDeviceTimeseriesByNorthbound")
    public R<DeviceTimeseriesResultVO> queryDeviceTimeseriesByNorthbound(
            @Parameter(description = "设备标识", required = true, example = "7939700746264577")
            @RequestParam(value = "deviceIdentification") String deviceIdentification,
            @Parameter(description = "服务编码（产品只有一个服务时可省）", example = "serviceCode1")
            @RequestParam(value = "serviceCode", required = false) String serviceCode,
            @Parameter(description = "属性编码清单（选填），逗号分隔", example = "temperature,humidity")
            @RequestParam(value = "propertyCodes", required = false) List<String> propertyCodes,
            @Parameter(description = "开始时间戳，19 位纳秒时间戳", required = true, example = "1622552643000000000")
            @RequestParam(value = "startTime") Long startTime,
            @Parameter(description = "结束时间戳，19 位纳秒时间戳", required = true, example = "1622556243000000000")
            @RequestParam(value = "endTime") Long endTime,
            @Parameter(description = "期望的最大数据点数（选填）", example = "100")
            @RequestParam(value = "maxPoints", required = false) Integer maxPoints,
            @Parameter(description = "true 返回原始上报行、不分窗（选填）", example = "false")
            @RequestParam(value = "raw", required = false) Boolean raw) {
        try {
            log.info("queryDeviceTimeseriesByNorthbound deviceIdentification:{}, serviceCode:{}, propertyCodes:{}, startTime:{}, endTime:{}, maxPoints:{}",
                    deviceIdentification, serviceCode, propertyCodes, startTime, endTime, maxPoints);
            // 开启数据权限，理由同 getDeviceDetailByNorthbound：MCP 请求的 path 恒为 /ai/mcp，
            // 拦截器按页面路径查不到配置，必须显式声明表名
            DataScopeHelper.startDataScope("device");
            DeviceTimeseriesResultVO result = deviceTimeseriesService.queryDeviceTimeseries(
                    DeviceTimeseriesQuery.builder()
                            .deviceIdentification(deviceIdentification)
                            .serviceCode(serviceCode)
                            .propertyCodes(propertyCodes)
                            .startTime(startTime)
                            .endTime(endTime)
                            .maxPoints(maxPoints)
                            .raw(raw)
                            .build());
            return R.success(result);
        } catch (Exception e) {
            log.error("查询设备时序数据失败,deviceIdentification:{}", deviceIdentification, e);
            return R.fail("查询设备时序数据失败: " + e.getMessage());
        }
    }

    /**
     * 北向API-属性区间统计
     *
     * <p>与时序查询的分工：时序回答「怎么变的」，这里回答「这段时间整体什么水平」。
     * <b>不能拿降采样序列自己算</b>——TDengine 会跳过无数据的窗口，各窗口点数不同，
     * 对窗口均值再求平均得到的是「均值的均值」，不是区间真均值。
     *
     * @param deviceIdentification 设备标识（必填）
     * @param serviceCode          服务编码（产品只有一个服务时可省）
     * @param propertyCodes        属性编码清单（选填）
     * @param startTime            开始时间戳，19 位纳秒（必填）
     * @param endTime              结束时间戳，19 位纳秒（必填）
     * @return 区间统计
     */
    @Operation(summary = "北向API属性区间统计", description = "北向API-整个区间聚合成一组数，不分窗")
    @GetMapping("/queryMetricStatsByNorthbound")
    public R<DeviceMetricStatsResultVO> queryMetricStatsByNorthbound(
            @Parameter(description = "设备标识", required = true, example = "7939700746264577")
            @RequestParam(value = "deviceIdentification") String deviceIdentification,
            @Parameter(description = "服务编码（产品只有一个服务时可省）", example = "serviceCode1")
            @RequestParam(value = "serviceCode", required = false) String serviceCode,
            @Parameter(description = "属性编码清单（选填），逗号分隔", example = "temperature,humidity")
            @RequestParam(value = "propertyCodes", required = false) List<String> propertyCodes,
            @Parameter(description = "开始时间戳，19 位纳秒时间戳", required = true, example = "1622552643000000000")
            @RequestParam(value = "startTime") Long startTime,
            @Parameter(description = "结束时间戳，19 位纳秒时间戳", required = true, example = "1622556243000000000")
            @RequestParam(value = "endTime") Long endTime) {
        try {
            log.info("queryMetricStatsByNorthbound deviceIdentification:{}, serviceCode:{}, propertyCodes:{}, startTime:{}, endTime:{}",
                    deviceIdentification, serviceCode, propertyCodes, startTime, endTime);
            DataScopeHelper.startDataScope("device");
            return R.success(deviceTimeseriesService.queryMetricStats(
                    DeviceTimeseriesQuery.builder()
                            .deviceIdentification(deviceIdentification)
                            .serviceCode(serviceCode)
                            .propertyCodes(propertyCodes)
                            .startTime(startTime)
                            .endTime(endTime)
                            .build()));
        } catch (Exception e) {
            log.error("查询属性区间统计失败,deviceIdentification:{}", deviceIdentification, e);
            return R.fail("查询属性区间统计失败: " + e.getMessage());
        }
    }

    /**
     * 北向API-多设备同属性横向对比
     *
     * <p>在超级表上一次查完，按 {@code tbname} 分组，不为每台设备各发一次查询。
     * 产品或绑定版本不同的设备不在同一张表，会被排除并带上原因。
     *
     * @param deviceIdentifications 参与对比的设备清单（必填）
     * @param serviceCode           服务编码（产品只有一个服务时可省）
     * @param propertyCode          被对比的属性编码（必填）
     * @param startTime             开始时间戳，19 位纳秒（必填）
     * @param endTime               结束时间戳，19 位纳秒（必填）
     * @return 横向对比结果
     */
    @Operation(summary = "北向API多设备横向对比", description = "北向API-同一属性在多台设备间的区间统计对比")
    @GetMapping("/compareDevicesByNorthbound")
    public R<DeviceComparisonResultVO> compareDevicesByNorthbound(
            @Parameter(description = "参与对比的设备标识清单，逗号分隔", required = true, example = "7939700746264577,7939700746264578")
            @RequestParam(value = "deviceIdentifications") List<String> deviceIdentifications,
            @Parameter(description = "服务编码（产品只有一个服务时可省）", example = "serviceCode1")
            @RequestParam(value = "serviceCode", required = false) String serviceCode,
            @Parameter(description = "被对比的属性编码", required = true, example = "temperature")
            @RequestParam(value = "propertyCode") String propertyCode,
            @Parameter(description = "开始时间戳，19 位纳秒时间戳", required = true, example = "1622552643000000000")
            @RequestParam(value = "startTime") Long startTime,
            @Parameter(description = "结束时间戳，19 位纳秒时间戳", required = true, example = "1622556243000000000")
            @RequestParam(value = "endTime") Long endTime) {
        try {
            log.info("compareDevicesByNorthbound deviceIdentifications:{}, serviceCode:{}, propertyCode:{}, startTime:{}, endTime:{}",
                    deviceIdentifications, serviceCode, propertyCode, startTime, endTime);
            DataScopeHelper.startDataScope("device");
            return R.success(deviceTimeseriesService.compareAcrossDevices(
                    deviceIdentifications, serviceCode, propertyCode, startTime, endTime));
        } catch (Exception e) {
            log.error("多设备横向对比失败,propertyCode:{}", propertyCode, e);
            return R.fail("多设备横向对比失败: " + e.getMessage());
        }
    }

    /**
     * 北向API-修改设备状态
     *
     * @param deviceIdentification 设备标识
     * @param status               设备状态（0:未激活、1:已激活、2:已禁用）
     * @return 修改结果
     */
    @Operation(summary = "北向API修改设备状态", description = "北向API-修改设备状态")
    @PutMapping("/updateDeviceStatusByNorthbound/{deviceIdentification}")
    @WebLog("北向API修改设备状态")
    public R<Boolean> updateDeviceStatusByNorthbound(
            @Parameter(description = "设备标识", required = true) @PathVariable("deviceIdentification") String deviceIdentification,
            @Parameter(description = "设备状态（0:未激活、1:已激活、2:已禁用）", required = true) @RequestParam("status") Integer status) {
        try {
            log.info("updateDeviceStatusByNorthbound deviceIdentification:{}, status:{}", deviceIdentification, status);
            DeviceDetailsResultVO deviceDetails = deviceService.findOneByDeviceIdentification(deviceIdentification);
            if (deviceDetails == null) {
                return R.fail("设备不存在");
            }
            Boolean result = deviceService.updateDeviceStatus(deviceDetails.getId(), status);
            return R.success(result);
        } catch (Exception e) {
            log.error("修改设备状态失败,deviceIdentification:{}", deviceIdentification, e);
            return R.fail("修改设备状态失败: " + e.getMessage());
        }
    }


    /**
     * 北向API-设备清单
     *
     * <p><b>这是唯一一个不给设备标识就能拉数据的入口</b>，所以条数上限是硬约束而非优化：
     * 一个租户几千台设备全捞回来，既撑爆调用方的上下文，也是一次全表扫。
     * 走分页查询而不是 {@code getDeviceResultVOList}——后者没有任何上限。
     *
     * <p><b>刻意没有按设备名筛选的入参。</b>{@code device_name} 是加密列
     * （{@code Device} 上带 {@code EncryptTypeHandler}），库里存密文，而 typeHandler
     * 只对实体操作生效、对 wrapper 条件无效——传明文一行都匹配不到，改成 like 也没用，
     * 密文不保留子串。要支持按名字搜必须先有可搜索的镜像列。
     *
     * <p>{@code groupId} 走分组成员反查：先取该分组的设备标识清单，再按标识集合筛。
     * 成员超过上限时直接报错而不截断——返回子集却不声明，会让
     * 「这组里没有离线设备」这类结论建立在不完整的集合上。
     *
     * @param productIdentification 产品标识（选填）
     * @param groupId               设备分组ID（选填）
     * @param connectStatus         连接状态（选填）
     * @param limit                 返回条数上限（选填）
     * @return 设备清单，多取一条用于判断是否被截断
     */
    @Operation(summary = "北向API设备清单", description = "北向API-按产品/分组/连接状态筛选设备，带条数上限")
    @GetMapping("/listDevicesByNorthbound")
    public R<List<DeviceMcpResultVO>> listDevicesByNorthbound(
            @Parameter(description = "产品标识（选填）") @RequestParam(value = "productIdentification", required = false) String productIdentification,
            @Parameter(description = "设备分组ID（选填）") @RequestParam(value = "groupId", required = false) Long groupId,
            @Parameter(description = "连接状态（选填）") @RequestParam(value = "connectStatus", required = false) Integer connectStatus,
            @Parameter(description = "返回条数上限（选填）") @RequestParam(value = "limit", required = false) Integer limit) {
        try {
            log.info("listDevicesByNorthbound productIdentification:{}, groupId:{}, connectStatus:{}, limit:{}",
                    productIdentification, groupId, connectStatus, limit);
            int safeLimit = limit == null || limit <= 0 ? DEFAULT_DEVICE_LIMIT : Math.min(limit, MAX_DEVICE_LIMIT);

            DevicePageQuery model = new DevicePageQuery();
            model.setProductIdentification(productIdentification);
            model.setConnectStatus(connectStatus);

            if (groupId != null) {
                // 分组关系表自己的数据范围，与设备表分开开：startDataScope 是一次性的
                DataScopeHelper.startDataScope("device_group_rel");
                List<String> members = deviceGroupRelService.getDeviceIdentificationsByGroupIds(List.of(groupId));
                if (members.isEmpty()) {
                    // 空分组直接返回空，不能不设条件——那会退化成「不限分组」把全部设备回出去
                    return R.success(List.of());
                }
                if (members.size() > MAX_GROUP_MEMBERS) {
                    return R.fail("分组 " + groupId + " 有 " + members.size() + " 台设备，超过单次筛选上限 "
                            + MAX_GROUP_MEMBERS + " 台。请同时指定产品标识缩小范围，或改用子分组分批查询");
                }
                model.setDeviceIdentificationList(members);
            }

            DataScopeHelper.startDataScope("device");
            PageParams<DevicePageQuery> params = new PageParams<>();
            params.setModel(model);
            params.setCurrent(1);
            // 多取一条：让调用方能判断还有更多，而不是把取满上限当成「刚好这么多」
            params.setSize(safeLimit + 1L);

            List<DeviceMcpResultVO> devices = deviceService.getPage(params).getRecords().stream()
                    .map(DeviceMcpConverter::toMcp)
                    .toList();
            // 状态类字段是字典编码，不回显模型只能看到 0/1/2
            echoService.action(devices);
            return R.success(devices);
        } catch (Exception e) {
            log.error("查询设备清单失败", e);
            return R.fail("查询设备清单失败: " + e.getMessage());
        }
    }

    /**
     * 北向API-设备分组清单
     *
     * <p>扁平返回并带 {@code parentId}，不返回嵌套 children——分组树套进 JSON 后模型很难稳定读取。
     *
     * <p><b>没有按分组名筛选</b>：{@code group_name} 与 {@code device_name} 一样是加密列，
     * 传明文匹配不到任何行。
     *
     * <p>组内设备数一次批量统计，不要逐组查：分组清单动辄几十个，逐组就是几十次往返。
     *
     * @param type  分组类型（选填）
     * @param state 是否启用（选填）
     * @param limit 返回条数上限（选填）
     * @return 分组清单，多取一条用于判断是否被截断
     */
    @Operation(summary = "北向API设备分组清单", description = "北向API-扁平返回设备分组，带 parentId 与组内设备数")
    @GetMapping("/listDeviceGroupsByNorthbound")
    public R<List<DeviceGroupMcpResultVO>> listDeviceGroupsByNorthbound(
            @Parameter(description = "分组类型（选填）") @RequestParam(value = "type", required = false) Integer type,
            @Parameter(description = "是否启用（选填）") @RequestParam(value = "state", required = false) Boolean state,
            @Parameter(description = "返回条数上限（选填）") @RequestParam(value = "limit", required = false) Integer limit) {
        try {
            log.info("listDeviceGroupsByNorthbound type:{}, state:{}, limit:{}", type, state, limit);
            int safeLimit = limit == null || limit <= 0 ? DEFAULT_GROUP_LIMIT : Math.min(limit, MAX_GROUP_LIMIT);

            DeviceGroupPageQuery query = new DeviceGroupPageQuery();
            query.setType(type);
            query.setState(state);

            DataScopeHelper.startDataScope("device_group");
            List<DeviceGroupResultVO> groups = deviceGroupService.getDeviceGroupResultVOList(query).stream()
                    .limit(safeLimit + 1L)
                    .toList();

            DataScopeHelper.startDataScope("device_group_rel");
            Map<Long, Long> counts = deviceGroupRelService.countDevicesByGroupIds(
                    groups.stream().map(DeviceGroupResultVO::getId).filter(Objects::nonNull).toList());

            List<DeviceGroupMcpResultVO> result = groups.stream()
                    .map(group -> DeviceGroupMcpConverter.toMcp(group, counts))
                    .toList();
            echoService.action(result);
            return R.success(result);
        } catch (Exception e) {
            log.error("查询设备分组清单失败", e);
            return R.fail("查询设备分组清单失败: " + e.getMessage());
        }
    }

    /**
     * 北向API-设备命令历史
     *
     * <p><b>只读历史。</b>下发命令的 {@code issueCommands} 就在本类里，但那条路不对 MCP 开放——
     * 本服务是只读诊断入口。
     *
     * @param deviceIdentification 设备标识（必填）
     * @param status               命令状态（选填）
     * @param limit                返回条数上限（选填）
     * @return 命令历史，按下发时间倒序
     */
    @Operation(summary = "北向API设备命令历史", description = "北向API-查询设备的命令下发历史，只读")
    @GetMapping("/listDeviceCommandsByNorthbound")
    public R<List<DeviceCommandMcpResultVO>> listDeviceCommandsByNorthbound(
            @Parameter(description = "设备标识", required = true) @RequestParam("deviceIdentification") String deviceIdentification,
            @Parameter(description = "命令状态（选填）") @RequestParam(value = "status", required = false) Integer status,
            @Parameter(description = "返回条数上限（选填）") @RequestParam(value = "limit", required = false) Integer limit) {
        try {
            log.info("listDeviceCommandsByNorthbound deviceIdentification:{}, status:{}, limit:{}",
                    deviceIdentification, status, limit);
            ArgumentAssert.notBlank(deviceIdentification, "设备标识不能为空");
            DataScopeHelper.startDataScope("device_command");
            int safeLimit = limit == null || limit <= 0 ? DEFAULT_COMMAND_LIMIT : Math.min(limit, MAX_COMMAND_LIMIT);

            DeviceCommandPageQuery query = new DeviceCommandPageQuery();
            query.setDeviceIdentification(deviceIdentification);
            query.setStatus(status);

            List<DeviceCommandMcpResultVO> commands = deviceCommandService.getDeviceCommandResultVOList(query)
                    .stream()
                    .sorted(Comparator.comparing(DeviceCommandResultVO::getCreatedTime,
                            Comparator.nullsLast(Comparator.reverseOrder())))
                    .limit(safeLimit + 1L)
                    .map(DeviceCommandMcpConverter::toMcp)
                    .toList();
            echoService.action(commands);
            return R.success(commands);
        } catch (Exception e) {
            log.error("查询设备命令历史失败,deviceIdentification:{}", deviceIdentification, e);
            return R.fail("查询设备命令历史失败: " + e.getMessage());
        }
    }

}
