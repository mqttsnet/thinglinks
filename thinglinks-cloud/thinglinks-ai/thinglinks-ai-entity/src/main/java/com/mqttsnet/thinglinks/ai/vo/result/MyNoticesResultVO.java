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
 * 我的站内信与公告
 * </p>
 * 始终限定在调用者本人名下，按时间倒序。
 *
 * <p><b>这里答不了「某条告警的通知发出去了没有」。</b>平台在发送告警通知时没有回填
 * 关联业务字段（{@code bizId}/{@code bizType} 在表里存在但是空的），
 * 所以通知与告警记录之间没有可靠关联。靠时间接近去猜，会把不相干的通知说成是那条告警的。
 *
 * <p>能区分的只有 {@code author}：规则引擎发出的告警通知作者是「规则引擎」，
 * 可据此把系统通知与人工公告分开，但仍然不能定位到<b>具体哪一条</b>告警。
 *
 * @author mqttsnet
 * @date 2026-08-18
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "MyNoticesResultVO", description = "我的站内信与公告")
public class MyNoticesResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "本次筛选的已读状态，未按状态筛时为空")
    private Boolean isRead;

    @Schema(description = "本次筛选的处理状态，未按状态筛时为空")
    private Boolean isHandle;

    @Schema(description = "返回的通知数")
    private Integer total;

    @Schema(description = "是否还有更多通知未返回；为 true 时不能据此回答「一共几条未读」")
    private Boolean truncated;

    @Schema(description = "通知清单，按时间倒序")
    private List<Notice> notices;

    /**
     * 一条通知
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @Accessors(chain = true)
    @Schema(title = "MyNoticesResultVO.Notice", description = "通知")
    public static class Notice implements Serializable {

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

        @Schema(description = "创建时间")
        private LocalDateTime createdTime;
    }
}
