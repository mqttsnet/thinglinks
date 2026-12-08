package com.mqttsnet.thinglinks.link.api.inner;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.protocol.vo.param.TopoOtaListUpgradeableVersionsResponseParam;
import com.mqttsnet.thinglinks.ota.vo.param.DeviceOtaUpgradeAppConfirmationParam;
import com.mqttsnet.thinglinks.ota.vo.result.DeviceOtaUpgradeAppConfirmationResultVO;
import com.mqttsnet.thinglinks.ota.vo.result.OtaPackageMcpResultVO;
import com.mqttsnet.thinglinks.ota.vo.result.OtaUpgradeRecordMcpResultVO;
import com.mqttsnet.thinglinks.ota.vo.result.OtaUpgradeTaskMcpResultVO;
import com.mqttsnet.thinglinks.protocol.vo.param.TopoOtaCommandResponseParam;
import com.mqttsnet.thinglinks.protocol.vo.param.TopoOtaPullParam;
import com.mqttsnet.thinglinks.protocol.vo.param.TopoOtaPullResponseParam;
import com.mqttsnet.thinglinks.protocol.vo.param.TopoOtaReadResponseParam;
import com.mqttsnet.thinglinks.protocol.vo.param.TopoOtaReportParam;
import com.mqttsnet.thinglinks.protocol.vo.param.TopoOtaReportResponseParam;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import jakarta.validation.Valid;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.http.MediaType;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.PostExchange;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;

/**
 * Description:
 * OTA相关开放接口-API
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2025/12/26
 */
@HttpExchange("/inner/otaOpen")
public interface OtaOpenInnerApi {

    /**
     * Handles app confirmation for device OTA upgrade.
     *
     * @param param The device OTA upgrade app confirmation parameters.
     * @return {@link R<DeviceOtaUpgradeAppConfirmationResultVO>} A response wrapper indicating the success of the app confirmation.
     */
    @PostExchange("/otaUpgradeAppConfirmation")
    R<DeviceOtaUpgradeAppConfirmationResultVO> otaUpgradeAppConfirmation(@RequestBody DeviceOtaUpgradeAppConfirmationParam param);

    /**
     * MQTT协议保存OTA升级记录
     */
    @Operation(summary = "MQTT协议保存OTA升级记录", description = "MQTT协议保存OTA升级记录")
    @PostExchange(url = "/saveOtaUpgradeRecordByMqtt", contentType = MediaType.APPLICATION_JSON_VALUE)
    R<TopoOtaCommandResponseParam> saveOtaUpgradeRecordByMqtt(@Valid @RequestBody TopoOtaCommandResponseParam topoOtaCommandResponseParam);

    /**
     * 北向API-保存OTA升级记录
     */
    @Operation(summary = "北向API保存OTA升级记录", description = "北向API-保存OTA升级记录")
    @PostExchange(url = "/saveOtaUpgradeRecordByNorthbound", contentType = MediaType.APPLICATION_JSON_VALUE)
    R<TopoOtaCommandResponseParam> saveOtaUpgradeRecordByNorthbound(@Valid @RequestBody TopoOtaCommandResponseParam topoOtaCommandResponseParam);

    /**
     * MQTT协议拉取OTA信息
     */
    @Operation(summary = "MQTT协议拉取OTA信息", description = "MQTT协议拉取OTA信息")
    @PostExchange(url = "/otaPullByMqtt", contentType = MediaType.APPLICATION_JSON_VALUE)
    R<TopoOtaPullResponseParam> otaPullByMqtt(@Valid @RequestBody TopoOtaPullParam topoOtaPullParam);

    /**
     * 北向API-OTA拉取软固件信息
     */
    @Operation(summary = "北向API-OTA拉取软固件信息", description = "北向API-OTA拉取软固件信息")
    @PostExchange(url = "/otaPullByNorthbound", contentType = MediaType.APPLICATION_JSON_VALUE)
    R<TopoOtaPullResponseParam> otaPullByNorthbound(@Valid @RequestBody TopoOtaPullParam topoOtaPullParam);

    /**
     * MQTT协议上报OTA信息
     */
    @Operation(summary = "MQTT协议上报OTA信息", description = "MQTT协议上报OTA信息")
    @PostExchange(url = "/otaReportByMqtt", contentType = MediaType.APPLICATION_JSON_VALUE)
    R<TopoOtaReportResponseParam> otaReportByMqtt(@Valid @RequestBody TopoOtaReportParam topoOtaReportParam);

