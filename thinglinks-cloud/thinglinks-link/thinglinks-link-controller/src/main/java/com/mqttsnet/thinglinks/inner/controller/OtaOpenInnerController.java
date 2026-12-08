package com.mqttsnet.thinglinks.inner.controller;

import cn.hutool.core.util.StrUtil;
import com.alibaba.fastjson2.JSON;
import com.mqttsnet.basic.annotation.log.WebLog;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.base.request.PageParams;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.interfaces.echo.EchoService;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.converter.OtaPackageMcpConverter;
import com.mqttsnet.thinglinks.converter.OtaUpgradeRecordMcpConverter;
import com.mqttsnet.thinglinks.converter.OtaUpgradeTaskMcpConverter;
import com.mqttsnet.thinglinks.datascope.DataScopeHelper;
import com.mqttsnet.thinglinks.ota.dto.OtaUpgradeTasksResultDTO;
import com.mqttsnet.thinglinks.ota.dto.OtaUpgradesResultDTO;
import com.mqttsnet.thinglinks.ota.enumeration.OtaTaskRecordAppConfirmStatusEnum;
import com.mqttsnet.thinglinks.ota.service.OtaUpgradeRecordsService;
import com.mqttsnet.thinglinks.ota.service.OtaUpgradeTaskExecutionService;
import com.mqttsnet.thinglinks.ota.service.OtaUpgradeTasksService;
import com.mqttsnet.thinglinks.ota.service.OtaUpgradesService;
import com.mqttsnet.thinglinks.ota.vo.param.DeviceOtaUpgradeAppConfirmationParam;
import com.mqttsnet.thinglinks.ota.vo.query.OtaUpgradeRecordsPageQuery;
import com.mqttsnet.thinglinks.ota.vo.query.OtaUpgradeTasksPageQuery;
import com.mqttsnet.thinglinks.ota.vo.query.OtaUpgradesPageQuery;
import com.mqttsnet.thinglinks.ota.vo.result.DeviceOtaUpgradeAppConfirmationResultVO;
import com.mqttsnet.thinglinks.ota.vo.result.OtaPackageMcpResultVO;
import com.mqttsnet.thinglinks.ota.vo.result.OtaUpgradeRecordMcpResultVO;
import com.mqttsnet.thinglinks.ota.vo.result.OtaUpgradeRecordsSummaryResultVO;
import com.mqttsnet.thinglinks.ota.vo.result.OtaUpgradeTaskMcpResultVO;
import com.mqttsnet.thinglinks.protocol.vo.param.TopoOtaCommandResponseParam;
import com.mqttsnet.thinglinks.protocol.vo.param.TopoOtaListUpgradeableVersionsResponseParam;
import com.mqttsnet.thinglinks.protocol.vo.param.TopoOtaPullParam;
import com.mqttsnet.thinglinks.protocol.vo.param.TopoOtaPullResponseParam;
import com.mqttsnet.thinglinks.protocol.vo.param.TopoOtaReadResponseParam;
import com.mqttsnet.thinglinks.protocol.vo.param.TopoOtaReportParam;
import com.mqttsnet.thinglinks.protocol.vo.param.TopoOtaReportResponseParam;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.Parameters;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Description:
 * OTA相关内部接口（inner）
 * HTTP Interface 服务间 RPC(Nacos 直连、不过网关)：透传 TenantId、无需 Token；注意设置 ContextUtil.setTenantId(tenantId)。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2025/12/15
 */
@Slf4j
@RequiredArgsConstructor
@Validated
@RestController
@RequestMapping("/inner/otaOpen")
@Tag(name = "inner-OTA相关API")
public class OtaOpenInnerController {

    private final OtaUpgradeTaskExecutionService otaUpgradeTaskExecutionService;
    private final OtaUpgradeTasksService otaUpgradeTasksService;
    private final OtaUpgradeRecordsService otaUpgradeRecordsService;
    private final OtaUpgradesService otaUpgradesService;
    private final EchoService echoService;


