package com.mqttsnet.thinglinks.link.facade;

import cn.hutool.core.util.StrUtil;
import com.alibaba.fastjson2.JSON;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.base.request.PageParams;
import com.mqttsnet.basic.interfaces.echo.EchoService;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.converter.OtaPackageMcpConverter;
import com.mqttsnet.thinglinks.converter.OtaUpgradeRecordMcpConverter;
import com.mqttsnet.thinglinks.converter.OtaUpgradeTaskMcpConverter;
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
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Description:
 * OTA相关开放接口实现类
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2025/12/26
 */
@Slf4j
@Service
public class OtaOpenInnerFacadeImpl implements OtaOpenInnerFacade {

    @Autowired
    private OtaUpgradeTaskExecutionService otaUpgradeTaskExecutionService;

    @Autowired
    private OtaUpgradeTasksService otaUpgradeTasksService;

    @Autowired
    private OtaUpgradeRecordsService otaUpgradeRecordsService;

    @Autowired
    private OtaUpgradesService otaUpgradesService;

    @Autowired
    private EchoService echoService;

    @Override
    public R<DeviceOtaUpgradeAppConfirmationResultVO> otaUpgradeAppConfirmation(DeviceOtaUpgradeAppConfirmationParam param) {
        try {
            log.info("otaUpgradeAppConfirmation param: {}", JSON.toJSONString(param));
            return R.success(otaUpgradeTaskExecutionService.otaUpgradeAppConfirmation(param.getTaskId(), param.getDeviceIdentificationList(), param.getAppConfirmationStatus() ? OtaTaskRecordAppConfirmStatusEnum.CONFIRMED : OtaTaskRecordAppConfirmStatusEnum.REJECTED));
        } catch (Exception e) {
            log.error("otaUpgradeAppConfirmation failed: {}", e.getMessage(), e);
            return R.fail("Error processing OTA upgrade app confirmation: " + e.getMessage());
        }
    }

    @Override
    public R<TopoOtaCommandResponseParam> saveOtaUpgradeRecordByMqtt(TopoOtaCommandResponseParam topoOtaCommandResponseParam) {
        try {
            log.info("saveOtaUpgradeRecordByMqtt param:{}", JSON.toJSONString(topoOtaCommandResponseParam));
            TopoOtaCommandResponseParam savedRecord = otaUpgradeTasksService.saveOtaUpgradeRecordByMqtt(topoOtaCommandResponseParam);
            return R.success(savedRecord);
        } catch (Exception e) {
            log.error("保存OTA升级记录失败", e);
            return R.fail("Error saving OTA upgrade record: " + e.getMessage());
        }
    }

    @Override
    public R<TopoOtaCommandResponseParam> saveOtaUpgradeRecordByNorthbound(TopoOtaCommandResponseParam topoOtaCommandResponseParam) {
        log.info("saveOtaUpgradeRecordByNorthbound param:{}", JSON.toJSONString(topoOtaCommandResponseParam));
        try {
            TopoOtaCommandResponseParam savedRecord = otaUpgradeTasksService.saveUpgradeRecordByNorthbound(topoOtaCommandResponseParam);
            return R.success(savedRecord);
        } catch (Exception e) {
            log.error("保存OTA升级记录失败", e);
            return R.fail("保存OTA升级记录失败: " + e.getMessage());
        }
    }

    @Override
    public R<TopoOtaPullResponseParam> otaPullByMqtt(TopoOtaPullParam topoOtaPullParam) {
        try {
            log.info("otaPullByMqtt param:{}", JSON.toJSONString(topoOtaPullParam));
            TopoOtaPullResponseParam savedResponse = otaUpgradeTasksService.otaPullByMqtt(topoOtaPullParam);
            return R.success(savedResponse);
        } catch (Exception e) {
            log.error("OTA拉取软固件信息失败", e);
            return R.fail("Error processing OTA pull event: " + e.getMessage());
        }
    }

