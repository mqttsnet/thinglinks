package com.mqttsnet.thinglinks.link.facade;

import com.mqttsnet.thinglinks.device.vo.result.DeviceLocationMcpResultVO;
import com.mqttsnet.thinglinks.device.vo.query.DeviceLocationPageQuery;
import com.mqttsnet.thinglinks.device.service.DeviceLocationService;
import com.mqttsnet.thinglinks.converter.DeviceLocationMcpConverter;
import java.util.Arrays;
import com.mqttsnet.basic.exception.BaseUncheckedException;
import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.base.request.PageParams;
import com.mqttsnet.basic.interfaces.echo.EchoService;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.converter.DeviceCommandMcpConverter;
import com.mqttsnet.thinglinks.converter.DeviceMcpConverter;
import com.mqttsnet.thinglinks.device.service.DeviceCommandService;
import com.mqttsnet.thinglinks.device.service.DeviceService;
import com.mqttsnet.thinglinks.device.service.DeviceShadowService;
import com.mqttsnet.thinglinks.device.service.DeviceTimeseriesService;
import com.mqttsnet.thinglinks.device.service.group.DeviceGroupRelService;
import com.mqttsnet.thinglinks.device.vo.query.DeviceCommandPageQuery;
import com.mqttsnet.thinglinks.device.vo.query.DevicePageQuery;
import com.mqttsnet.thinglinks.device.vo.query.DeviceShadowPageQuery;
import com.mqttsnet.thinglinks.device.vo.query.DeviceTimeseriesQuery;
import com.mqttsnet.thinglinks.device.vo.result.DeviceCommandMcpResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceComparisonResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceDetailsResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceMcpResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceMetricStatsResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceShadowMcpResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceTimeseriesResultVO;
import com.mqttsnet.thinglinks.link.facade.DeviceMcpFacade;
import com.mqttsnet.thinglinks.product.vo.result.ProductResultVO;
import com.mqttsnet.thinglinks.protocol.vo.result.DeviceCommandResultVO;
import java.util.Comparator;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import lombok.extern.slf4j.Slf4j;

