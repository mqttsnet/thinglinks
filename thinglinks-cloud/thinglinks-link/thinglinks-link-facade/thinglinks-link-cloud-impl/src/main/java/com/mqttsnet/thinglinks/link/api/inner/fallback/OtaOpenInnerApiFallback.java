package com.mqttsnet.thinglinks.link.api.inner.fallback;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.link.api.inner.OtaOpenInnerApi;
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
 * OTA相关开放接口-API熔断
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2025/12/26
 */
public class OtaOpenInnerApiFallback implements OtaOpenInnerApi {

    @Override
    public R<DeviceOtaUpgradeAppConfirmationResultVO> otaUpgradeAppConfirmation(DeviceOtaUpgradeAppConfirmationParam param) {
        return R.timeout();
    }

    @Override
    public R<TopoOtaCommandResponseParam> saveOtaUpgradeRecordByMqtt(TopoOtaCommandResponseParam topoOtaCommandResponseParam) {
        return R.timeout();
    }

    @Override
    public R<TopoOtaCommandResponseParam> saveOtaUpgradeRecordByNorthbound(TopoOtaCommandResponseParam topoOtaCommandResponseParam) {
        return R.timeout();
    }

    @Override
    public R<TopoOtaPullResponseParam> otaPullByMqtt(TopoOtaPullParam topoOtaPullParam) {
        return R.timeout();
    }

    @Override
    public R<TopoOtaPullResponseParam> otaPullByNorthbound(TopoOtaPullParam topoOtaPullParam) {
        return R.timeout();
    }

    @Override
    public R<TopoOtaReportResponseParam> otaReportByMqtt(TopoOtaReportParam topoOtaReportParam) {
        return R.timeout();
    }

    @Override
    public R<TopoOtaReportResponseParam> otaReportByNorthbound(TopoOtaReportParam topoOtaReportParam) {
        return R.timeout();
    }

    @Override
    public R<?> otaReadResponseByMqtt(TopoOtaReadResponseParam topoOtaReadResponseParam) {
        return R.timeout();
    }

    @Override
    public R<?> otaReadResponseByNorthbound(TopoOtaReadResponseParam topoOtaReadResponseParam) {
        return R.timeout();
    }

    @Override
    public R<TopoOtaListUpgradeableVersionsResponseParam> getAvailableUpgradeVersionsByNorthbound(String deviceIdentification, Integer packageType) {
        return R.timeout();
    }

    @Override
    public R<List<OtaUpgradeTaskMcpResultVO>> listUpgradeTasksByNorthbound(String productIdentification,
                                                                          Integer taskStatus, Integer limit) {
        return R.timeout();
    }

    @Override
    public R<List<OtaUpgradeRecordMcpResultVO>> listUpgradeRecordsByNorthbound(Long taskId, String deviceIdentification,
                                                                              Integer upgradeStatus, Integer limit) {
        return R.timeout();
    }

    @Override
    public R<List<OtaPackageMcpResultVO>> listUpgradePackagesByNorthbound(String productIdentification,
                                                                         Integer packageType, Integer limit) {
        return R.timeout();
    }
}