    /**
     * 北向API-OTA上报软固件版本
     */
    @Operation(summary = "北向API-OTA上报软固件版本", description = "北向API-OTA上报软固件版本")
    @PostExchange(url = "/otaReportByNorthbound", contentType = MediaType.APPLICATION_JSON_VALUE)
    R<TopoOtaReportResponseParam> otaReportByNorthbound(@Valid @RequestBody TopoOtaReportParam topoOtaReportParam);

    /**
     * MQTT协议OTA读取响应
     */
    @Operation(summary = "MQTT协议OTA读取响应", description = "MQTT协议OTA读取响应")
    @PostExchange(url = "/otaReadResponseByMqtt", contentType = MediaType.APPLICATION_JSON_VALUE)
    R<?> otaReadResponseByMqtt(@Valid @RequestBody TopoOtaReadResponseParam topoOtaReadResponseParam);

    /**
     * 北向API-OTA读取设备软固件版本信息响应
     */
    @Operation(summary = "北向API-OTA读取设备软固件版本信息响应", description = "北向API-OTA读取设备软固件版本信息响应")
    @PostExchange(url = "/otaReadResponseByNorthbound", contentType = MediaType.APPLICATION_JSON_VALUE)
    R<?> otaReadResponseByNorthbound(@Valid @RequestBody TopoOtaReadResponseParam topoOtaReadResponseParam);

    /**
     * 北向API-OTA获取可升级版本列表
     */
    @Operation(summary = "北向API-OTA获取可升级版本列表", description = "北向API-OTA获取可升级版本列表")
    @GetExchange(url = "/getAvailableUpgradeVersions")
    R<TopoOtaListUpgradeableVersionsResponseParam> getAvailableUpgradeVersionsByNorthbound(
            @Parameter(description = "设备标识") @RequestParam("deviceIdentification") String deviceIdentification,
            @Parameter(description = "包类型") @RequestParam("packageType") Integer packageType);

    /**
     * 北向API-OTA升级任务清单
     */
    @Operation(summary = "北向API-OTA升级任务清单", description = "北向API-按产品/状态筛选OTA升级任务，含每任务设备计数")
    @GetExchange(url = "/listUpgradeTasksByNorthbound")
    R<List<OtaUpgradeTaskMcpResultVO>> listUpgradeTasksByNorthbound(
            @Parameter(description = "产品标识（选填）") @RequestParam(value = "productIdentification", required = false) String productIdentification,
            @Parameter(description = "任务状态（选填）") @RequestParam(value = "taskStatus", required = false) Integer taskStatus,
            @Parameter(description = "返回条数上限（选填）") @RequestParam(value = "limit", required = false) Integer limit);

    /**
     * 北向API-OTA逐设备升级记录
     */
    @Operation(summary = "北向API-OTA升级记录", description = "北向API-按任务或设备查OTA逐设备升级记录")
    @GetExchange(url = "/listUpgradeRecordsByNorthbound")
    R<List<OtaUpgradeRecordMcpResultVO>> listUpgradeRecordsByNorthbound(
            @Parameter(description = "任务ID（选填，与设备标识至少给一个）") @RequestParam(value = "taskId", required = false) Long taskId,
            @Parameter(description = "设备标识（选填，与任务ID至少给一个）") @RequestParam(value = "deviceIdentification", required = false) String deviceIdentification,
            @Parameter(description = "升级状态（选填）") @RequestParam(value = "upgradeStatus", required = false) Integer upgradeStatus,
            @Parameter(description = "返回条数上限（选填）") @RequestParam(value = "limit", required = false) Integer limit);

    /**
     * 北向API-OTA升级包清单
     */
    @Operation(summary = "北向API-OTA升级包清单", description = "北向API-按产品/类型筛选OTA升级包，回答能升到哪些版本")
    @GetExchange(url = "/listUpgradePackagesByNorthbound")
    R<List<OtaPackageMcpResultVO>> listUpgradePackagesByNorthbound(
            @Parameter(description = "产品标识（选填）") @RequestParam(value = "productIdentification", required = false) String productIdentification,
            @Parameter(description = "升级包类型（选填）") @RequestParam(value = "packageType", required = false) Integer packageType,
            @Parameter(description = "返回条数上限（选填）") @RequestParam(value = "limit", required = false) Integer limit);

}