/**
 * 设备-MCP 本地实现。
 *
 * <p>与 {@code DeviceMcpInnerController} 逐行对应：两条部署路径的行为不能漂。
 * 数据权限、上限收敛与出参裁剪的理由都写在那里。
 *
 * @author mqttsnet
 * @date 2026-08-18
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DeviceMcpFacadeImpl implements DeviceMcpFacade {

    /*
     * 与 controller 的唯一差别：这里不调 DataScopeHelper。
     * boot-impl 走的是单体部署路径，模块上没有 data-scope-sdk 依赖，
     * 与既有的 DeviceOpenInnerFacadeImpl 保持一致——数据权限统一由 controller 侧承担。
     */

    private static final int DEFAULT_DEVICE_LIMIT = 20;
    private static final int MAX_DEVICE_LIMIT = 200;
    private static final int DEFAULT_COMMAND_LIMIT = 20;
    private static final int MAX_COMMAND_LIMIT = 100;
    private static final int MAX_GROUP_MEMBERS = 500;
    private static final int DEFAULT_LOCATION_LIMIT = 20;
    private static final int MAX_LOCATION_LIMIT = 200;

    private final DeviceService deviceService;
    private final DeviceCommandService deviceCommandService;
    private final DeviceGroupRelService deviceGroupRelService;
    private final DeviceShadowService deviceShadowService;
    private final DeviceLocationService deviceLocationService;
    private final DeviceTimeseriesService deviceTimeseriesService;
    private final EchoService echoService;

    @Override
    public R<DeviceDetailsResultVO> getDevice(String deviceIdentification) {
        try {
            log.info("[mcp] getDevice deviceIdentification:{}", deviceIdentification);
            ArgumentAssert.notBlank(deviceIdentification, "设备标识不能为空");
            DeviceDetailsResultVO result;
            try {
                result = deviceService.findOneByDeviceIdentification(deviceIdentification);
            } catch (Exception notFound) {
                // 「设备不存在」与「不在你的数据范围内」必须是同一种结果：
                // 区分开等于告诉调用方这个标识在别的租户下存在
                log.info("[mcp] 设备不存在或不在数据范围内 deviceIdentification:{}", deviceIdentification);
                return R.success(null);
            }
            echoService.action(result);
            return R.success(result);
        } catch (BaseUncheckedException e) {
            log.warn("[mcp] 查询设备详情失败,deviceIdentification:{},原因:{}", deviceIdentification, e.getMessage());
            return R.fail(e.getMessage());
        } catch (Exception e) {
            log.error("[mcp] 查询设备详情失败,deviceIdentification:{}", deviceIdentification, e);
            return R.fail("查询设备详情失败: " + e.getMessage());
        }
    }

    @Override
    public R<List<DeviceMcpResultVO>> listDevices(String productIdentification, Long groupId,
                                                   Integer connectStatus, Integer limit) {
        try {
            log.info("[mcp] listDevices productIdentification:{}, groupId:{}, connectStatus:{}, limit:{}",
                    productIdentification, groupId, connectStatus, limit);
            int safeLimit = limit == null || limit <= 0 ? DEFAULT_DEVICE_LIMIT : Math.min(limit, MAX_DEVICE_LIMIT);

            DevicePageQuery model = new DevicePageQuery();
            model.setProductIdentification(productIdentification);
            model.setConnectStatus(connectStatus);

            if (groupId != null) {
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
            PageParams<DevicePageQuery> params = new PageParams<>();
            params.setModel(model);
            params.setCurrent(1);
            params.setSize((long) safeLimit);

            var page = deviceService.getPage(params);
            // 分页本就打了一次 count，用它的 total 回答「一共多少台」，
            // 比「多取一条判断还有更多」准确
            List<DeviceMcpResultVO> devices = page.getRecords().stream()
                    .map(record -> DeviceMcpConverter.toMcp(record).setTotal(page.getTotal()))
                    .toList();
            // 状态类字段是字典编码，不回显模型只能看到 0/1/2
            echoService.action(devices);
            return R.success(devices);
        } catch (BaseUncheckedException e) {
            log.warn("[mcp] 查询设备清单失败，原因:{}", e.getMessage());
            return R.fail(e.getMessage());
        } catch (Exception e) {
            log.error("[mcp] 查询设备清单失败", e);
            return R.fail("查询设备清单失败: " + e.getMessage());
        }
    }

    @Override
    public R<List<DeviceCommandMcpResultVO>> listDeviceCommands(String deviceIdentification, Integer status, Integer limit) {
        try {
            log.info("[mcp] listDeviceCommands deviceIdentification:{}, status:{}, limit:{}",
                    deviceIdentification, status, limit);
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
        } catch (BaseUncheckedException e) {
            log.warn("[mcp] 查询设备命令历史失败,deviceIdentification:{},原因:{}", deviceIdentification, e.getMessage());
            return R.fail(e.getMessage());
        } catch (Exception e) {
            log.error("[mcp] 查询设备命令历史失败,deviceIdentification:{}", deviceIdentification, e);
            return R.fail("查询设备命令历史失败: " + e.getMessage());
        }
    }

    @Override
    public R<DeviceShadowMcpResultVO> getDeviceShadowSnapshot(String deviceIdentification, String serviceCode,
                                                               Long startTime, Long endTime) {
        try {
            log.info("[mcp] getDeviceShadowSnapshot deviceIdentification:{}, serviceCode:{}, startTime:{}, endTime:{}",
                    deviceIdentification, serviceCode, startTime, endTime);
            ArgumentAssert.notBlank(deviceIdentification, "设备标识不能为空");

            DeviceDetailsResultVO device;
            try {
                device = deviceService.findOneByDeviceIdentification(deviceIdentification);
            } catch (Exception notFound) {
                log.info("[mcp] 设备不存在或不在数据范围内 deviceIdentification:{}", deviceIdentification);
                return R.success(null);
            }
            if (device == null) {
                return R.success(null);
            }

            DeviceShadowPageQuery query = new DeviceShadowPageQuery();
            query.setDeviceIdentification(deviceIdentification);
            query.setServiceCode(serviceCode);
            query.setStartTime(startTime);
            query.setEndTime(endTime);
            query.setVersionNo(device.getBoundProductVersionNo());
            ProductResultVO shadow = deviceShadowService.queryDeviceShadow(query);
            echoService.action(shadow);

            return R.success(DeviceShadowMcpResultVO.builder()
                    .deviceIdentification(deviceIdentification)
                    .deviceName(device.getDeviceName())
                    .productIdentification(device.getProductIdentification())
                    .productName(shadow == null ? null : shadow.getProductName())
                    .versionNo(device.getBoundProductVersionNo())
                    .services(shadow == null ? null : shadow.getServices())
                    .build());
        } catch (BaseUncheckedException e) {
            log.warn("[mcp] 查询设备影子快照失败,deviceIdentification:{},原因:{}", deviceIdentification, e.getMessage());
            return R.fail(e.getMessage());
        } catch (Exception e) {
            log.error("[mcp] 查询设备影子快照失败,deviceIdentification:{}", deviceIdentification, e);
            return R.fail("查询设备影子快照失败: " + e.getMessage());
        }
    }

    @Override
    public R<DeviceTimeseriesResultVO> queryTimeseries(String deviceIdentification, String serviceCode,
                                                        List<String> propertyCodes, Long startTime, Long endTime,
                                                        Integer maxPoints, Boolean raw) {
        try {
            log.info("[mcp] queryTimeseries deviceIdentification:{}, serviceCode:{}, raw:{}", deviceIdentification, serviceCode, raw);
            return R.success(deviceTimeseriesService.queryDeviceTimeseries(
                    DeviceTimeseriesQuery.builder()
                            .deviceIdentification(deviceIdentification).serviceCode(serviceCode)
                            .propertyCodes(propertyCodes).startTime(startTime).endTime(endTime)
                            .maxPoints(maxPoints).raw(raw).build()));
        } catch (BaseUncheckedException e) {
            log.warn("[mcp] 查询设备时序数据失败,deviceIdentification:{},原因:{}", deviceIdentification, e.getMessage());
            return R.fail(e.getMessage());
        } catch (Exception e) {
            log.error("[mcp] 查询设备时序数据失败,deviceIdentification:{}", deviceIdentification, e);
            return R.fail("查询设备时序数据失败: " + e.getMessage());
        }
    }

    @Override
    public R<DeviceMetricStatsResultVO> queryMetricStats(String deviceIdentification, String serviceCode,
                                                          List<String> propertyCodes, Long startTime, Long endTime) {
        try {
            log.info("[mcp] queryMetricStats deviceIdentification:{}, serviceCode:{}", deviceIdentification, serviceCode);
            return R.success(deviceTimeseriesService.queryMetricStats(
                    DeviceTimeseriesQuery.builder()
                            .deviceIdentification(deviceIdentification).serviceCode(serviceCode)
                            .propertyCodes(propertyCodes).startTime(startTime).endTime(endTime).build()));
        } catch (BaseUncheckedException e) {
            log.warn("[mcp] 查询属性区间统计失败,deviceIdentification:{},原因:{}", deviceIdentification, e.getMessage());
            return R.fail(e.getMessage());
        } catch (Exception e) {
            log.error("[mcp] 查询属性区间统计失败,deviceIdentification:{}", deviceIdentification, e);
            return R.fail("查询属性区间统计失败: " + e.getMessage());
        }
    }

    @Override
    public R<DeviceComparisonResultVO> compareDevices(List<String> deviceIdentifications, String serviceCode,
                                                       String propertyCode, Long startTime, Long endTime) {
        try {
            log.info("[mcp] compareDevices propertyCode:{}, devices:{}", propertyCode, deviceIdentifications);
            return R.success(deviceTimeseriesService.compareAcrossDevices(
                    deviceIdentifications, serviceCode, propertyCode, startTime, endTime));
        } catch (BaseUncheckedException e) {
            log.warn("[mcp] 多设备横向对比失败,propertyCode:{},原因:{}", propertyCode, e.getMessage());
            return R.fail(e.getMessage());
        } catch (Exception e) {
            log.error("[mcp] 多设备横向对比失败,propertyCode:{}", propertyCode, e);
            return R.fail("多设备横向对比失败: " + e.getMessage());
        }
    }

    @Override
    public R<List<DeviceLocationMcpResultVO>> listDeviceLocations(String deviceIdentifications, String provinceCode,
                                                                  String cityCode, String regionCode, Integer limit) {
        try {
            log.info("[mcp] listDeviceLocations deviceIdentifications:{}, provinceCode:{}, cityCode:{}, regionCode:{}",
                    deviceIdentifications, provinceCode, cityCode, regionCode);
            int safeLimit = limit == null || limit <= 0 ? DEFAULT_LOCATION_LIMIT : Math.min(limit, MAX_LOCATION_LIMIT);
            List<String> devices = splitIdentifications(deviceIdentifications);
            ArgumentAssert.isTrue(!devices.isEmpty() || StrUtil.isNotBlank(provinceCode)
                            || StrUtil.isNotBlank(cityCode) || StrUtil.isNotBlank(regionCode),
                    "至少给一个筛选条件：设备标识或行政区划编码。不带条件会把全部位置拉回来，对排查没有帮助");

            DeviceLocationPageQuery query = new DeviceLocationPageQuery();
            query.setDeviceIdentificationList(devices.isEmpty() ? null : devices);
            query.setProvinceCode(provinceCode);
            query.setCityCode(cityCode);
            query.setRegionCode(regionCode);

            return R.success(deviceLocationService.getDeviceLocationResultVOList(query)
                    .stream()
                    .limit(safeLimit + 1L)
                    .map(DeviceLocationMcpConverter::toMcp)
                    .toList());
        } catch (BaseUncheckedException e) {
            log.warn("[mcp] 查询设备位置失败，原因:{}", e.getMessage());
            return R.fail(e.getMessage());
        } catch (Exception e) {
            log.error("[mcp] 查询设备位置失败,deviceIdentifications:{}", deviceIdentifications, e);
            return R.fail("查询设备位置失败: " + e.getMessage());
        }
    }

    /** 分隔符放宽到中英文标点，理由见 DeviceMcpInnerController#splitIdentifications */
    private static List<String> splitIdentifications(String text) {
        if (StrUtil.isBlank(text)) {
            return List.of();
        }
        return Arrays.stream(text.split("[,，、\\s]+"))
                .map(String::trim)
                .filter(StrUtil::isNotBlank)
                .distinct()
                .toList();
    }

}