    @Override
    public R<TopoOtaPullResponseParam> otaPullByNorthbound(TopoOtaPullParam topoOtaPullParam) {
        log.info("otaPullByNorthbound param:{}", JSON.toJSONString(topoOtaPullParam));
        try {
            TopoOtaPullResponseParam savedResponse = otaUpgradeTasksService.otaPullByNorthbound(topoOtaPullParam);
            return R.success(savedResponse);
        } catch (Exception e) {
            log.error("OTA拉取软固件信息失败", e);
            return R.fail("OTA拉取软固件信息失败: " + e.getMessage());
        }
    }

    @Override
    public R<TopoOtaReportResponseParam> otaReportByMqtt(TopoOtaReportParam topoOtaReportParam) {
        try {
            log.info("otaReportByMqtt param:{}", JSON.toJSONString(topoOtaReportParam));
            TopoOtaReportResponseParam savedResponse = otaUpgradeTasksService.otaReportByMqtt(topoOtaReportParam);
            return R.success(savedResponse);
        } catch (Exception e) {
            log.error("OTA上报软固件版本失败", e);
            return R.fail("Error processing OTA report event: " + e.getMessage());
        }
    }

    @Override
    public R<TopoOtaReportResponseParam> otaReportByNorthbound(TopoOtaReportParam topoOtaReportParam) {
        log.info("otaReportByNorthbound param:{}", JSON.toJSONString(topoOtaReportParam));
        try {
            TopoOtaReportResponseParam savedResponse = otaUpgradeTasksService.otaReportByNorthbound(topoOtaReportParam);
            return R.success(savedResponse);
        } catch (Exception e) {
            log.error("OTA上报软固件版本失败", e);
            return R.fail("OTA上报软固件版本失败: " + e.getMessage());
        }
    }

    @Override
    public R<?> otaReadResponseByMqtt(TopoOtaReadResponseParam topoOtaReadResponseParam) {
        try {
            log.info("otaReadResponseByMqtt param:{}", JSON.toJSONString(topoOtaReadResponseParam));
            otaUpgradeTasksService.otaReadResponseByMqtt(topoOtaReadResponseParam);
            return R.success();
        } catch (Exception e) {
            log.error("OTA读取设备软固件版本信息响应失败", e);
            return R.fail("Error processing OTA read response event: " + e.getMessage());
        }
    }

    @Override
    public R<?> otaReadResponseByNorthbound(TopoOtaReadResponseParam topoOtaReadResponseParam) {
        log.info("otaReadResponseByNorthbound param:{}", JSON.toJSONString(topoOtaReadResponseParam));
        try {
            otaUpgradeTasksService.otaReadResponseByNorthbound(topoOtaReadResponseParam);
            return R.success();
        } catch (Exception e) {
            log.error("OTA读取设备软固件版本信息响应失败", e);
            return R.fail("OTA读取设备软固件版本信息响应失败: " + e.getMessage());
        }
    }

    @Override
    public R<TopoOtaListUpgradeableVersionsResponseParam> getAvailableUpgradeVersionsByNorthbound(String deviceIdentification, Integer packageType) {
        log.info("getAvailableUpgradeVersionsByNorthbound params: deviceIdentification={}, packageType={}",
                deviceIdentification, packageType);
        try {
            TopoOtaListUpgradeableVersionsResponseParam response = otaUpgradeTasksService.getAvailableUpgradeVersionsByNorthbound(
                    deviceIdentification, packageType);
            return R.success(response);
        } catch (Exception e) {
            log.error("OTA获取可升级版本列表失败", e);
            return R.fail("OTA获取可升级版本列表失败: " + e.getMessage());
        }
    }

    /** 与 OtaOpenInnerController 保持一致，两条部署路径的行为不能漂 */
    private static final int DEFAULT_TASK_LIMIT = 20;
    private static final int MAX_TASK_LIMIT = 100;
    private static final int DEFAULT_RECORD_LIMIT = 20;
    private static final int MAX_RECORD_LIMIT = 200;
    private static final int DEFAULT_PACKAGE_LIMIT = 20;
    private static final int MAX_PACKAGE_LIMIT = 100;

