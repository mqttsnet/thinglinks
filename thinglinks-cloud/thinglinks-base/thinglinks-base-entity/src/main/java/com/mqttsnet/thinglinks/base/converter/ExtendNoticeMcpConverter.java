package com.mqttsnet.thinglinks.base.converter;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.thinglinks.msg.entity.ExtendNotice;
import com.mqttsnet.thinglinks.msg.vo.result.ExtendNoticeMcpResultVO;

/**
 * Description:
 * 站内信与公告 MCP 出参转换器。
 *
 * <p>白名单裁剪集中在这里，Service 只取数。
 * <b>加字段前想清楚：这里的每个字段都会原样发给大模型，并进入对话记录与第三方客户端。</b>
 *
 * <p>{@code url} / {@code target} / {@code recipientId} 刻意不带出来：前两个是前端跳转参数
 * （模型拿到会当成可访问链接复述），后者恒等于调用者本人、没有信息量。
 *
 * <p>正文按长度截断：公告正文可能是整篇富文本，几条拼起来就能占满模型上下文，
 * 而「有哪些通知、读没读」看标题与状态就够。截断时置 {@code contentTruncated}，
 * 不让「看到的就是全部」这个误解成立。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026/8/18
 */
public class ExtendNoticeMcpConverter {

    /** 正文保留长度 */
    private static final int MAX_CONTENT_LENGTH = 300;

    private ExtendNoticeMcpConverter() {
    }

    public static ExtendNoticeMcpResultVO toMcp(ExtendNotice notice) {
        if (notice == null) {
            return null;
        }
        String content = notice.getContent();
        boolean truncated = content != null && content.length() > MAX_CONTENT_LENGTH;
        return ExtendNoticeMcpResultVO.builder()
                .noticeId(notice.getId())
                .title(notice.getTitle())
                .content(truncated ? StrUtil.subPre(content, MAX_CONTENT_LENGTH) : content)
                .contentTruncated(truncated)
                .author(notice.getAuthor())
                .isRead(notice.getIsRead())
                .readTime(notice.getReadTime())
                .isHandle(notice.getIsHandle())
                .handleTime(notice.getHandleTime())
                .bizType(notice.getBizType())
                .createdTime(notice.getCreatedTime())
                .build();
    }
}
