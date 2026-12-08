package com.mqttsnet.thinglinks.ai.tool.platform.msg;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.ai.vo.result.MyNoticesResultVO;
import com.mqttsnet.thinglinks.msg.facade.MsgFacade;
import com.mqttsnet.thinglinks.msg.vo.result.ExtendNoticeMcpResultVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 两条硬约束：<b>收件人恒为本人</b>（不能由入参指定，否则等于允许读别人的站内信），
 * 以及<b>只读</b>（同一个 MsgFacade 上的 sendByTemplate/publish 一律不暴露）。
 *
 * @author mqttsnet
 * @date 2026-08-18
 */
class NoticeToolTest {

    private static final Long EMPLOYEE_ID = 339843960220418056L;

    private MsgFacade facade;
    private NoticeTool tool;

    @BeforeEach
    void setUp() {
        facade = mock(MsgFacade.class);
        tool = new NoticeTool(facade);
        ContextUtil.setTenantId(1L);
        ContextUtil.setEmployeeId(EMPLOYEE_ID);
    }

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
    }

    private static ExtendNoticeMcpResultVO notice(Long id, boolean read) {
        return ExtendNoticeMcpResultVO.builder()
                .noticeId(id).title("公告" + id).content("正文" + id)
                .contentTruncated(Boolean.FALSE)
                .author("规则引擎")
                .isRead(read).isHandle(Boolean.FALSE)
                .build();
    }

    private void noticesReturned(ExtendNoticeMcpResultVO... notices) {
        when(facade.listNoticesByNorthbound(any(), any(), any(), any()))
                .thenReturn(R.success(List.of(notices)));
    }

    @Test
    void 正常返回通知与来源() {
        noticesReturned(notice(1L, false));

        MyNoticesResultVO result = tool.listMyNotices(null, null, null);

        assertEquals(1, result.getTotal());
        MyNoticesResultVO.Notice first = result.getNotices().get(0);
        assertEquals("公告1", first.getTitle());
        assertEquals("规则引擎", first.getAuthor(), "作者用于区分系统通知与人工公告");
        assertEquals(Boolean.FALSE, first.getIsRead());
    }

    /**
     * 收件人必须来自上下文而不是入参——开放出去就等于允许读别人的站内信。
     */
    @Test
    void 收件人恒为当前员工且不可由入参指定() {
        noticesReturned(notice(1L, false));

        tool.listMyNotices(null, null, null);

        verify(facade).listNoticesByNorthbound(eq(EMPLOYEE_ID), any(), any(), any());

        long extraIdArgs = Arrays.stream(NoticeTool.class.getDeclaredMethods())
                .filter(m -> m.getName().equals("listMyNotices"))
                .flatMap(m -> Arrays.stream(m.getParameterTypes()))
                .filter(Long.class::equals)
                .count();
        assertEquals(0, extraIdArgs, "listMyNotices 不该有任何 Long 入参：收件人只能来自上下文");
    }

    @Test
    void 未读筛选透给下游并回显() {
        noticesReturned(notice(1L, false));

        MyNoticesResultVO result = tool.listMyNotices(Boolean.FALSE, Boolean.FALSE, null);

        verify(facade).listNoticesByNorthbound(eq(EMPLOYEE_ID), eq(Boolean.FALSE), eq(Boolean.FALSE), eq(20));
        assertEquals(Boolean.FALSE, result.getIsRead());
        assertEquals(Boolean.FALSE, result.getIsHandle());
    }

    @Test
    void 超出上限时截断并置标记() {
        noticesReturned(notice(1L, false), notice(2L, false), notice(3L, false));

        MyNoticesResultVO result = tool.listMyNotices(null, null, 2);

        assertEquals(2, result.getTotal());
        assertTrue(result.getTruncated(), "截断了必须让模型知道，否则会把这一页当成未读总数");
    }

    @Test
    void 上限被收敛到硬上限() {
        noticesReturned(notice(1L, false));

        tool.listMyNotices(null, null, 9999);

        ArgumentCaptor<Integer> limit = ArgumentCaptor.forClass(Integer.class);
        verify(facade).listNoticesByNorthbound(any(), any(), any(), limit.capture());
        assertEquals(100, limit.getValue());
    }

    /**
     * 出参里不该出现跳转地址：模型拿到会当成可访问链接复述给用户。
     */
    @Test
    void 出参不含跳转地址与收件人ID() {
        List<String> fields = Arrays.stream(MyNoticesResultVO.Notice.class.getDeclaredFields())
                .map(Field::getName)
                .toList();

        assertFalse(fields.contains("url"), "跳转地址不该给模型");
        assertFalse(fields.contains("target"));
        assertFalse(fields.contains("recipientId"), "收件人恒为本人，回显没有信息量");
    }

    @Test
    void 下游超时转成可读提示() {
        when(facade.listNoticesByNorthbound(any(), any(), any(), any())).thenReturn(R.timeout());

        assertThrows(BizException.class, () -> tool.listMyNotices(null, null, null));
    }

    @Test
    void 空清单不报错() {
        when(facade.listNoticesByNorthbound(any(), any(), any(), any())).thenReturn(R.success(null));

        MyNoticesResultVO result = tool.listMyNotices(null, null, null);

        assertEquals(0, result.getTotal());
        assertTrue(result.getNotices().isEmpty());
    }

    @Test
    void 缺少员工身份直接拒绝且不打下游() {
        ContextUtil.remove();

        assertThrows(Exception.class, () -> tool.listMyNotices(null, null, null));
        verify(facade, never()).listNoticesByNorthbound(any(), any(), any(), any());
    }
}