    @Override
    public R<List<OtaUpgradeTaskMcpResultVO>> listUpgradeTasksByNorthbound(String productIdentification,
                                                                          Integer taskStatus, Integer limit) {
        try {
            int safeLimit = limit == null || limit <= 0 ? DEFAULT_TASK_LIMIT : Math.min(limit, MAX_TASK_LIMIT);

            OtaUpgradeTasksPageQuery query = new OtaUpgradeTasksPageQuery();
            query.setTaskStatus(taskStatus);
            if (StrUtil.isNotBlank(productIdentification)) {
                // 任务表不带产品标识，产品挂在升级包上：先由产品解析出升级包再按包定位任务
                OtaUpgradesPageQuery packageQuery = new OtaUpgradesPageQuery();
                packageQuery.setProductIdentification(productIdentification);
                PageParams<OtaUpgradesPageQuery> packageParams = new PageParams<>();
                packageParams.setModel(packageQuery);
                packageParams.setCurrent(1);
                packageParams.setSize((long) MAX_PACKAGE_LIMIT);
                List<Long> upgradeIds = otaUpgradesService.getOtaUpgradesResultDTOPage(packageParams).getRecords()
                        .stream()
                        .map(OtaUpgradesResultDTO::getId)
                        .filter(Objects::nonNull)
                        .toList();
                if (upgradeIds.isEmpty()) {
                    // 该产品没有升级包，自然没有任务。不加这个短路会退化成「不限产品」查出全部任务
                    return R.success(List.of());
                }
                query.setUpgradeIdList(upgradeIds);
            }

            // getUpgradeTaskDetailsList 没有条数上限，先按 ID 倒序截断再逐个补计数，
            // 免得任务多时白查一堆用不上的计数
            List<OtaUpgradeTasksResultDTO> tasks = otaUpgradeTasksService.getUpgradeTaskDetailsList(query).stream()
                    .sorted(Comparator.comparing(OtaUpgradeTasksResultDTO::getId,
                            Comparator.nullsLast(Comparator.reverseOrder())))
                    .limit(safeLimit + 1L)
                    .toList();

            List<OtaUpgradeTaskMcpResultVO> result = tasks.stream()
                    .map(task -> OtaUpgradeTaskMcpConverter.toMcp(task, summaryOf(task.getId())))
                    .toList();
            echoService.action(result);
            return R.success(result);
        } catch (Exception e) {
            log.error("查询OTA升级任务清单失败", e);
            return R.fail("查询OTA升级任务清单失败: " + e.getMessage());
        }
    }

    @Override
    public R<List<OtaUpgradeRecordMcpResultVO>> listUpgradeRecordsByNorthbound(Long taskId, String deviceIdentification,
                                                                              Integer upgradeStatus, Integer limit) {
        try {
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

    @Override
    public R<List<OtaPackageMcpResultVO>> listUpgradePackagesByNorthbound(String productIdentification,
                                                                         Integer packageType, Integer limit) {
        try {
            int safeLimit = limit == null || limit <= 0 ? DEFAULT_PACKAGE_LIMIT : Math.min(limit, MAX_PACKAGE_LIMIT);

            OtaUpgradesPageQuery query = new OtaUpgradesPageQuery();
            query.setProductIdentification(productIdentification);
            query.setPackageType(packageType);
            PageParams<OtaUpgradesPageQuery> params = new PageParams<>();
            params.setModel(query);
            params.setCurrent(1);
            params.setSize(safeLimit + 1L);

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
            return otaUpgradeRecordsService.getOtaUpgradeRecordsSummary(taskId);
        } catch (Exception e) {
            log.warn("查询OTA任务设备计数失败, taskId={}", taskId, e);
            return null;
        }
    }
}