    /**
     * Executes the OTA (Over-the-Air) upgrade tasks for a specific tenant identified by the tenant ID.
     * <p>
     * This method is responsible for initiating the execution of OTA upgrade tasks for a given tenant.
     * It requires the tenant's ID as a parameter. The method returns a list of results containing the details
     * of the executed OTA upgrade tasks.
     * </p>
     *
     * @param tenantId The ID of the tenant.
     */
    @Operation(summary = "执行OTA升级任务", description = "Executes the OTA upgrade tasks for a specific tenant.")
    @Parameters({
            @Parameter(name = "tenantId", description = "Tenant ID", required = true)
    })
    @PostMapping("/otaUpgradeTasksExecute")
    public R<?> otaUpgradeTasksExecute(@RequestParam("tenantId") Long tenantId) {
        ArgumentAssert.notNull(tenantId, "tenantId Cannot be null");
        log.info("Executing OTA Upgrade Tasks - Tenant ID: {}", tenantId);
        ContextUtil.setTenantId(tenantId);
        otaUpgradeTaskExecutionService.otaUpgradeTasksExecute(tenantId);
        return R.success();
    }

    /**
     * APP确认升级
     * <p>
     * 处理APP对升级任务的确认操作，通过状态机管理确认流程
     * 只有待确认状态的记录才能进行确认操作，确认后状态变更为已确认或已拒绝
     * </p>
     *
     * @param param APP确认升级参数
     * @return {@link DeviceOtaUpgradeAppConfirmationResultVO}  确认结果
     */
    @Operation(summary = "APP确认升级", description = "处理APP对升级任务的确认操作，通过状态机管理确认流程")
    @PostMapping("/otaUpgradeAppConfirmation")
    public R<DeviceOtaUpgradeAppConfirmationResultVO> otaUpgradeAppConfirmation(@RequestBody @Validated DeviceOtaUpgradeAppConfirmationParam param) {
        log.info("otaUpgradeAppConfirmation...OTA升级任务APP确认升级...param: {}", JSON.toJSONString(param));
        ContextUtil.setTenantId(param.getTenantId());
        try {
            return R.success(otaUpgradeTaskExecutionService.otaUpgradeAppConfirmation(param.getTaskId(), param.getDeviceIdentificationList(), param.getAppConfirmationStatus() ? OtaTaskRecordAppConfirmStatusEnum.CONFIRMED : OtaTaskRecordAppConfirmStatusEnum.REJECTED));
        } catch (BizException be) {
            return R.fail(be);
        } catch (Exception e) {
            log.error("OTA升级任务APP确认升级，系统异常: {}", e.getMessage(), e);
            return R.fail();
        }
    }

    /**
     * MQTT协议保存OTA升级记录
     *
     * @param topoOtaCommandResponseParam OTA命令响应参数
     * @return {@link R<TopoOtaCommandResponseParam>} 保存的OTA升级记录
     */
    @Operation(summary = "MQTT协议保存OTA升级记录", description = "MQTT协议保存OTA升级记录")
    @PostMapping("/saveOtaUpgradeRecordByMqtt")
    public R<TopoOtaCommandResponseParam> saveOtaUpgradeRecordByMqtt(@Valid @RequestBody TopoOtaCommandResponseParam topoOtaCommandResponseParam) {
        try {
            log.info("saveOtaUpgradeRecordByMqtt param:{}", JSON.toJSONString(topoOtaCommandResponseParam));
            TopoOtaCommandResponseParam savedRecord = otaUpgradeTasksService.saveOtaUpgradeRecordByMqtt(topoOtaCommandResponseParam);
            return R.success(savedRecord);
        } catch (Exception e) {
            log.error("保存OTA升级记录失败", e);
            return R.fail("Error saving OTA upgrade record: " + e.getMessage());
        }
    }

    /**
     * 北向API-保存OTA升级记录
     *
     * @param topoOtaCommandResponseParam OTA命令响应参数
     * @return {@link R<TopoOtaCommandResponseParam>} 保存的OTA升级记录
     */
    @Operation(summary = "北向API保存OTA升级记录", description = "北向API-保存OTA升级记录")
    @PostMapping("/saveOtaUpgradeRecordByNorthbound")
    @WebLog("北向API保存OTA升级记录")
    public R<TopoOtaCommandResponseParam> saveOtaUpgradeRecordByNorthbound(@Valid @RequestBody TopoOtaCommandResponseParam topoOtaCommandResponseParam) {
        try {
            log.info("saveOtaUpgradeRecordByNorthbound param:{}", JSON.toJSONString(topoOtaCommandResponseParam));
            TopoOtaCommandResponseParam savedRecord = otaUpgradeTasksService.saveUpgradeRecordByNorthbound(topoOtaCommandResponseParam);
            return R.success(savedRecord);
        } catch (Exception e) {
            log.error("保存OTA升级记录失败", e);
            return R.fail("保存OTA升级记录失败: " + e.getMessage());
        }
    }

