package com.mqttsnet.thinglinks.link.facade;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.ota.vo.param.DeviceOtaUpgradeAppConfirmationParam;
import com.mqttsnet.thinglinks.ota.vo.result.DeviceOtaUpgradeAppConfirmationResultVO;
import com.mqttsnet.thinglinks.ota.vo.result.OtaPackageMcpResultVO;
import com.mqttsnet.thinglinks.ota.vo.result.OtaUpgradeRecordMcpResultVO;
import com.mqttsnet.thinglinks.ota.vo.result.OtaUpgradeTaskMcpResultVO;
import com.mqttsnet.thinglinks.protocol.vo.param.TopoOtaCommandResponseParam;
import com.mqttsnet.thinglinks.protocol.vo.param.TopoOtaListUpgradeableVersionsResponseParam;
import com.mqttsnet.thinglinks.protocol.vo.param.TopoOtaPullParam;
import com.mqttsnet.thinglinks.protocol.vo.param.TopoOtaPullResponseParam;
import com.mqttsnet.thinglinks.protocol.vo.param.TopoOtaReadResponseParam;
import com.mqttsnet.thinglinks.protocol.vo.param.TopoOtaReportParam;
import com.mqttsnet.thinglinks.protocol.vo.param.TopoOtaReportResponseParam;

import java.util.List;

/**
 * Description:
 * OTA相关开放接口
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2025/12/26
 */
public interface OtaOpenInnerFacade {

    /**
     * Handles app confirmation for device OTA upgrade.
     *
     * @param param The device OTA upgrade app confirmation parameters.
     * @return {@link R<DeviceOtaUpgradeAppConfirmationResultVO>} A response wrapper containing the OTA upgrade app confirmation result.
     */
    R<DeviceOtaUpgradeAppConfirmationResultVO> otaUpgradeAppConfirmation(DeviceOtaUpgradeAppConfirmationParam param);

    /**
     * MQTT协议保存OTA升级记录
     *
     * @param topoOtaCommandResponseParam OTA命令响应参数
     * @return {@link R<TopoOtaCommandResponseParam>} 保存的OTA升级记录
     */
    R<TopoOtaCommandResponseParam> saveOtaUpgradeRecordByMqtt(TopoOtaCommandResponseParam topoOtaCommandResponseParam);

    /**
     * 北向API-保存OTA升级记录
     *
     * @param topoOtaCommandResponseParam OTA命令响应参数
     * @return {@link R<TopoOtaCommandResponseParam>} 保存的OTA升级记录
     */
    R<TopoOtaCommandResponseParam> saveOtaUpgradeRecordByNorthbound(TopoOtaCommandResponseParam topoOtaCommandResponseParam);

    /**
     * MQTT协议拉取OTA信息
     *
     * @param topoOtaPullParam OTA拉取参数
     * @return {@link R<TopoOtaPullResponseParam>} OTA拉取响应结果
     */
    R<TopoOtaPullResponseParam> otaPullByMqtt(TopoOtaPullParam topoOtaPullParam);

    /**
     * 北向API-OTA拉取软固件信息
     *
     * @param topoOtaPullParam OTA拉取参数
     * @return {@link R<TopoOtaPullResponseParam>} OTA拉取响应结果
     */
    R<TopoOtaPullResponseParam> otaPullByNorthbound(TopoOtaPullParam topoOtaPullParam);

    /**
     * MQTT协议上报OTA信息
     *
     * @param topoOtaReportParam OTA上报参数
     * @return {@link R<TopoOtaReportResponseParam>} OTA上报响应结果
     */
    R<TopoOtaReportResponseParam> otaReportByMqtt(TopoOtaReportParam topoOtaReportParam);

    /**
     * 北向API-OTA上报软固件版本
     *
     * @param topoOtaReportParam OTA上报参数
     * @return {@link R<TopoOtaReportResponseParam>} OTA上报响应结果
     */
    R<TopoOtaReportResponseParam> otaReportByNorthbound(TopoOtaReportParam topoOtaReportParam);

    /**
     * MQTT协议OTA读取响应
     *
     * @param topoOtaReadResponseParam OTA读取响应参数
     * @return {@link R<?>} OTA读取响应结果
     */
    R<?> otaReadResponseByMqtt(TopoOtaReadResponseParam topoOtaReadResponseParam);

    /**
     * 北向API-OTA读取设备软固件版本信息响应
     *
     * @param topoOtaReadResponseParam OTA读取响应参数
     * @return {@link R<?>} OTA读取响应结果
     */
    R<?> otaReadResponseByNorthbound(TopoOtaReadResponseParam topoOtaReadResponseParam);

    /**
     * 北向API-OTA获取可升级版本列表
     *
     * @param deviceIdentification 设备标识
     * @param packageType          包类型
     * @return {@link R<TopoOtaListUpgradeableVersionsResponseParam>} 可升级版本列表响应结果
     */
    R<TopoOtaListUpgradeableVersionsResponseParam> getAvailableUpgradeVersionsByNorthbound(String deviceIdentification, Integer packageType);

    /**
     * 北向API-OTA升级任务清单，含每个任务下设备按升级状态的计数。
     *
     * <p>按产品筛选时服务端先由产品解析出升级包，再按包定位任务——
     * 任务表本身不带产品标识，产品挂在升级包上。
     *
     * @param productIdentification 产品标识，为空不限产品
     * @param taskStatus            任务状态，为空不限状态
     * @param limit                 返回条数上限，服务端有硬上限
     * @return {@link R} 升级任务清单
     */
    R<List<OtaUpgradeTaskMcpResultVO>> listUpgradeTasksByNorthbound(String productIdentification,
                                                                    Integer taskStatus, Integer limit);

    /**
     * 北向API-OTA逐设备升级记录。
     *
     * <p>{@code taskId} 与 {@code deviceIdentification} 至少给一个：
     * 只给 taskId 是「这个任务里各设备升得怎么样」，只给设备标识是「这台设备被升过几次」，
     * 两个都给是「这台设备在这个任务里的那一条」。
     *
     * @param taskId               任务ID，可为空
     * @param deviceIdentification 设备标识，可为空
     * @param upgradeStatus        升级状态，为空不限状态
     * @param limit                返回条数上限，服务端有硬上限
     * @return {@link R} 逐设备升级记录
     */
    R<List<OtaUpgradeRecordMcpResultVO>> listUpgradeRecordsByNorthbound(Long taskId, String deviceIdentification,
                                                                        Integer upgradeStatus, Integer limit);

    /**
     * 北向API-OTA升级包清单，回答「这个产品能升到哪些版本」。
     *
     * @param productIdentification 产品标识，为空不限产品
     * @param packageType           升级包类型，为空不限类型
     * @param limit                 返回条数上限，服务端有硬上限
     * @return {@link R} 升级包清单
     */
    R<List<OtaPackageMcpResultVO>> listUpgradePackagesByNorthbound(String productIdentification,
                                                                   Integer packageType, Integer limit);
}
