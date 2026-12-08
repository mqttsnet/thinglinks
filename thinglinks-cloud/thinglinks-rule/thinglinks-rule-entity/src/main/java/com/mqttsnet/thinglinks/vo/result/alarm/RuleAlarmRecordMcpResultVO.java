package com.mqttsnet.thinglinks.vo.result.alarm;

import com.mqttsnet.basic.annotation.echo.Echo;
import com.mqttsnet.thinglinks.model.constant.EchoApi;
import com.mqttsnet.thinglinks.model.constant.EchoDictType;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * <p>
 * 告警记录 MCP 出参
 * </p>
 * <b>刻意没有设备字段。</b>这是平台的既有事实：{@code RuleAlarmRecord} 落库时只写
 * alarmIdentification / occurredTime / contentData 等，不含 deviceIdentification，
 * 也没有指回规则条件的外键。设备身份只可能出现在 {@link #contentData} 那段
 * <b>用户自定义模板渲染出来的自由文本</b>里，取决于模板作者写没写
 * {@code ${device.identification}}——写了就有，改了模板就没有。
 *
 * <p>所以这里不做任何文案解析：从「设备：某某（12345）」这类措辞里抠标识符，
 * 依赖的是当前模板的用词和标点，用户改一次模板就静默失效，
 * 而失效方式是<b>解析出一个错的设备</b>而不是报错。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "RuleAlarmRecordMcpResultVO", description = "告警记录 MCP 出参")
public class RuleAlarmRecordMcpResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "告警发生时间")
    private LocalDateTime occurredTime;

    @Schema(description = "告警规则标识")
    private String alarmIdentification;

    @Schema(description = "告警规则名称")
    private String alarmName;

    /**
     * 字典字段。不实现 {@code EchoVO}，回显走<b>就地替换</b>而不是写进 echoMap——
     * 本 VO 供 MCP 工具直读字段，模型拿到编码 {@code 0} 完全读不懂
     */
    @Echo(api = EchoApi.DICTIONARY_ITEM_FEIGN_CLASS, dictType = EchoDictType.Rule.RULE_ALARM_SCENE)
    @Schema(description = "告警场景，已回显为中文名称")
    private String alarmScene;

    /**
     * 同 {@link #alarmScene}，字典回显后是「一般 / 重要 / 紧急」这类名称而不是数字
     */
    @Echo(api = EchoApi.DICTIONARY_ITEM_FEIGN_CLASS, dictType = EchoDictType.Rule.RULE_ALARM_LEVEL)
    @Schema(description = "告警等级，已回显为中文名称")
    private String alarmLevel;

    @Schema(description = "处理状态编码，筛选与回传用；取值与含义随租户字典配置，以同结构里的 handledStatusDesc 为准，不要按编码自行推断")
    private Integer handledStatus;

    /**
     * 同 {@link #alarmScene}：回显前存的是状态编码字符串，回显后就地替换成字典名称。
     * 不用 {@code AlarmRecordHandledStatusEnum} 的 desc——那是英文的 Pending / Resolved，
     * 与控制台上用户看到的中文标签对不上，模型转述时会和用户各说一套
     */
    @Echo(api = EchoApi.DICTIONARY_ITEM_FEIGN_CLASS,
            dictType = EchoDictType.Rule.RULE_ALARM_RECORD_HANDLED_STATUE)
    @Schema(description = "处理状态，已回显为中文名称")
    private String handledStatusDesc;

    @Schema(description = "处理时间")
    private LocalDateTime handledTime;

    @Schema(description = "处理备注")
    private String handlingNotes;

    @Schema(description = "解决时间")
    private LocalDateTime resolvedTime;

    @Schema(description = "解决备注")
    private String resolutionNotes;

    /**
     * 通知模板渲染出的 Markdown 文案。设备与产品可能写在里面，也可能没有——取决于模板
     */
    @Schema(description = "告警文案（模板渲染出的 Markdown 自由文本，设备信息可能在其中也可能没有）")
    private String contentData;
}