    /**
     * MQTT协议拉取OTA信息
     *
     * @param topoOtaPullParam OTA拉取参数
     * @return {@link R<TopoOtaPullResponseParam>} OTA拉取响应结果
     */
    @Operation(summary = "MQTT协议拉取OTA信息", description = "MQTT协议拉取OTA信息")
    @PostMapping("/otaPullByMqtt")
    public R<TopoOtaPullResponseParam> otaPullByMqtt(@Valid @RequestBody TopoOtaPullParam topoOtaPullParam) {
        try {
            log.info("otaPullByMqtt param:{}", JSON.toJSONString(topoOtaPullParam));
            TopoOtaPullResponseParam savedResponse = otaUpgradeTasksService.otaPullByMqtt(topoOtaPullParam);
            return R.success(savedResponse);
        } catch (Exception e) {
            log.error("OTA拉取软固件信息失败", e);
            return R.fail("Error processing OTA pull event: " + e.getMessage());
        }
    }

    /**
     * 北向API-OTA拉取软固件信息
     *
     * @param topoOtaPullParam OTA拉取参数
     * @return {@link R<TopoOtaPullResponseParam>} OTA拉取响应结果
     */
    @Operation(summary = "北向API-OTA拉取软固件信息", description = "北向API-OTA拉取软固件信息")
    @PostMapping("/otaPullByNorthbound")
    @WebLog("北向API-OTA拉取软固件信息")
    public R<TopoOtaPullResponseParam> otaPullByNorthbound(@Valid @RequestBody TopoOtaPullParam topoOtaPullParam) {
        try {
            log.info("otaPullByNorthbound param:{}", JSON.toJSONString(topoOtaPullParam));
            TopoOtaPullResponseParam savedResponse = otaUpgradeTasksService.otaPullByNorthbound(topoOtaPullParam);
            return R.success(savedResponse);
        } catch (Exception e) {
            log.error("OTA拉取软固件信息失败", e);
            return R.fail("OTA拉取软固件信息失败: " + e.getMessage());
        }
    }

    /**
     * MQTT协议上报OTA信息
     *
     * @param topoOtaReportParam OTA上报参数
     * @return {@link R<TopoOtaReportResponseParam>} OTA上报响应结果
     */
    @Operation(summary = "MQTT协议上报OTA信息", description = "MQTT协议上报OTA信息")
    @PostMapping("/otaReportByMqtt")
    public R<TopoOtaReportResponseParam> otaReportByMqtt(@Valid @RequestBody TopoOtaReportParam topoOtaReportParam) {
        try {
            log.info("otaReportByMqtt param:{}", JSON.toJSONString(topoOtaReportParam));
            TopoOtaReportResponseParam savedResponse = otaUpgradeTasksService.otaReportByMqtt(topoOtaReportParam);
            return R.success(savedResponse);
        } catch (Exception e) {
            log.error("OTA上报软固件版本失败", e);
            return R.fail("Error processing OTA report event: " + e.getMessage());
        }
    }

    /**
     * 北向API-OTA上报软固件版本
     *
     * @param topoOtaReportParam OTA上报参数
     * @return {@link R<TopoOtaReportResponseParam>} OTA上报响应结果
     */
    @Operation(summary = "北向API-OTA上报软固件版本", description = "北向API-OTA上报软固件版本")
    @PostMapping("/otaReportByNorthbound")
    @WebLog("北向API-OTA上报软固件版本")
    public R<TopoOtaReportResponseParam> otaReportByNorthbound(@Valid @RequestBody TopoOtaReportParam topoOtaReportParam) {
        try {
            log.info("otaReportByNorthbound param:{}", JSON.toJSONString(topoOtaReportParam));
            TopoOtaReportResponseParam savedResponse = otaUpgradeTasksService.otaReportByNorthbound(topoOtaReportParam);
            return R.success(savedResponse);
        } catch (Exception e) {
            log.error("OTA上报软固件版本失败", e);
            return R.fail("OTA上报软固件版本失败: " + e.getMessage());
        }
    }

    /**
     * MQTT协议OTA读取响应
     *
     * @param topoOtaReadResponseParam OTA读取响应参数
     * @return {@link R<?>} OTA读取响应结果
     */
    @Operation(summary = "MQTT协议OTA读取响应", description = "MQTT协议OTA读取响应")
    @PostMapping("/otaReadResponseByMqtt")
    public R<?> otaReadResponseByMqtt(@Valid @RequestBody TopoOtaReadResponseParam topoOtaReadResponseParam) {
        try {
            log.info("otaReadResponseByMqtt param:{}", JSON.toJSONString(topoOtaReadResponseParam));
            otaUpgradeTasksService.otaReadResponseByMqtt(topoOtaReadResponseParam);
            return R.success();
        } catch (Exception e) {
            log.error("OTA读取设备软固件版本信息响应失败", e);
            return R.fail("Error processing OTA read response event: " + e.getMessage());
        }
    }

