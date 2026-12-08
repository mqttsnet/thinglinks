package com.mqttsnet.thinglinks.link.facade;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import cn.hutool.core.util.StrUtil;
import com.alibaba.fastjson2.JSON;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextConstants;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.device.entity.DeviceAction;
import com.mqttsnet.thinglinks.device.entity.DeviceCommand;
import com.mqttsnet.thinglinks.device.service.DeviceActionService;
import com.mqttsnet.thinglinks.device.service.DeviceCommandService;
import com.mqttsnet.thinglinks.device.service.DeviceService;
import com.mqttsnet.thinglinks.device.service.DeviceShadowService;
import com.mqttsnet.thinglinks.device.service.DeviceTimeseriesService;
import com.mqttsnet.basic.base.request.PageParams;
import com.mqttsnet.basic.interfaces.echo.EchoService;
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
import com.mqttsnet.thinglinks.device.vo.result.DeviceCommandMcpResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceDetailsResultVO;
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
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * @author tangyh
 * @since 2024/12/24 17:02
 */
@Slf4j
@Service
public class DeviceOpenInnerFacadeImpl implements DeviceOpenInnerFacade {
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

    @Override
    public R<Boolean> updateDeviceConnectionStatus(String clientIdentifier, Integer connectionStatus) {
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

    @Override
    public R<Boolean> updateDeviceConnectionStatusByEvent(String clientIdentifier, Integer connectionStatus, Long eventHlc) {
        log.info("updateDeviceConnectionStatusByEvent clientIdentifier:{} status:{} hlc:{}",
                clientIdentifier, connectionStatus, eventHlc);
        ArgumentAssert.notBlank(clientIdentifier, "clientIdentifier cannot be blank");
        ArgumentAssert.notNull(connectionStatus, "connectionStatus cannot be null");
        ArgumentAssert.isTrue(eventHlc != null && eventHlc > 0, "eventHlc must be > 0");

        // 与老方法同模式:从 clientIdentifier 解析租户(clientId 格式 deviceIdentifier@tenantId)
        String tenantId = Optional.ofNullable(clientIdentifier)
                .filter(StrUtil::isNotBlank)
                .map(id -> StrUtil.subAfter(id, ContextConstants.SPECIAL_CHARACTER, true))
                .orElse(ContextConstants.BUILT_IN_TENANT_ID_STR);
        ContextUtil.setTenantIdStr(tenantId);

        return R.success(deviceService.updateDeviceConnectionStatusByEvent(clientIdentifier, connectionStatus, eventHlc));
    }

    @Override
    public R<TopoAddDeviceResultVO> saveSubDeviceByMqtt(TopoAddSubDeviceParam topoAddSubDeviceParam) {
        return R.success(deviceService.saveSubDeviceByMqtt(topoAddSubDeviceParam));
    }

    @Override
    public R<TopoAddDeviceResultVO> saveSubDeviceByNorthbound(TopoAddSubDeviceParam topoAddSubDeviceParam) {
        return R.success(deviceService.saveSubDeviceByNorthbound(topoAddSubDeviceParam));
    }

    @Override
    public R<TopoDeviceOperationResultVO> updateSubDeviceConnectStatusByMqtt(TopoUpdateSubDeviceStatusParam topoUpdateSubDeviceStatusParam) {
        TopoDeviceOperationResultVO topoDeviceOperationResultVO = deviceService.updateSubDeviceConnectStatusByMqtt(topoUpdateSubDeviceStatusParam);
        return R.success(topoDeviceOperationResultVO);
    }

    @Override
    public R<TopoDeviceOperationResultVO> updateSubDeviceConnectStatusByNorthbound(TopoUpdateSubDeviceStatusParam topoUpdateSubDeviceStatusParam) {
        log.info("updateSubDeviceConnectStatusByNorthbound param:{}", JSON.toJSONString(topoUpdateSubDeviceStatusParam));
        try {
            TopoDeviceOperationResultVO topoDeviceOperationResultVO = deviceService.updateSubDeviceConnectStatusByNorthbound(topoUpdateSubDeviceStatusParam);
            return R.success(topoDeviceOperationResultVO);
        } catch (Exception e) {
            log.error("修改子设备连接状态失败", e);
            return R.fail("修改子设备连接状态失败: " + e.getMessage());
        }
    }

    @Override
    public R<TopoDeviceOperationResultVO> deleteSubDeviceByMqtt(TopoDeleteSubDeviceParam topoDeleteSubDeviceParam) {
        TopoDeviceOperationResultVO topoDeviceOperationResultVO = deviceService.deleteSubDeviceByMqtt(topoDeleteSubDeviceParam);
        return R.success(topoDeviceOperationResultVO);
    }

    @Override
    public R<TopoDeviceOperationResultVO> deleteSubDeviceByNorthbound(TopoDeleteSubDeviceParam topoDeleteSubDeviceParam) {
        log.info("deleteSubDeviceByNorthbound param:{}", JSON.toJSONString(topoDeleteSubDeviceParam));
        try {
            TopoDeviceOperationResultVO topoDeviceOperationResultVO = deviceService.deleteSubDeviceByNorthbound(topoDeleteSubDeviceParam);
            return R.success(topoDeviceOperationResultVO);
        } catch (Exception e) {
            log.error("删除子设备失败", e);
            return R.fail("删除子设备失败: " + e.getMessage());
        }
    }

    @Override
    public R<TopoDeviceOperationResultVO> deviceDataReportByMqtt(TopoDeviceDataReportParam topoDeviceDataReportParam) {
        TopoDeviceOperationResultVO topoDeviceOperationResultVO = deviceService.deviceDataReportByMqtt(topoDeviceDataReportParam);
        return R.success(topoDeviceOperationResultVO);
    }

    @Override
    public R<TopoDeviceOperationResultVO> deviceDataReportByNorthbound(TopoDeviceDataReportParam topoDeviceDataReportParam) {
        log.info("deviceDataReportByNorthbound param:{}", JSON.toJSONString(topoDeviceDataReportParam));
        try {
            TopoDeviceOperationResultVO topoDeviceOperationResultVO = deviceService.deviceDataReportByNorthbound(topoDeviceDataReportParam);
            return R.success(topoDeviceOperationResultVO);
        } catch (Exception e) {
            log.error("设备数据上报失败", e);
            return R.fail("设备数据上报失败: " + e.getMessage());
        }
    }

    @Override
    public R<DeviceAction> saveDeviceAction(DeviceActionSaveVO deviceActionSaveVO) {
        return R.success(deviceActionService.saveDeviceAction(deviceActionSaveVO));
    }


    @Override
    public R<DeviceCommand> saveDeviceCommand(DeviceCommandSaveVO deviceCommandSaveVO) {
        DeviceCommand savedDeviceCommand = deviceCommandService.saveDeviceCommand(deviceCommandSaveVO);
        return R.success(savedDeviceCommand);
    }

    @Override
    public R<TopoQueryDeviceResultVO> queryDeviceByMqtt(TopoQueryDeviceParam topoQueryDeviceParam) {
        return R.success(deviceService.queryDeviceByMqtt(topoQueryDeviceParam));
    }

    @Override
    public R<TopoQueryDeviceResultVO> queryDeviceByNorthbound(TopoQueryDeviceParam topoQueryDeviceParam) {
        log.info("queryDeviceByNorthbound param:{}", JSON.toJSONString(topoQueryDeviceParam));
        try {
            return R.success(deviceService.queryDeviceByNorthbound(topoQueryDeviceParam));
        } catch (Exception e) {
            log.error("查询设备信息失败", e);
            return R.fail("查询设备信息失败: " + e.getMessage());
        }
    }

    @Override
    public R<Boolean> reportDeviceHeartbeat(String clientIdentifier, Long heartbeatTime, Long eventHlc) {
        try {
            log.info("reportDeviceHeartbeat clientIdentifier:{} heartbeatTime:{} eventHlc:{}", clientIdentifier, heartbeatTime, eventHlc);
            // Call the service method to handle the report event
            boolean report = deviceService.reportDeviceHeartbeat(clientIdentifier, heartbeatTime, eventHlc);
            return R.success(report);
        } catch (Exception e) {
            // Log the exception and return a failure response wrapper
            // Assuming R.fail() is a method to create a failure response
            return R.fail("Error processing report device heartbeat event: " + e.getMessage());
        }
    }

    @Override
    public R<List<DeviceCommandResultVO>> issueCommands(DeviceCommandWrapperParam commandWrapper) {
        log.info("issueCommands commandWrapper:{}", JSON.toJSONString(commandWrapper));
        try {
            List<DeviceCommandResultVO> results = deviceCommandService.processDeviceCommands(commandWrapper);
            return R.success(results);
        } catch (Exception e) {
            return R.fail("Error processing issue commands event: " + e.getMessage());
        }
    }

    @Override
    public R<DeviceResultVO> saveDeviceByNorthbound(DeviceSaveVO deviceSaveVO) {
        log.info("saveDeviceByNorthbound deviceSaveVO:{}", JSON.toJSONString(deviceSaveVO));
        try {
            deviceService.saveDevice(deviceSaveVO);
            return R.success(deviceService.findByDeviceIdentification(deviceSaveVO.getDeviceIdentification()));
        } catch (Exception e) {
            return R.fail("Error processing save device by northbound event: " + e.getMessage());
        }

    }

    @Override
    public R<DeviceDetailsResultVO> getDeviceDetailByNorthbound(String deviceIdentification) {
        log.info("getDeviceDetailByNorthbound deviceIdentification:{}", deviceIdentification);
        try {
            return R.success(deviceService.findOneByDeviceIdentification(deviceIdentification));
        } catch (Exception e) {
            return R.fail("Error processing get device detail by northbound event: " + e.getMessage());
        }
    }

    @Override
    public R<ProductResultVO> queryDeviceShadowByNorthbound(
            String deviceIdentification,
            Long startTime,
            Long endTime,
            String serviceCode,
            String versionNo) {
        log.info("queryDeviceShadowByNorthbound deviceIdentification:{}, startTime:{}, endTime:{}, serviceCode:{}, versionNo:{}",
                deviceIdentification, startTime, endTime, serviceCode, versionNo);

        try {
            DeviceShadowPageQuery deviceShadowPageQuery = new DeviceShadowPageQuery();
            deviceShadowPageQuery.setDeviceIdentification(deviceIdentification);
            deviceShadowPageQuery.setStartTime(startTime);
            deviceShadowPageQuery.setEndTime(endTime);
            deviceShadowPageQuery.setServiceCode(serviceCode);
            deviceShadowPageQuery.setVersionNo(versionNo);

            ProductResultVO productResultVO = deviceShadowService.queryDeviceShadow(deviceShadowPageQuery);
            return R.success(productResultVO);
        } catch (Exception e) {
            log.error("查询设备影子失败", e);
            return R.fail("查询设备影子失败: " + e.getMessage());
        }
    }

    @Override
    public R<DeviceTimeseriesResultVO> queryDeviceTimeseriesByNorthbound(
            String deviceIdentification,
            String serviceCode,
            List<String> propertyCodes,
            Long startTime,
            Long endTime,
            Integer maxPoints,
            Boolean raw) {
        log.info("queryDeviceTimeseriesByNorthbound deviceIdentification:{}, serviceCode:{}, propertyCodes:{}, startTime:{}, endTime:{}, maxPoints:{}",
                deviceIdentification, serviceCode, propertyCodes, startTime, endTime, maxPoints);
        try {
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

    @Override
    public R<DeviceMetricStatsResultVO> queryMetricStatsByNorthbound(String deviceIdentification, String serviceCode,
                                                                     List<String> propertyCodes, Long startTime,
                                                                     Long endTime) {
        log.info("queryMetricStatsByNorthbound deviceIdentification:{}, serviceCode:{}, propertyCodes:{}, startTime:{}, endTime:{}",
                deviceIdentification, serviceCode, propertyCodes, startTime, endTime);
        try {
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

    @Override
    public R<DeviceComparisonResultVO> compareDevicesByNorthbound(List<String> deviceIdentifications, String serviceCode,
                                                                   String propertyCode, Long startTime, Long endTime) {
        log.info("compareDevicesByNorthbound deviceIdentifications:{}, serviceCode:{}, propertyCode:{}, startTime:{}, endTime:{}",
                deviceIdentifications, serviceCode, propertyCode, startTime, endTime);
        try {
            return R.success(deviceTimeseriesService.compareAcrossDevices(
                    deviceIdentifications, serviceCode, propertyCode, startTime, endTime));
        } catch (Exception e) {
            log.error("多设备横向对比失败,propertyCode:{}", propertyCode, e);
            return R.fail("多设备横向对比失败: " + e.getMessage());
        }
    }

    @Override
    public R<Boolean> updateDeviceStatusByNorthbound(String deviceIdentification, Integer status) {
        log.info("updateDeviceStatusByNorthbound deviceIdentification:{}, status:{}", deviceIdentification, status);
        try {
            DeviceDetailsResultVO deviceDetails = deviceService.findOneByDeviceIdentification(deviceIdentification);
            ArgumentAssert.notNull(deviceDetails, "设备不存在");
            return R.success(deviceService.updateDeviceStatus(deviceDetails.getId(), status));
        } catch (Exception e) {
            log.error("修改设备状态失败", e);
            return R.fail("修改设备状态失败: " + e.getMessage());
        }
    }

    /** 与 DeviceOpenInnerController 保持一致，两条部署路径的行为不能漂 */
    private static final int DEFAULT_DEVICE_LIMIT = 20;
    private static final int MAX_DEVICE_LIMIT = 200;
    private static final int DEFAULT_COMMAND_LIMIT = 20;
    private static final int MAX_COMMAND_LIMIT = 100;
    private static final int DEFAULT_GROUP_LIMIT = 50;
    private static final int MAX_GROUP_LIMIT = 200;

    /**
     * 按分组筛设备时，单次能放进 IN 条件的成员上限。超了宁可报错也不截断：
     * 返回子集而不声明，会让「这组里没有异常设备」建立在不完整集合上。
     */
    private static final int MAX_GROUP_MEMBERS = 2000;

    @Override
    public R<List<DeviceMcpResultVO>> listDevicesByNorthbound(String productIdentification, Long groupId,
                                                               Integer connectStatus, Integer limit) {
        try {
            int safeLimit = limit == null || limit <= 0 ? DEFAULT_DEVICE_LIMIT : Math.min(limit, MAX_DEVICE_LIMIT);
            DevicePageQuery model = new DevicePageQuery();
            model.setProductIdentification(productIdentification);
            // 不设 deviceName：device_name 是加密列，传明文匹配不到任何行
            model.setConnectStatus(connectStatus);

            if (groupId != null) {
                List<String> members = deviceGroupRelService.getDeviceIdentificationsByGroupIds(List.of(groupId));
                if (members.isEmpty()) {
                    // 空分组直接返回空，不能不设条件——那会退化成「不限分组」把全部设备回出去
                    return R.success(List.of());
                }
                if (members.size() > MAX_GROUP_MEMBERS) {
                    // 成员截一半再查，返回的是「这组的一个子集」，而调用方无从知道；
                    // 「这组里没有离线设备」这种结论一旦建立在子集上就是错的。宁可报错让调用方缩小范围
                    return R.fail("分组 " + groupId + " 有 " + members.size() + " 台设备，超过单次筛选上限 "
                            + MAX_GROUP_MEMBERS + " 台。请同时指定产品标识缩小范围，或改用子分组分批查询");
                }
                model.setDeviceIdentificationList(members);
            }

            PageParams<DevicePageQuery> params = new PageParams<>();
            params.setModel(model);
            params.setCurrent(1);
            params.setSize(safeLimit + 1L);

            List<DeviceMcpResultVO> devices = deviceService.getPage(params).getRecords().stream()
                    .map(DeviceMcpConverter::toMcp)
                    .toList();
            echoService.action(devices);
            return R.success(devices);
        } catch (Exception e) {
            log.error("查询设备清单失败", e);
            return R.fail("查询设备清单失败: " + e.getMessage());
        }
    }

    @Override
    public R<List<DeviceGroupMcpResultVO>> listDeviceGroupsByNorthbound(Integer type, Boolean state, Integer limit) {
        try {
            int safeLimit = limit == null || limit <= 0 ? DEFAULT_GROUP_LIMIT : Math.min(limit, MAX_GROUP_LIMIT);

            DeviceGroupPageQuery query = new DeviceGroupPageQuery();
            query.setType(type);
            query.setState(state);
            // 不设 groupName：group_name 也是加密列，同 device_name

            List<DeviceGroupResultVO> groups = deviceGroupService.getDeviceGroupResultVOList(query).stream()
                    .limit(safeLimit + 1L)
                    .toList();
            // 成员计数一次批量算完，不要逐组查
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

    @Override
    public R<List<DeviceCommandMcpResultVO>> listDeviceCommandsByNorthbound(String deviceIdentification,
                                                                             Integer status, Integer limit) {
        try {
            ArgumentAssert.notBlank(deviceIdentification, "设备标识不能为空");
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
