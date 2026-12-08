package com.mqttsnet.thinglinks.ws.controller;

import java.util.Map;

import cn.hutool.core.util.StrUtil;
import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.jackson.JsonUtil;
import com.mqttsnet.basic.utils.SpringUtils;
import com.mqttsnet.basic.utils.StrPool;
import com.mqttsnet.thinglinks.common.ws.WebSocketAuthGuard;
import com.mqttsnet.thinglinks.common.ws.WebSocketPathVariables;
import com.mqttsnet.thinglinks.device.service.DeviceShadowService;
import com.mqttsnet.thinglinks.device.vo.query.DeviceShadowPageQuery;
import com.mqttsnet.thinglinks.product.vo.result.ProductResultVO;
import com.mqttsnet.thinglinks.ws.session.DeviceShadowWebSocketHolder;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import com.mqttsnet.thinglinks.common.ws.WebSocketContextScope;

/**
 * 设备影子 WebSocket 端点：{@code /anyone/deviceOpenSocket/queryDeviceShadow/{tenantId}/{deviceIdentification}}。
 *
 * <p>由 jakarta 的 {@code @ServerEndpoint} 迁移而来。改用 Spring WebSocket 模型的原因是身份隔离：
 * {@code ServerEndpointConfig#getUserProperties()} 由同一端点的所有连接共享，握手并发时会互相覆盖；
 * 而 {@link WebSocketSession#getAttributes()} 每连接一份，由握手拦截器写入后不会被其它连接影响。
 *
 * <p>迁移同时补上了集群路由：原模型只能响应客户端主动查询，服务端要主动推影子变更时，
 * 推送方与连接持有方常常不是同一节点。连接的建立与关闭现在会维护集群注册表，
 * 使其它节点能把消息投递到本节点，见 {@link DeviceShadowWebSocketHolder}。
 *
 * @author mqttsnet
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class DeviceShadowWebSocketHandler extends TextWebSocketHandler {

    /** 与注册路径一致，用于从 URI 中取出 tenantId 与 deviceIdentification */
    public static final String PATH_PATTERN =
            "/anyone/deviceOpenSocket/queryDeviceShadow/{tenantId}/{deviceIdentification}";

    private static final String VAR_TENANT_ID = "tenantId";
    private static final String VAR_DEVICE_IDENTIFICATION = "deviceIdentification";

    private final DeviceShadowWebSocketHolder deviceShadowWebSocketHolder;

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        try (WebSocketContextScope ignored = WebSocketContextScope.open()) {
            Map<String, String> vars = WebSocketPathVariables.extract(session, PATH_PATTERN);
            String tenantId = vars.get(VAR_TENANT_ID);
            String deviceIdentification = vars.get(VAR_DEVICE_IDENTIFICATION);

            // 校验路径 tenantId 与登录 tenantId 一致，防跨租户观察他人设备影子
            if (!WebSocketAuthGuard.requireSameTenant(session, tenantId)) {
                return;
            }
            log.info("WebSocket【QueryDeviceShadow】连接成功, sessionId={}, tenantId={}, deviceIdentification={}",
                    session.getId(), tenantId, deviceIdentification);
            deviceShadowWebSocketHolder.registerSession(tenantId, deviceIdentification, session);
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        try (WebSocketContextScope ignored = WebSocketContextScope.open()) {
            Map<String, String> vars = WebSocketPathVariables.extract(session, PATH_PATTERN);
            String tenantId = vars.get(VAR_TENANT_ID);
            String deviceIdentification = vars.get(VAR_DEVICE_IDENTIFICATION);
            log.info("WebSocket【QueryDeviceShadow】连接关闭, sessionId={}, status={}", session.getId(), status);
            if (StrUtil.isNotBlank(deviceIdentification)) {
                deviceShadowWebSocketHolder.unregisterSession(tenantId, deviceIdentification, session);
            }
        }
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) throws Exception {
        try (WebSocketContextScope ignored = WebSocketContextScope.open()) {
            Map<String, String> vars = WebSocketPathVariables.extract(session, PATH_PATTERN);
            String reply = buildReply(vars.get(VAR_TENANT_ID), vars.get(VAR_DEVICE_IDENTIFICATION), message.getPayload());
            if (StrUtil.isNotEmpty(reply)) {
                // WebSocketSession 非线程安全，与集群推送共用同一把锁
                synchronized (session) {
                    session.sendMessage(new TextMessage(reply));
                }
            }
        }
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        try (WebSocketContextScope ignored = WebSocketContextScope.open()) {
            log.warn("WebSocket【QueryDeviceShadow】连接 error, sessionId={}, cause={}",
                    session.getId(), exception.getMessage());
        }
    }

    /**
     * 消息体协议:{"serviceCode":"...","versionNo":"..."};"ping"/空视为心跳;
     * 非 JSON 退化为纯 serviceCode(旧版兼容)。versionNo 空 fallback 设备绑定版本。
     */
    private String buildReply(String tenantId, String deviceIdentification, String text) {
        if (StrUtil.isEmpty(text) || "ping".equals(text)) {
            return StrPool.EMPTY;
        }

        log.info("tenantId={}, deviceIdentification={}, text={}", tenantId, deviceIdentification, text);
        ContextUtil.setTenantId(tenantId);
        if (ContextUtil.isEmptyBasePool() || ContextUtil.isEmptyTenantId()) {
            return StrPool.EMPTY;
        }
        try {
            // 解析消息体:优先按 JSON 解析(新协议带 versionNo);非 JSON 退化为纯 serviceCode
            String serviceCode;
            String versionNo = null;
            if (JSON.isValidObject(text)) {
                JSONObject body = JSON.parseObject(text);
                serviceCode = body.getString("serviceCode");
                versionNo = body.getString("versionNo");
            } else {
                serviceCode = text;
            }

            ProductResultVO productResultVO = SpringUtils.getBean(DeviceShadowService.class)
                    .queryDeviceShadow(DeviceShadowPageQuery.builder()
                            .build()
                            .setDeviceIdentification(deviceIdentification)
                            .setServiceCode(serviceCode)
                            .setVersionNo(versionNo));
            return JsonUtil.toJson(productResultVO);
        } catch (Exception e) {
            log.error("Failed to get device shadow", e);
        }
        return StrPool.EMPTY;
    }
}