    /**
     * 北向API-OTA读取设备软固件版本信息响应
     *
     * @param topoOtaReadResponseParam OTA读取响应参数
     * @return {@link R<?>} OTA读取响应结果
     */
    @Operation(summary = "北向API-OTA读取设备软固件版本信息响应", description = "北向API-OTA读取设备软固件版本信息响应")
    @PostMapping("/otaReadResponseByNorthbound")
    @WebLog("北向API-OTA读取设备软固件版本信息响应")
    public R<?> otaReadResponseByNorthbound(@Valid @RequestBody TopoOtaReadResponseParam topoOtaReadResponseParam) {
        try {
            log.info("otaReadResponseByNorthbound param:{}", JSON.toJSONString(topoOtaReadResponseParam));
            otaUpgradeTasksService.otaReadResponseByNorthbound(topoOtaReadResponseParam);
            return R.success();
        } catch (Exception e) {
            log.error("OTA读取设备软固件版本信息响应失败", e);
            return R.fail("OTA读取设备软固件版本信息响应失败: " + e.getMessage());
        }
    }

    /**
     * 北向API-OTA获取可升级版本列表
     *
     * @param deviceIdentification 设备标识
     * @param packageType          包类型
     * @return {@link R<TopoOtaListUpgradeableVersionsResponseParam>} 可升级版本列表响应
     */
    @Operation(summary = "北向API-OTA获取可升级版本列表", description = "北向API-OTA获取可升级版本列表")
    @GetMapping("/getAvailableUpgradeVersions")
    @WebLog("北向API-OTA获取可升级版本列表")
    public R<TopoOtaListUpgradeableVersionsResponseParam> getAvailableUpgradeVersionsByNorthbound(
            @Parameter(description = "设备标识") @RequestParam("deviceIdentification") String deviceIdentification,
            @Parameter(description = "包类型") @RequestParam("packageType") Integer packageType) {
        try {
            log.info("getAvailableUpgradeVersionsByNorthbound params: deviceIdentification={}, packageType={}",
                    deviceIdentification, packageType);
            TopoOtaListUpgradeableVersionsResponseParam response = otaUpgradeTasksService.getAvailableUpgradeVersionsByNorthbound(
                    deviceIdentification, packageType);
            return R.success(response);
        } catch (Exception e) {
            log.error("OTA获取可升级版本列表失败", e);
            return R.fail("OTA获取可升级版本列表失败: " + e.getMessage());
        }
    }

    /** 与 OtaOpenInnerFacadeImpl(boot-impl) 保持一致，两条部署路径的行为不能漂 */
    private static final int DEFAULT_TASK_LIMIT = 20;
    private static final int MAX_TASK_LIMIT = 100;
    private static final int DEFAULT_RECORD_LIMIT = 20;
    private static final int MAX_RECORD_LIMIT = 200;
    private static final int DEFAULT_PACKAGE_LIMIT = 20;
    private static final int MAX_PACKAGE_LIMIT = 100;

