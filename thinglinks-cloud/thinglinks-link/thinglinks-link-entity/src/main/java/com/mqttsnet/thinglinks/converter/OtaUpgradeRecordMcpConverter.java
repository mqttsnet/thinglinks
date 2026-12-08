package com.mqttsnet.thinglinks.converter;

import com.mqttsnet.thinglinks.ota.vo.result.OtaUpgradeRecordMcpResultVO;
import com.mqttsnet.thinglinks.ota.vo.result.OtaUpgradeRecordsResultVO;

/**
 * Description:
 * OTA 升级记录 MCP 出参转换器。
 *
 * <p>白名单裁剪集中在这里，Service 只取数。
 * <b>加字段前想清楚：这里的每个字段都会原样发给大模型，并进入对话记录与第三方客户端。</b>
 *
 * <p>{@code commandContent}（升级指令报文）、{@code logDetails}、{@code successDetails}、
 * {@code failureDetails} 刻意不带出来：都是长文本，一条就能占掉模型不少上下文，
 * 而「升成了没有、为什么没成」看状态加 {@code errorCode}/{@code errorMessage} 就够。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026/8/17
 */
public class OtaUpgradeRecordMcpConverter {

    private OtaUpgradeRecordMcpConverter() {
    }

    public static OtaUpgradeRecordMcpResultVO toMcp(OtaUpgradeRecordsResultVO record) {
        if (record == null) {
            return null;
        }
        return OtaUpgradeRecordMcpResultVO.builder()
                .taskId(record.getTaskId())
                .deviceIdentification(record.getDeviceIdentification())
                .upgradeStatus(record.getUpgradeStatus())
                .upgradeStatusDesc(code(record.getUpgradeStatus()))
                .sourceVersion(record.getSourceVersion())
                .targetVersion(record.getTargetVersion())
                .progress(record.getProgress())
                .errorCode(record.getErrorCode())
                .errorMessage(record.getErrorMessage())
                .commandSendStatus(record.getCommandSendStatus())
                .commandSendStatusDesc(code(record.getCommandSendStatus()))
                .lastCommandSendTime(record.getLastCommandSendTime())
                .appConfirmationStatus(record.getAppConfirmationStatus())
                .appConfirmationStatusDesc(code(record.getAppConfirmationStatus()))
                .startTime(record.getStartTime())
                .endTime(record.getEndTime())
                .build();
    }

    /** {@code *Desc} 字段回显前装编码字符串，由 {@code @Echo} 就地替换成字典名称 */
    private static String code(Integer value) {
        return value == null ? null : String.valueOf(value);
    }
}
