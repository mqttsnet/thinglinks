package com.mqttsnet.thinglinks.ai.tool.platform.msg;

import com.mqttsnet.thinglinks.ai.tool.ToolErrors;
import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.ai.vo.result.MyNoticesResultVO;
import com.mqttsnet.thinglinks.msg.facade.MsgFacade;
import com.mqttsnet.thinglinks.msg.vo.result.ExtendNoticeMcpResultVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * 我的站内信与公告。取数走 {@link MsgFacade#listNoticesByNorthbound}，
 * 底层为 {@code /inner/extendMsg}。
 *
 * <p><b>收件人恒为调用者本人</b>，由服务端从上下文取，不接受入参指定——
 * 开放出去就等于允许读别人的站内信。
 *
 * <p><b>这个工具答不了「某条告警的通知发出去了没有」。</b>平台发送告警通知时
 * （{@code RuleAlarmRecordServiceImpl} 走 {@code msgApi.publish} / {@code sendByTemplate}）
 * 没有回填 {@code bizId} / {@code bizType}，所以通知与告警记录之间没有可靠关联。
 * 唯一能区分的是 {@code author}（规则引擎发的写「规则引擎」），但那只能分出
 * 「系统通知 vs 人工公告」，定位不到具体哪一条告警。
 *
 * <p>同一个 MsgFacade 上还有 {@code sendByTemplate} 与 {@code publish} 两个写方法，
 * <b>本服务是只读的，那两条一律不暴露</b>。
 *
 * @author mqttsnet
 * @date 2026-08-18
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NoticeTool {

    private static final int DEFAULT_LIMIT = 20;
    private static final int MAX_LIMIT = 100;

    private final MsgFacade msgFacade;

    /**
     * @param isRead   是否已读，可空表示不限
     * @param isHandle 是否已处理，可空表示不限
     * @param limit    返回条数上限，可空
     */
    public MyNoticesResultVO listMyNotices(Boolean isRead, Boolean isHandle, Integer limit) {
        Long employeeId = ContextUtil.getEmployeeId();
        ArgumentAssert.notNull(employeeId, "无法获取当前员工身份，站内信只能查本人的");

        int normalizedLimit = limit == null || limit <= 0 ? DEFAULT_LIMIT : Math.min(limit, MAX_LIMIT);

        R<List<ExtendNoticeMcpResultVO>> result =
                msgFacade.listNoticesByNorthbound(employeeId, isRead, isHandle, normalizedLimit);
        if (result.getCode() == R.TIMEOUT_CODE) {
            throw ToolErrors.downstreamUnavailable("消息服务");
        }
        if (!result.getIsSuccess()) {
            throw BizException.wrap(StrUtil.blankToDefault(result.getMsg(), "查询站内信失败，请稍后重试"));
        }
        List<ExtendNoticeMcpResultVO> source = Optional.ofNullable(result.getData())
                .orElseGet(Collections::emptyList);
        // 下游多取一条用于判断截断，这里据此设标记并裁回上限
        boolean truncated = source.size() > normalizedLimit;
        List<ExtendNoticeMcpResultVO> kept = truncated ? source.subList(0, normalizedLimit) : source;

        List<MyNoticesResultVO.Notice> notices = kept.stream()
                .filter(Objects::nonNull)
                .map(NoticeTool::toNotice)
                .toList();

        log.info("[ai-mcp] listMyNotices employeeId={} isRead={} isHandle={} notices={} truncated={}",
                employeeId, isRead, isHandle, notices.size(), truncated);

        return MyNoticesResultVO.builder()
                .isRead(isRead)
                .isHandle(isHandle)
                .total(notices.size())
                .truncated(truncated)
                .notices(notices)
                .build();
    }

    private static MyNoticesResultVO.Notice toNotice(ExtendNoticeMcpResultVO notice) {
        return MyNoticesResultVO.Notice.builder()
                .noticeId(notice.getNoticeId())
                .title(notice.getTitle())
                .content(notice.getContent())
                .contentTruncated(notice.getContentTruncated())
                .author(notice.getAuthor())
                .isRead(notice.getIsRead())
                .readTime(notice.getReadTime())
                .isHandle(notice.getIsHandle())
                .handleTime(notice.getHandleTime())
                .createdTime(notice.getCreatedTime())
                .build();
    }
}