    /**
     * 北向API-OTA升级任务清单
     *
     * <p>按产品筛选要绕一层：任务表不带产品标识，产品挂在升级包上，
     * 所以先由产品查出升级包 ID，再按 upgradeIdList 定位任务。
     *
     * <p>设备计数来自 {@code ota_upgrade_records} 的聚合，一个任务一次查询。
     * 所以先按 ID 倒序截断到 limit 再补计数，而不是查完全部任务的计数再截断。
     *
     * @param productIdentification 产品标识（选填）
     * @param taskStatus            任务状态（选填）
     * @param limit                 返回条数上限（选填）
     * @return 升级任务清单，多取一条用于判断是否被截断
     */
    @Operation(summary = "北向API-OTA升级任务清单", description = "北向API-按产品/状态筛选OTA升级任务，含每任务设备计数")
    @GetMapping("/listUpgradeTasksByNorthbound")
    public R<List<OtaUpgradeTaskMcpResultVO>> listUpgradeTasksByNorthbound(
            @Parameter(description = "产品标识（选填）") @RequestParam(value = "productIdentification", required = false) String productIdentification,
            @Parameter(description = "任务状态（选填）") @RequestParam(value = "taskStatus", required = false) Integer taskStatus,
            @Parameter(description = "返回条数上限（选填）") @RequestParam(value = "limit", required = false) Integer limit) {
        try {
            log.info("listUpgradeTasksByNorthbound productIdentification:{}, taskStatus:{}, limit:{}",
                    productIdentification, taskStatus, limit);
            int safeLimit = limit == null || limit <= 0 ? DEFAULT_TASK_LIMIT : Math.min(limit, MAX_TASK_LIMIT);

            OtaUpgradeTasksPageQuery query = new OtaUpgradeTasksPageQuery();
            query.setTaskStatus(taskStatus);
            if (StrUtil.isNotBlank(productIdentification)) {
                OtaUpgradesPageQuery packageQuery = new OtaUpgradesPageQuery();
                packageQuery.setProductIdentification(productIdentification);
                PageParams<OtaUpgradesPageQuery> packageParams = new PageParams<>();
                packageParams.setModel(packageQuery);
                packageParams.setCurrent(1);
                packageParams.setSize((long) MAX_PACKAGE_LIMIT);
                // startDataScope 是一次性的：拦截器取走后立刻清掉，所以每条查询前都要重新开
                DataScopeHelper.startDataScope("ota_upgrades");
                List<Long> upgradeIds = otaUpgradesService.getOtaUpgradesResultDTOPage(packageParams).getRecords()
                        .stream()
                        .map(OtaUpgradesResultDTO::getId)
                        .filter(Objects::nonNull)
                        .toList();
                if (upgradeIds.isEmpty()) {
                    // 该产品没有升级包，自然没有任务。少了这个短路会退化成「不限产品」查出全部任务
                    return R.success(List.of());
                }
                query.setUpgradeIdList(upgradeIds);
            }

            DataScopeHelper.startDataScope("ota_upgrade_tasks");
            List<OtaUpgradeTasksResultDTO> tasks = otaUpgradeTasksService.getUpgradeTaskDetailsList(query).stream()
                    .sorted(Comparator.comparing(OtaUpgradeTasksResultDTO::getId,
                            Comparator.nullsLast(Comparator.reverseOrder())))
                    .limit(safeLimit + 1L)
                    .toList();

            List<OtaUpgradeTaskMcpResultVO> result = tasks.stream()
                    .map(task -> OtaUpgradeTaskMcpConverter.toMcp(task, summaryOf(task.getId())))
                    .toList();
            // 状态类字段是字典编码，不回显模型只能看到 0/1/2
            echoService.action(result);
            return R.success(result);
        } catch (Exception e) {
            log.error("查询OTA升级任务清单失败", e);
            return R.fail("查询OTA升级任务清单失败: " + e.getMessage());
        }
    }

    /**
     * 北向API-OTA逐设备升级记录
     *
     * <p>{@code taskId} 与 {@code deviceIdentification} 至少给一个，否则会退化成
     * 「把这个租户所有升级记录捞一遍」。
     *
     * <p><b>刻意不开放时间区间</b>：{@code OtaUpgradeRecordsPageQuery} 的 startTime/endTime
     * 在 wrapper 里拼的是 {@code start_time <= ?} 与 {@code end_time >= ?}，
     * 筛的是「跨越该窗口」的记录而不是「落在窗口内」的，开放出去只会得到反直觉的结果。
     *
     * @param taskId               任务ID（与设备标识至少给一个）
     * @param deviceIdentification 设备标识（与任务ID至少给一个）
     * @param upgradeStatus        升级状态（选填）
     * @param limit                返回条数上限（选填）
     * @return 逐设备升级记录，多取一条用于判断是否被截断
     */
    @Operation(summary = "北向API-OTA升级记录", description = "北向API-按任务或设备查OTA逐设备升级记录")
    @GetMapping("/listUpgradeRecordsByNorthbound")
    public R<List<OtaUpgradeRecordMcpResultVO>> listUpgradeRecordsByNorthbound(
            @Parameter(description = "任务ID（选填，与设备标识至少给一个）") @RequestParam(value = "taskId", required = false) Long taskId,
            @Parameter(description = "设备标识（选填，与任务ID至少给一个）") @RequestParam(value = "deviceIdentification", required = false) String deviceIdentification,
            @Parameter(description = "升级状态（选填）") @RequestParam(value = "upgradeStatus", required = false) Integer upgradeStatus,
            @Parameter(description = "返回条数上限（选填）") @RequestParam(value = "limit", required = false) Integer limit) {
        try {
            log.info("listUpgradeRecordsByNorthbound taskId:{}, deviceIdentification:{}, upgradeStatus:{}, limit:{}",
                    taskId, deviceIdentification, upgradeStatus, limit);
            ArgumentAssert.isFalse(taskId == null && StrUtil.isBlank(deviceIdentification),
                    "任务ID与设备标识至少要给一个");
            int safeLimit = limit == null || limit <= 0 ? DEFAULT_RECORD_LIMIT : Math.min(limit, MAX_RECORD_LIMIT);

            OtaUpgradeRecordsPageQuery query = new OtaUpgradeRecordsPageQuery();
            query.setTaskId(taskId);
            query.setDeviceIdentification(deviceIdentification);
            query.setUpgradeStatus(upgradeStatus);
            PageParams<OtaUpgradeRecordsPageQuery> params = new PageParams<>();
            params.setModel(query);
            params.setCurrent(1);
            params.setSize(safeLimit + 1L);

            DataScopeHelper.startDataScope("ota_upgrade_records");
            List<OtaUpgradeRecordMcpResultVO> result =
                    otaUpgradeRecordsService.getOtaUpgradeRecordsResultVOPage(params).getRecords().stream()
                            .map(OtaUpgradeRecordMcpConverter::toMcp)
                            .toList();
            echoService.action(result);
            return R.success(result);
        } catch (Exception e) {
            log.error("查询OTA升级记录失败", e);
            return R.fail("查询OTA升级记录失败: " + e.getMessage());
        }
    }

