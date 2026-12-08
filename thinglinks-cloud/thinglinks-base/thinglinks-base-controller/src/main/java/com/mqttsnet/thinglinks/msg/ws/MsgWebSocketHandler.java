package com.mqttsnet.thinglinks.msg.ws;

import cn.hutool.core.map.MapUtil;
import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.mqttsnet.basic.base.request.PageParams;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.database.mybatis.conditions.Wraps;
import com.mqttsnet.basic.jackson.JsonUtil;
import com.mqttsnet.basic.utils.BeanPlusUtil;
import com.mqttsnet.basic.utils.SpringUtils;
import com.mqttsnet.basic.utils.StrPool;
import com.mqttsnet.thinglinks.common.ws.WebSocketAuthGuard;
import com.mqttsnet.thinglinks.common.ws.WebSocketPathVariables;
import com.mqttsnet.thinglinks.msg.entity.ExtendNotice;
import com.mqttsnet.thinglinks.msg.enumeration.NoticeRemindModeEnum;
import com.mqttsnet.thinglinks.msg.service.ExtendNoticeService;
import com.mqttsnet.thinglinks.msg.vo.MyMsgResult;
import com.mqttsnet.thinglinks.msg.vo.result.ExtendNoticeResultVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.util.Map;
import com.mqttsnet.thinglinks.common.ws.WebSocketContextScope;

/**
 * 站内信推送端点：{@code /anyone/myMsg/{tenantId}/{principal}}。
 *
 * <p>由 jakarta 的 {@code @ServerEndpoint} 迁移而来。改用 Spring WebSocket 模型的原因是身份隔离：
 * {@code ServerEndpointConfig#getUserProperties()} 由同一端点的所有连接共享，握手并发时会互相覆盖；
 * 而 {@link WebSocketSession#getAttributes()} 每连接一份，由握手拦截器写入后不会被其它连接影响。
 *
 * <p>连接的建立与关闭同时维护集群注册表，使其它节点能把消息投递到本节点，
 * 见 {@link WebSocketSubjectHolder}。
 *
 * @author mqttsnet
 * @date 2021/8/4 23:47
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class MsgWebSocketHandler extends TextWebSocketHandler {

    /** 与注册路径一致，用于从 URI 中取出 tenantId 与 principal */
    public static final String PATH_PATTERN = "/anyone/myMsg/{tenantId}/{principal}";

    private static final String VAR_TENANT_ID = "tenantId";
    private static final String VAR_PRINCIPAL = "principal";

    private final WebSocketSubjectHolder webSocketSubjectHolder;

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        try (WebSocketContextScope ignored = WebSocketContextScope.open()) {
            Map<String, String> vars = WebSocketPathVariables.extract(session, PATH_PATTERN);
            String tenantId = vars.get(VAR_TENANT_ID);
            String principal = vars.get(VAR_PRINCIPAL);

            // 推送按员工投递，路径里的租户和员工都必须是登录者本人，否则能订阅他人的待办与通知
            if (!WebSocketAuthGuard.requireSelf(session, tenantId, principal)) {
                return;
            }
            log.info("WebSocket【MsgEndpoint】连接成功, sessionId={}, tenantId={}, principal={}",
                    session.getId(), tenantId, principal);
            webSocketSubjectHolder.registerSession(tenantId, principal, session);
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        try (WebSocketContextScope ignored = WebSocketContextScope.open()) {
            Map<String, String> vars = WebSocketPathVariables.extract(session, PATH_PATTERN);
            String principal = vars.get(VAR_PRINCIPAL);
            log.info("连接关闭, sessionId={}, status={}", session.getId(), status);
            if (StrUtil.isNotBlank(principal)) {
                webSocketSubjectHolder.unregisterSession(vars.get(VAR_TENANT_ID), principal, session);
            }
        }
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) throws Exception {
        try (WebSocketContextScope ignored = WebSocketContextScope.open()) {
            Map<String, String> vars = WebSocketPathVariables.extract(session, PATH_PATTERN);
            String reply = buildReply(vars.get(VAR_TENANT_ID), vars.get(VAR_PRINCIPAL), message.getPayload());
            if (StrUtil.isNotEmpty(reply)) {
                // WebSocketSession 非线程安全，与 WebSocketSubject 的推送共用同一把锁
                synchronized (session) {
                    session.sendMessage(new TextMessage(reply));
                }
            }
        }
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        try (WebSocketContextScope ignored = WebSocketContextScope.open()) {
            log.info("连接error, sessionId={}, cause={}", session.getId(), exception.getMessage());
        }
    }

    /**
     * 接收客户端消息并组装待推送数据。
     */
    private String buildReply(String tenantId, String principal, String text) {
        if (StrUtil.isEmpty(text) || "ping".equals(text)) {
            return StrPool.EMPTY;
        }
        log.info("tenantId={}, employeeId={}, text={}", tenantId, principal, text);
        ContextUtil.setEmployeeId(principal);
        ContextUtil.setTenantId(tenantId);
        if (ContextUtil.isEmptyBasePool() || ContextUtil.isEmptyEmployeeId()) {
            return StrPool.EMPTY;
        }

        PageParams<ExtendNotice> params = new PageParams<>(1, 10);
        ExtendNoticeService superService = SpringUtils.getBean(ExtendNoticeService.class);

        IPage<ExtendNotice> todoList = params.buildPage(ExtendNotice.class);
        IPage<ExtendNotice> noticeList = params.buildPage(ExtendNotice.class);
        IPage<ExtendNotice> earlyWarningList = params.buildPage(ExtendNotice.class);
        superService.page(todoList, Wraps.<ExtendNotice>lbQ()
                .eq(ExtendNotice::getRemindMode, NoticeRemindModeEnum.TO_DO.getValue())
                .eq(ExtendNotice::getIsRead, false).eq(ExtendNotice::getRecipientId, ContextUtil.getEmployeeId()));
        superService.page(noticeList, Wraps.<ExtendNotice>lbQ()
                .eq(ExtendNotice::getRemindMode, NoticeRemindModeEnum.NOTICE.getValue())
                .eq(ExtendNotice::getIsRead, false).eq(ExtendNotice::getRecipientId, ContextUtil.getEmployeeId()));
        superService.page(earlyWarningList, Wraps.<ExtendNotice>lbQ()
                .eq(ExtendNotice::getRemindMode, NoticeRemindModeEnum.EARLY_WARNING.getValue())
                .eq(ExtendNotice::getIsRead, false).eq(ExtendNotice::getRecipientId, ContextUtil.getEmployeeId()));

        MyMsgResult result = MyMsgResult.builder()
                .todoList(BeanPlusUtil.toBeanPage(todoList, ExtendNoticeResultVO.class))
                .noticeList(BeanPlusUtil.toBeanPage(noticeList, ExtendNoticeResultVO.class))
                .earlyWarningList(BeanPlusUtil.toBeanPage(earlyWarningList, ExtendNoticeResultVO.class))
                .build();

        Map<String, Object> map = MapUtil.newHashMap();
        map.put("type", "2");
        map.put("data", result);
        return JsonUtil.toJson(map);
    }
}
