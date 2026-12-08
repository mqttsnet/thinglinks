package com.mqttsnet.thinglinks.msg.vo.result;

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
 * 站内信与公告 MCP 出参
 * </p>
 * 一条通知一行，按创建时间倒序。<b>始终限定在调用者本人名下</b>。
 *
 * <p><b>这里答不了「某条告警的通知发出去了没有」。</b>告警发通知时
 * （{@code RuleAlarmRecordServiceImpl} 走 {@code msgApi.publish} / {@code sendByTemplate}）
 * 没有回填 {@code bizId} / {@code bizType}——表里有这两个字段但是空的，
 * 所以通知与告警记录之间没有可靠的关联。靠时间接近去猜会把不相干的通知说成是那条告警的。
 *
 * @author mqttsnet
 * @date 2026-08-18
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "ExtendNoticeMcpResultVO", description = "站内信与公告 MCP 出参")
public class ExtendNoticeMcpResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "通知ID")
    private Long noticeId;

    @Schema(description = "标题")
    private String title;

    @Schema(description = "正文；过长会被截断")
    private String content;

    @Schema(description = "正文是否被截断；为 true 时看到的不是全部内容")
    private Boolean contentTruncated;

    /**
     * 发送方。规则引擎发出的告警通知这里是「规则引擎」，可用于区分系统通知与人工公告
     */
    @Schema(description = "发送方；告警通知为「规则引擎」，可据此区分系统通知与人工公告")
    private String author;

    @Schema(description = "是否已读")
    private Boolean isRead;

    @Schema(description = "阅读时间；未读为空")
    private LocalDateTime readTime;

    @Schema(description = "是否已处理")
    private Boolean isHandle;

    @Schema(description = "处理时间；未处理为空")
    private LocalDateTime handleTime;

    @Schema(description = "关联业务类型；<b>告警通知没有回填这个字段</b>，多数情况下为空")
    private String bizType;

    @Schema(description = "创建时间")
    private LocalDateTime createdTime;
}