    /**
     * 北向API-OTA升级包清单
     *
     * <p>走分页查询而不是 {@code getOtaUpgradesResultDTOList}：后者的 wrapper 只认 id / ids / status，
     * 产品标识与包类型传了会被静默丢掉，筛不动。
     *
     * @param productIdentification 产品标识（选填）
     * @param packageType           升级包类型（选填）
     * @param limit                 返回条数上限（选填）
     * @return 升级包清单，多取一条用于判断是否被截断
     */
    @Operation(summary = "北向API-OTA升级包清单", description = "北向API-按产品/类型筛选OTA升级包，回答能升到哪些版本")
    @GetMapping("/listUpgradePackagesByNorthbound")
    public R<List<OtaPackageMcpResultVO>> listUpgradePackagesByNorthbound(
            @Parameter(description = "产品标识（选填）") @RequestParam(value = "productIdentification", required = false) String productIdentification,
            @Parameter(description = "升级包类型（选填）") @RequestParam(value = "packageType", required = false) Integer packageType,
            @Parameter(description = "返回条数上限（选填）") @RequestParam(value = "limit", required = false) Integer limit) {
        try {
            log.info("listUpgradePackagesByNorthbound productIdentification:{}, packageType:{}, limit:{}",
                    productIdentification, packageType, limit);
            int safeLimit = limit == null || limit <= 0 ? DEFAULT_PACKAGE_LIMIT : Math.min(limit, MAX_PACKAGE_LIMIT);

            OtaUpgradesPageQuery query = new OtaUpgradesPageQuery();
            query.setProductIdentification(productIdentification);
            query.setPackageType(packageType);
            PageParams<OtaUpgradesPageQuery> params = new PageParams<>();
            params.setModel(query);
            params.setCurrent(1);
            params.setSize(safeLimit + 1L);

            DataScopeHelper.startDataScope("ota_upgrades");
            List<OtaPackageMcpResultVO> result =
                    otaUpgradesService.getOtaUpgradesResultDTOPage(params).getRecords().stream()
                            .map(OtaPackageMcpConverter::toMcp)
                            .toList();
            echoService.action(result);
            return R.success(result);
        } catch (Exception e) {
            log.error("查询OTA升级包清单失败", e);
            return R.fail("查询OTA升级包清单失败: " + e.getMessage());
        }
    }

    /** 计数查不到时返回 null，让「没查到」与「一台都没有」在出参里能区分开 */
    private OtaUpgradeRecordsSummaryResultVO summaryOf(Long taskId) {
        if (taskId == null) {
            return null;
        }
        try {
            DataScopeHelper.startDataScope("ota_upgrade_records");
            return otaUpgradeRecordsService.getOtaUpgradeRecordsSummary(taskId);
        } catch (Exception e) {
            log.warn("查询OTA任务设备计数失败, taskId={}", taskId, e);
            return null;
        }
    }

}
