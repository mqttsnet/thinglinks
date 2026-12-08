package com.mqttsnet.thinglinks.inner.controller;

import com.mqttsnet.thinglinks.device.vo.result.DeviceLocationMcpResultVO;
import com.mqttsnet.thinglinks.device.vo.query.DeviceLocationPageQuery;
import com.mqttsnet.thinglinks.device.service.DeviceLocationService;
import com.mqttsnet.thinglinks.converter.DeviceLocationMcpConverter;
import com.mqttsnet.basic.exception.BaseUncheckedException;
import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.base.request.PageParams;
import com.mqttsnet.basic.interfaces.echo.EchoService;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.converter.DeviceCommandMcpConverter;
import com.mqttsnet.thinglinks.converter.DeviceMcpConverter;
import com.mqttsnet.thinglinks.datascope.DataScopeHelper;
import com.mqttsnet.thinglinks.device.service.DeviceCommandService;
import com.mqttsnet.thinglinks.device.service.group.DeviceGroupRelService;
import com.mqttsnet.thinglinks.device.service.DeviceService;
import com.mqttsnet.thinglinks.device.service.DeviceShadowService;
import com.mqttsnet.thinglinks.device.service.DeviceTimeseriesService;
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
import com.mqttsnet.thinglinks.product.vo.result.ProductResultVO;
import com.mqttsnet.thinglinks.protocol.vo.result.DeviceCommandResultVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Comparator;
import java.util.Arrays;
import java.util.List;

/**
 * 设备-MCP 内部接口
 * HTTP Interface 服务间 RPC(Nacos 直连、不过网关)：无需 Token；网关拒绝外部访问。
 *
 * <p><b>与 {@code /inner/deviceOpen} 的分工</b>：那组带 {@code ByNorthbound} 后缀的端点是
 * <b>北向</b>语义，openapi 模块对外开放；本组只服务 AI 服务的 MCP 工具，两边互不影响——
 * 混在一起的话，MCP 这边为模型做的裁剪与数据权限收窄会一并改掉对外接口的行为。
 *
 * <p>业务逻辑不重复实现，一律复用 service 层；本类只做数据权限、上限收敛与出参裁剪。
 *
 * <p><b>凡是查数据的方法都必须 {@code DataScopeHelper.startDataScope("主表名")}。</b>
 * 它是一次性的（用完即清），所以每个方法各调各的；跨两张表查询时要分别开。
 *
 * <p>只读。设备的增删改与命令下发不在此开放——本服务是只读诊断入口。
 *
 * @author mqttsnet
 * @date 2026-08-18
 */
@Slf4j
@RestController
@RequestMapping("/inner/mcp/device")
@RequiredArgsConstructor
@Tag(name = "inner-设备MCP接口")
public class DeviceMcpInnerController {

    /** 设备清单的缺省值与硬上限 */
    private static final int DEFAULT_DEVICE_LIMIT = 20;
    private static final int MAX_DEVICE_LIMIT = 200;

    /** 命令历史的缺省值与硬上限 */
    private static final int DEFAULT_COMMAND_LIMIT = 20;
    private static final int MAX_COMMAND_LIMIT = 100;

    /** 单次按分组筛选的成员上限：分组成员要拼进 in (...)，太大就是一条巨型 SQL */
    private static final int MAX_GROUP_MEMBERS = 500;

    /** 位置清单的默认与上限条数：地理排查一次看几十条足够，再多模型也读不动 */
    private static final int DEFAULT_LOCATION_LIMIT = 20;

    private static final int MAX_LOCATION_LIMIT = 200;

    private final DeviceService deviceService;
    private final DeviceCommandService deviceCommandService;
    private final DeviceGroupRelService deviceGroupRelService;
    private final DeviceShadowService deviceShadowService;
    private final DeviceLocationService deviceLocationService;
    private final DeviceTimeseriesService deviceTimeseriesService;
    private final EchoService echoService;

