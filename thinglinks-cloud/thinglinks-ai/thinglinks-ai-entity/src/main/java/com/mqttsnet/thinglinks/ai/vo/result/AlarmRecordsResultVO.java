package com.mqttsnet.thinglinks.ai.vo.result;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.List;

/**
 * <p>
 * 告警记录：什么时候、哪条告警规则、什么等级、处理到哪一步
 * </p>
 * <b>答不了「这条告警是哪台设备触发的」。</b>平台的告警记录表里没有设备字段，
 * 也没有指回规则条件的外键——这是既有的数据模型事实，不是本次查询失败。
 * 设备信息只可能出现在 {@code contentMarkdown} 那段模板渲染出的文案里，取决于模板作者写没写。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "AlarmRecordsResultVO", description = "告警记录")
public class AlarmRecordsResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "本次查询的起始时间")
    private LocalDateTime since;

    @Schema(description = "本次查询的告警规则标识，未按规则筛时为空")
    private String alarmIdentification;

    @Schema(description = "返回的记录数")
    private Integer total;

    @Schema(description = "是否还有更多记录未返回；为 true 时不能拿 records 的条数当告警次数")
    private Boolean truncated;

    /**
     * 恒为 false，且必须显式返回。
     *
     * <p>不写这个字段的话，模型看到记录里没有设备信息，最可能的反应是从
     * {@code contentMarkdown} 的文案里认一个出来，然后当成平台查证过的事实讲给用户。
     * 显式声明「平台就是不存这个」，它才知道该反问而不是该推断。
     */
    @Schema(description = "平台是否为告警记录存储了结构化的设备身份；恒为 false，设备信息只可能在告警文案里")
    private Boolean deviceIdentityStructured;

    @Schema(description = "告警记录，按发生时间倒序")
    private List<Record> records;

    /**
     * 一条告警记录
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @Accessors(chain = true)
    @Schema(title = "AlarmRecordsResultVO.Record", description = "告警记录")
    public static class Record implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        @Schema(description = "告警发生时间")
        private LocalDateTime occurredTime;

        @Schema(description = "告警规则标识，可用于 list_rule_conditions 查这条规则的阈值")
        private String alarmIdentification;

        @Schema(description = "告警规则名称")
        private String alarmName;

        @Schema(description = "告警场景（已回显为中文名称）")
        private String alarmScene;

        @Schema(description = "告警等级（已回显为中文名称，如「一般 / 重要 / 紧急」）")
        private String alarmLevel;

        @Schema(description = "处理状态说明")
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
         * 通知模板渲染出的 Markdown 文案。字段名带 Markdown 是刻意的：
         * 让模型知道这是<b>人写的展示文案</b>而不是平台的结构化字段，
         * 从里面读到的设备、产品要当成「文案里这么写的」转述，不能当成平台查证过的事实
         */
        @Schema(description = "告警文案（模板渲染的 Markdown）。里面的设备/产品只是文案内容，不是平台校验过的字段")
        private String contentMarkdown;
    }
}