    /**
     * 设备详情。
     *
     * @param deviceIdentification 设备标识
     * @return 设备详情；不存在或不在数据范围内时 data 为 null
     */
    @Operation(summary = "MCP设备详情", description = "所属产品与版本、在线状态、最后心跳、软硬件版本")
    @GetMapping("/getDevice")
    public R<DeviceDetailsResultVO> getDevice(
            @Parameter(description = "设备标识", required = true) @RequestParam("deviceIdentification") String deviceIdentification) {
        try {
            log.info("[mcp] getDevice deviceIdentification:{}", deviceIdentification);
            ArgumentAssert.notBlank(deviceIdentification, "设备标识不能为空");
            DataScopeHelper.startDataScope("device");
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

    /**
     * 设备清单。<b>唯一一个不给设备标识就能拉数据的入口</b>，条数上限是硬约束而非优化。
     *
     * @param productIdentification 产品标识（选填）
     * @param groupId               设备分组ID（选填）
     * @param connectStatus         连接状态（选填）
     * @param limit                 返回条数上限（选填）
     * @return 设备清单
     */
    @Operation(summary = "MCP设备清单", description = "按产品/分组/连接状态筛选设备，带条数上限")
    @GetMapping("/listDevices")
    public R<List<DeviceMcpResultVO>> listDevices(
            @Parameter(description = "产品标识（选填）") @RequestParam(value = "productIdentification", required = false) String productIdentification,
            @Parameter(description = "设备分组ID（选填）") @RequestParam(value = "groupId", required = false) Long groupId,
            @Parameter(description = "连接状态（选填）") @RequestParam(value = "connectStatus", required = false) Integer connectStatus,
            @Parameter(description = "返回条数上限（选填）") @RequestParam(value = "limit", required = false) Integer limit) {
        try {
            log.info("[mcp] listDevices productIdentification:{}, groupId:{}, connectStatus:{}, limit:{}",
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

    /**
     * 设备命令历史。<b>只读</b>，不提供下发。
     *
     * @param deviceIdentification 设备标识
     * @param status               命令状态（选填）
     * @param limit                返回条数上限（选填）
     * @return 命令历史，按下发时间倒序
     */
    @Operation(summary = "MCP设备命令历史", description = "查询设备的命令下发历史，只读")
    @GetMapping("/listDeviceCommands")
    public R<List<DeviceCommandMcpResultVO>> listDeviceCommands(
            @Parameter(description = "设备标识", required = true) @RequestParam("deviceIdentification") String deviceIdentification,
            @Parameter(description = "命令状态（选填）") @RequestParam(value = "status", required = false) Integer status,
            @Parameter(description = "返回条数上限（选填）") @RequestParam(value = "limit", required = false) Integer limit) {
        try {
            log.info("[mcp] listDeviceCommands deviceIdentification:{}, status:{}, limit:{}",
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
        } catch (BaseUncheckedException e) {
            log.warn("[mcp] 查询设备命令历史失败,deviceIdentification:{},原因:{}", deviceIdentification, e.getMessage());
            return R.fail(e.getMessage());
        } catch (Exception e) {
            log.error("[mcp] 查询设备命令历史失败,deviceIdentification:{}", deviceIdentification, e);
            return R.fail("查询设备命令历史失败: " + e.getMessage());
        }
    }

    /**
     * 设备影子快照：带数据权限的设备解析 + 影子取数，一次返回。
     *
     * <p>数据权限只能加在设备那次 MyBatis 查询上：影子取数走「Redis 缓存 → TDengine」，
     * 缓存命中时一条 SQL 都不发，{@code DataScopeHelper} 没有 where 可拼。
     * 版本也钉在同一次调用里——分两跳的话，两跳之间 OTA 有可能把绑定版本切走。
     *
     * @param deviceIdentification 设备标识
     * @param serviceCode          服务编码（选填）
     * @param startTime            开始时间戳，19 位纳秒（选填）
     * @param endTime              结束时间戳，19 位纳秒（选填）
     * @return 影子快照；设备不存在或不在数据范围内时 data 为 null
     */
    @Operation(summary = "MCP设备影子快照", description = "带数据权限的设备解析与影子取数，一次返回")
    @GetMapping("/getDeviceShadowSnapshot")
    public R<DeviceShadowMcpResultVO> getDeviceShadowSnapshot(
            @Parameter(description = "设备标识", required = true) @RequestParam("deviceIdentification") String deviceIdentification,
            @Parameter(description = "服务编码（选填）") @RequestParam(value = "serviceCode", required = false) String serviceCode,
            @Parameter(description = "开始时间戳，19 位纳秒（选填）") @RequestParam(value = "startTime", required = false) Long startTime,
            @Parameter(description = "结束时间戳，19 位纳秒（选填）") @RequestParam(value = "endTime", required = false) Long endTime) {
        try {
            log.info("[mcp] getDeviceShadowSnapshot deviceIdentification:{}, serviceCode:{}, startTime:{}, endTime:{}",
                    deviceIdentification, serviceCode, startTime, endTime);
            ArgumentAssert.notBlank(deviceIdentification, "设备标识不能为空");
            DataScopeHelper.startDataScope("device");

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

    /**
     * 设备时序数据。默认按区间跨度降采样，{@code raw=true} 时返回原始上报行。
     */
    @Operation(summary = "MCP设备时序数据", description = "按时间区间查询属性变化，服务端降采样；raw=true 返回原始行")
    @GetMapping("/queryTimeseries")
    public R<DeviceTimeseriesResultVO> queryTimeseries(
            @Parameter(description = "设备标识", required = true) @RequestParam("deviceIdentification") String deviceIdentification,
            @Parameter(description = "服务编码（选填）") @RequestParam(value = "serviceCode", required = false) String serviceCode,
            @Parameter(description = "属性编码清单（选填）") @RequestParam(value = "propertyCodes", required = false) List<String> propertyCodes,
            @Parameter(description = "开始时间戳，19 位纳秒", required = true) @RequestParam("startTime") Long startTime,
            @Parameter(description = "结束时间戳，19 位纳秒", required = true) @RequestParam("endTime") Long endTime,
            @Parameter(description = "期望的最大数据点数（选填）") @RequestParam(value = "maxPoints", required = false) Integer maxPoints,
            @Parameter(description = "true 返回原始上报行、不分窗（选填）") @RequestParam(value = "raw", required = false) Boolean raw) {
        try {
            log.info("[mcp] queryTimeseries deviceIdentification:{}, serviceCode:{}, raw:{}", deviceIdentification, serviceCode, raw);
            DataScopeHelper.startDataScope("device");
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

    /**
     * 属性区间统计（不分窗）。<b>不能拿降采样序列自己算</b>——那是「均值的均值」。
     */
    @Operation(summary = "MCP属性区间统计", description = "整个区间聚合成一组数，不分窗")
    @GetMapping("/queryMetricStats")
    public R<DeviceMetricStatsResultVO> queryMetricStats(
            @Parameter(description = "设备标识", required = true) @RequestParam("deviceIdentification") String deviceIdentification,
            @Parameter(description = "服务编码（选填）") @RequestParam(value = "serviceCode", required = false) String serviceCode,
            @Parameter(description = "属性编码清单（选填）") @RequestParam(value = "propertyCodes", required = false) List<String> propertyCodes,
            @Parameter(description = "开始时间戳，19 位纳秒", required = true) @RequestParam("startTime") Long startTime,
            @Parameter(description = "结束时间戳，19 位纳秒", required = true) @RequestParam("endTime") Long endTime) {
        try {
            log.info("[mcp] queryMetricStats deviceIdentification:{}, serviceCode:{}", deviceIdentification, serviceCode);
            DataScopeHelper.startDataScope("device");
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

    /**
     * 多设备同属性横向对比。只有同产品同绑定版本的设备才在同一张时序表里、才可比。
     */
    @Operation(summary = "MCP多设备横向对比", description = "同一属性在多台设备间的区间统计对比")
    @GetMapping("/compareDevices")
    public R<DeviceComparisonResultVO> compareDevices(
            @Parameter(description = "设备标识清单，逗号分隔", required = true) @RequestParam("deviceIdentifications") List<String> deviceIdentifications,
            @Parameter(description = "服务编码（选填）") @RequestParam(value = "serviceCode", required = false) String serviceCode,
            @Parameter(description = "被对比的属性编码", required = true) @RequestParam("propertyCode") String propertyCode,
            @Parameter(description = "开始时间戳，19 位纳秒", required = true) @RequestParam("startTime") Long startTime,
            @Parameter(description = "结束时间戳，19 位纳秒", required = true) @RequestParam("endTime") Long endTime) {
        try {
            log.info("[mcp] compareDevices propertyCode:{}, devices:{}", propertyCode, deviceIdentifications);
            DataScopeHelper.startDataScope("device");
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

    /**
     * 设备位置。按设备标识查，或按行政区划圈一批。
     *
     * <p><b>空清单是"没录入位置"，不是"设备不存在"。</b>位置与设备档案分表，
     * 设备正常在线却没录位置是常态；把空结果读成设备有问题会误导排查方向。
     *
     * <p>行政区划筛选走 {@code device_location} 自己的数据权限，与设备表的收窄互不替代：
     * 一台设备的档案在你的范围内，不代表它的位置记录也在。
     */
    @Operation(summary = "MCP设备位置", description = "按设备标识或行政区划查询设备地理位置")
    @GetMapping("/listDeviceLocations")
    public R<List<DeviceLocationMcpResultVO>> listDeviceLocations(
            @Parameter(description = "设备标识（选填），多个用逗号分隔") @RequestParam(value = "deviceIdentifications", required = false) String deviceIdentifications,
            @Parameter(description = "省级行政区编码（选填）") @RequestParam(value = "provinceCode", required = false) String provinceCode,
            @Parameter(description = "地市级行政区编码（选填）") @RequestParam(value = "cityCode", required = false) String cityCode,
            @Parameter(description = "区县级行政区编码（选填）") @RequestParam(value = "regionCode", required = false) String regionCode,
            @Parameter(description = "返回条数上限（选填）") @RequestParam(value = "limit", required = false) Integer limit) {
        try {
            log.info("[mcp] listDeviceLocations deviceIdentifications:{}, provinceCode:{}, cityCode:{}, regionCode:{}",
                    deviceIdentifications, provinceCode, cityCode, regionCode);
            int safeLimit = limit == null || limit <= 0 ? DEFAULT_LOCATION_LIMIT : Math.min(limit, MAX_LOCATION_LIMIT);
            List<String> devices = splitIdentifications(deviceIdentifications);
            ArgumentAssert.isTrue(!devices.isEmpty() || StrUtil.isNotBlank(provinceCode)
                            || StrUtil.isNotBlank(cityCode) || StrUtil.isNotBlank(regionCode),
                    "至少给一个筛选条件：设备标识或行政区划编码。不带条件会把全部位置拉回来，对排查没有帮助");

            DataScopeHelper.startDataScope("device_location");
            DeviceLocationPageQuery query = new DeviceLocationPageQuery();
            query.setDeviceIdentificationList(devices.isEmpty() ? null : devices);
            query.setProvinceCode(provinceCode);
            query.setCityCode(cityCode);
            query.setRegionCode(regionCode);

            List<DeviceLocationMcpResultVO> locations = deviceLocationService.getDeviceLocationResultVOList(query)
                    .stream()
                    // 下游没有分页，只能取回后截断；多取一条用于判断有没有被截
                    .limit(safeLimit + 1L)
                    .map(DeviceLocationMcpConverter::toMcp)
                    .toList();
            return R.success(locations);
        } catch (BaseUncheckedException e) {
            log.warn("[mcp] 查询设备位置失败，原因:{}", e.getMessage());
            return R.fail(e.getMessage());
        } catch (Exception e) {
            log.error("[mcp] 查询设备位置失败,deviceIdentifications:{}", deviceIdentifications, e);
            return R.fail("查询设备位置失败: " + e.getMessage());
        }
    }


    /**
     * 切设备标识清单。分隔符放宽到中英文逗号、顿号与空白——
     * 模型转述用户的一串设备时，用的常常是中文标点，按纯英文逗号切会得到一个连在一起的长串，
     * 然后静默查不到，看上去像"这些设备不存在"。
     */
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
