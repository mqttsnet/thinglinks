package com.mqttsnet.thinglinks.broker.ws.endpoint;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;

import cn.hutool.core.codec.Base64;
import cn.hutool.core.util.HexUtil;
import cn.hutool.core.util.StrUtil;
import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.mqttsnet.basic.context.ContextConstants;
import com.mqttsnet.basic.utils.SnowflakeIdUtil;
import com.mqttsnet.thinglinks.broker.common.session.WsDeviceSessionRegistry;
import com.mqttsnet.thinglinks.broker.ws.heartbeat.WsHeartbeatTracker;
import com.mqttsnet.thinglinks.broker.ws.kafka.WsDeviceEventPublisher;
import com.mqttsnet.thinglinks.broker.ws.session.WebSocketSubject;
import com.mqttsnet.thinglinks.broker.ws.session.WsCloseReason;
import com.mqttsnet.thinglinks.broker.ws.session.WsDeviceClusterHolder;
import com.mqttsnet.thinglinks.broker.ws.session.WsTenantResolver;
import com.mqttsnet.thinglinks.broker.ws.session.WsTopicOwnership;
import com.mqttsnet.thinglinks.common.cache.broker.ws.WsDeviceSessionInfo;
import com.mqttsnet.thinglinks.common.constant.CommonIotConstants;
import com.mqttsnet.thinglinks.common.enums.DeviceActionTypeEnum;
import com.mqttsnet.thinglinks.common.mq.KafkaTopicConstant;
import com.mqttsnet.thinglinks.common.ws.WebSocketContextScope;
import com.mqttsnet.thinglinks.common.ws.WebSocketPathVariables;
import com.mqttsnet.thinglinks.device.enumeration.DeviceAuthModeEnum;
import com.mqttsnet.thinglinks.device.vo.query.DeviceAuthenticationQuery;
import com.mqttsnet.thinglinks.entity.protocol.base.ByServerDisconnectEvent;
import com.mqttsnet.thinglinks.entity.protocol.base.ClientConnectedEvent;
import com.mqttsnet.thinglinks.entity.protocol.base.ClientDisconnectEvent;
import com.mqttsnet.thinglinks.entity.protocol.base.DistErrorEvent;
import com.mqttsnet.thinglinks.entity.protocol.base.DistedEvent;
import com.mqttsnet.thinglinks.entity.protocol.base.KickedEvent;
import com.mqttsnet.thinglinks.entity.protocol.base.PingReqEvent;
import com.mqttsnet.thinglinks.entity.ws.protocol.WsCommandProtocolEncoder;
import com.mqttsnet.thinglinks.enumeration.QosEnum;
import com.mqttsnet.thinglinks.link.facade.DeviceOpenAnyTenantFacade;
import com.mqttsnet.thinglinks.product.enumeration.ProtocolTypeEnum;
import com.mqttsnet.thinglinks.protocol.vo.result.DeviceAuthenticationResultVO;
import com.mqttsnet.thinglinks.protocol.vo.result.DeviceInfoResultVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

/**
 * 设备开放接入协议 WebSocket 端点：
 * {@code /anyUser/deviceOpenSocket/accessProtocol/socket/{tenantId}/{clientId}}。
 *
 * <h3>职责</h3>
 * <ol>
 *   <li>连接建立 ── 调 link 设备认证 → 顶掉同 clientId 的旧连接 → 注册本地 session
 *       （{@link WebSocketSubject.Holder}）+ 集群路由登记（{@link WsDeviceClusterHolder}）
 *       + 写 Redis session 信息 → Kafka 投 CONNECT</li>
 *   <li>上行报文 ── 心跳回 PONG 并投 PING；业务报文封装为 DistedEvent → Kafka → mqs 消费</li>
 *   <li>连接关闭 ── 清本地 session + 集群注册项 + Redis session 信息 → 按关闭动因投
 *       DISCONNECT / HEART_TIMEOUT / KICKED</li>
 *   <li>传输异常 ── Kafka 投 DistErrorEvent</li>
 * </ol>
 *
 * <h3>认证为什么是同步的</h3>
 * 早期版本用 {@code CompletableFuture.supplyAsync} 异步认证。但握手在那时已经完成，设备可以
 * 立刻发第一帧数据，而上行鉴权门只认「会话信息已建立」，认证窗口内的报文会被静默丢弃 ——
 * 「连上就报一帧」恰恰是最常见的设备行为。Tomcat 保证同一连接的
 * {@code afterConnectionEstablished} 执行完才会派发 {@code handleTextMessage}，
 * 因此把认证放回同步直调即可根除竞态；顺带也不再把阻塞 HTTP 调用压到
 * {@code ForkJoinPool.commonPool} 上，链路 id 也能覆盖到事件投递点。
 *
 * <h3>租户口径</h3>
 * 会话、Redis session、集群下行路由三处统一走 {@link WsTenantResolver}：路径段优先，
 * 缺失时退到 {@code clientId} 的 {@code @租户} 后缀（与 link 认证接口同源）。
 * 集群化后下行路由键含租户，口径不一致会直接表现为「设备不在线」。
 *
 * @author mqttsnet
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class DeviceOpenAccessProtocolWebSocketHandler extends TextWebSocketHandler {

    /** 与注册路径一致，用于从 URI 中取出 tenantId 与 clientId */
    public static final String PATH_PATTERN =
            "/anyUser/deviceOpenSocket/accessProtocol/socket/{tenantId}/{clientId}";

    /**
     * 上行 topic 兜底值 ── MQTT 多层通配 {@code #}。
     * <p>厂商私有报文(纯文本 / hex / 非约定 JSON)无 topic 时用它占位,交规则脚本(topicPattern={@code #})命中并转换。
     */
    private static final String FALLBACK_TOPIC = "#";

    /** ws 子协议报文类型字段(见 {@code WsProtocolMessage#type}) */
    private static final String FIELD_TYPE = "type";

    /** 心跳上行的 type 取值 */
    private static final String TYPE_PING = "PING";

    /** 踢下线原因 ── 同 clientId 重复接入 */
    private static final String KICK_REASON_DUPLICATE = "DUPLICATE_CONN";

    /** RFC 6455 的协议版本，握手头缺失时的兜底值（与 jakarta {@code Session#getProtocolVersion} 口径一致） */
    private static final String DEFAULT_WS_VERSION = "13";

    private final WsDeviceEventPublisher wsDeviceEventPublisher;
    private final WsDeviceSessionRegistry wsDeviceSessionRegistry;
    private final DeviceOpenAnyTenantFacade deviceOpenAnyTenantApi;
    private final WsHeartbeatTracker wsHeartbeatTracker;
    private final WsDeviceClusterHolder wsDeviceClusterHolder;

    /**
     * 连接建立 ── 同步账号认证;通过后顶旧连接、注册本地 / 跨节点 session、投 CONNECT 事件。
     */
    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        try (WebSocketContextScope ignored = WebSocketContextScope.open()) {
            Map<String, String> vars = WebSocketPathVariables.extract(session, PATH_PATTERN);
            String clientId = vars.get(CommonIotConstants.CLIENT_ID);
            String tenantId = WsTenantResolver.resolve(vars.get(CommonIotConstants.TENANT_ID), clientId);
            log.info("WebSocket【DeviceOpenAccessProtocol】连接建立, Session ID: {}, tenantId: {}, clientId: {}",
                    session.getId(), tenantId, clientId);

            String username = attr(session, WsDeviceHandshakeInterceptor.ATTR_USERNAME);
            String password = attr(session, WsDeviceHandshakeInterceptor.ATTR_PASSWORD);

            DeviceAuthenticationResultVO authResult = authenticate(clientId, username, password);
            if (authResult == null || !Boolean.TRUE.equals(authResult.getCertificationResult())) {
                log.info("认证失败,关闭连接。clientId: {}", clientId);
                closeQuietly(session, "认证失败");
                return;
            }
            log.info("认证成功,clientId: {}", clientId);
            warnOnTenantMismatch(tenantId, clientId, authResult);

            // 1. 顶掉本节点同 clientId 的旧连接(设备重连 / 凭据被复用),与 MQTT 的"一机一连接"语义对齐。
            //    必须在注册新 session 之前做:closeAllSessions 会清空 subject 的 session 列表。
            kickLocalDuplicate(clientId);

            // 2. 本节点 session 表(记 session 引用,后续 close 用)。
            //    在 kick 之后重新取:旧连接的关闭回调若同步跑完,subject 已被移除,这里会重建一个干净的。
            WebSocketSubject subject = WebSocketSubject.Holder.getSubject(clientId);
            subject.registerSession(session);
            // 登记「该设备连在本节点」，下行命令据此定向投递
            wsDeviceClusterHolder.register(tenantId, clientId);

            // 3. 会话信息 ── 鉴权时一次性构建,随会话携带;后续每条上行直接取(clientId / 租户 / 设备标识),
            //    免去重复解析。信息存在即代表已认证,上行凭此放行(替代独立的 wsAuthenticated 标记)。
            //    同一份信息既存 session 属性(鉴权门),也写 Redis(多节点共享设备渠道信息)。
            //    topic 不在此 —— 它是逐条报文级字段({"topic","payload"} 里带)。
            long now = System.currentTimeMillis();
            DeviceInfoResultVO info = authResult.getDeviceInfoResult();
            WsDeviceSessionInfo ctx = WsDeviceSessionInfo.builder()
                    .clientId(clientId)
                    .tenantId(tenantId)
                    .username(username)
                    .deviceIdentification(info != null ? info.getDeviceIdentification() : null)
                    .productIdentification(info != null ? info.getProductIdentification() : null)
                    .protocol(ProtocolTypeEnum.WEBSOCKET.name())
                    .channelId(session.getId())
                    .connectTime(now)
                    .lastActiveTime(now)
                    .build();
            session.getAttributes().put(WsDeviceSessionInfo.SESSION_KEY, ctx);

            // 4. 写 Redis session 信息(多节点共享:在线判断 / 渠道信息查询)
            wsDeviceSessionRegistry.save(ctx);

            // 5. Kafka 投连接成功事件
            publishClientConnected(session, ctx);
        }
    }

    /**
     * 同步账号认证 ── 调 link 设备认证 API,把结果(含 deviceInfoResult)返回给调用方构建上下文。
     * <p>跑在容器的连接建立回调线程上,与任何一次 REST 下游调用同量级;认证不通过 / 异常一律返 null。
     */
    private DeviceAuthenticationResultVO authenticate(String clientId, String username, String password) {
        log.info("开始认证客户端 - clientId: {}, username: {}", clientId, username);
        DeviceAuthenticationQuery query = new DeviceAuthenticationQuery();
        query.setClientIdentifier(clientId);
        query.setUsername(username);
        query.setPassword(password);
        query.setAuthMode(DeviceAuthModeEnum.ACCOUNT_MODE.getValue());
        query.setProtocolType(ProtocolTypeEnum.WEBSOCKET.getValue());
        try {
            ResponseEntity<DeviceAuthenticationResultVO> resp = deviceOpenAnyTenantApi.clientConnectionAuthentication(query);
            if (resp.getStatusCode().is2xxSuccessful()) {
                return resp.getBody();
            }
            log.error("认证失败,clientId: {},状态码: {}", clientId, resp.getStatusCode());
        } catch (Exception e) {
            log.error("clientId: {} 认证过程中出错: {}", clientId, e.getMessage(), e);
        }
        return null;
    }

    /**
     * 会话租户与认证租户不一致时告警。
     *
     * <p>连接路径段的租户是设备自述的,认证侧的租户则由 link 从 {@code clientId} 的 {@code @租户}
     * 后缀解析(与 MQTT 同源)。两者不一致时会话仍按路径段建立(保持既定优先级),但下行在线校验与
     * 集群路由都会查不到 —— 表现为"设备明明在线却报设备不在线"。这类问题不打日志根本无从查起。
     */
    private void warnOnTenantMismatch(String sessionTenantId, String clientId, DeviceAuthenticationResultVO authResult) {
        Long authTenantId = authResult.getTenantId();
        if (authTenantId == null || String.valueOf(authTenantId).equals(sessionTenantId)) {
            return;
        }
        log.warn("[ws] 租户口径不一致 clientId={} 会话租户={}(连接路径段) 认证租户={}(clientId 后缀)。"
                        + "下行将按会话租户定位,若查不到设备请先核对连接地址里的租户段",
                clientId, sessionTenantId, authTenantId);
    }

    /**
     * 顶掉本节点上同 clientId 的旧连接 ── 先发 KICK 报文告知设备,再关闭。
     * <p>打 {@link WsCloseReason#KICKED} 标记,让旧连接的关闭回调投 KICKED 而不是 DISCONNECT。
     */
    private void kickLocalDuplicate(String clientId) {
        WebSocketSubject existing = WebSocketSubject.Holder.getSubject().get(clientId);
        if (existing == null || existing.getSessionCount() == 0) {
            return;
        }
        log.info("[ws] 同 clientId 重复接入,顶掉本节点旧连接 clientId={} count={}", clientId, existing.getSessionCount());
        existing.getSessions().forEach(old -> old.getAttributes().put(WsCloseReason.SESSION_KEY, WsCloseReason.KICKED));
        try {
            existing.notify(WsCommandProtocolEncoder.encodeKick());
        } catch (Exception e) {
            // 旧连接可能已经半死,发不出去不影响后续关闭
            log.warn("[ws] KICK 报文下发失败 clientId={} cause={}", clientId, e.getMessage());
        }
        existing.closeAllSessions(CloseStatus.POLICY_VIOLATION.withReason("duplicated clientId"));
    }

    /**
     * 连接关闭 ── 清 Redis session(仅限本连接那条)、按关闭动因投生命周期事件、清本地与集群注册项。
     */
    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        try (WebSocketContextScope ignored = WebSocketContextScope.open()) {
            Map<String, String> vars = WebSocketPathVariables.extract(session, PATH_PATTERN);
            String clientId = vars.get(CommonIotConstants.CLIENT_ID);
            // 信息存在 == 该会话曾认证通过(上过线);未认证会话 ctx 为 null
            WsDeviceSessionInfo ctx = (WsDeviceSessionInfo) session.getAttributes().get(WsDeviceSessionInfo.SESSION_KEY);
            WsCloseReason reason = (WsCloseReason) session.getAttributes().get(WsCloseReason.SESSION_KEY);
            // 认证过的会话以建连时定下的租户为准,和当初写 Redis / 登记集群路由用的是同一个值
            String tenantId = ctx != null ? ctx.getTenantId()
                    : WsTenantResolver.resolve(vars.get(CommonIotConstants.TENANT_ID), clientId);
            log.info("WebSocket【DeviceOpenAccessProtocol】连接关闭, Session ID: {}, tenantId: {}, clientId: {}, status: {}, reason: {}",
                    session.getId(), tenantId, clientId, status, reason);

            // 1. 清 Redis session 信息 ── 只清本连接那条:设备重连时新连接可能已经把记录覆盖了,
            //    无条件删会把在线设备误判成离线,直到下一轮心跳续期才自愈
            try {
                wsDeviceSessionRegistry.removeIfChannel(WsTenantResolver.toLong(tenantId), clientId, session.getId());
            } catch (Exception e) {
                log.warn("[ws-session] remove failed (non-blocking) clientId={}", clientId, e);
            }

            // 2. Kafka 生命周期事件 ── 仅对认证通过(曾上线)的会话发;未认证会话从未发过 CONNECT,不发配对事件
            if (ctx != null) {
                publishClosed(session, ctx, reason);
            }

            // 3. 清本地 subject。用非创建式取:重复接入时旧连接的回调不该凭空建出一个 subject,
            //    取到的若已是新连接持有的那个,sessionCount 不为 0,自然不会误删集群注册项。
            WebSocketSubject subject = WebSocketSubject.Holder.getSubject().get(clientId);
            if (subject == null) {
                return;
            }
            subject.unregisterSession(session);
            // 该 clientId 没其它 session 时才移除整个 subject 与集群注册项
            if (subject.getSessionCount() == 0) {
                WebSocketSubject.Holder.removeSubject(clientId);
                wsDeviceClusterHolder.unregister(clientId);
            }
        }
    }

    /**
     * 接收设备上行报文 ── 只做「鉴权门 + 心跳 + 分发」,具体投递拆到下面私有方法,便于维护。
     */
    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        try (WebSocketContextScope ignored = WebSocketContextScope.open()) {
            String text = message.getPayload();
            if (StrUtil.isEmpty(text)) {
                return;
            }

            // 鉴权门:会话信息存在 == 已认证。认证同步完成后才会派发消息,正常设备不会命中此分支;
            // 留着是为了挡住认证失败但尚未关完的连接,以及容器异常路径。
            WsDeviceSessionInfo ctx = (WsDeviceSessionInfo) session.getAttributes().get(WsDeviceSessionInfo.SESSION_KEY);
            if (ctx == null) {
                log.warn("WebSocket 上行拒绝未认证会话, sessionId={}", session.getId());
                return;
            }
            log.info("WebSocket 上行 sessionId={} clientId={} text={}", session.getId(), ctx.getClientId(), text);

            // 任何报文都视为活跃信号,先刷新心跳
            touchHeartbeat(ctx);

            // 报文只解析一次:心跳判定与信封拆解共用同一个 JSONObject
            String trimmed = text.trim();
            JSONObject envelope = parseJsonObject(trimmed).orElse(null);
            if (isPingMessage(envelope)) {
                // 心跳:回 PONG(子协议规约要求),并投 PING 事件经 DevicePingProcessor 续命 + 在线校准
                replyPong(session, ctx);
                publishPing(session, ctx);
            } else {
                // 业务报文:统一协议 {"topic","payload"} → 投 Kafka 给 mqs(转换 / 物模型 / 时序入库 / 桥接)
                publishUplink(session, ctx, trimmed, envelope);
            }
        }
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable error) {
        try (WebSocketContextScope ignored = WebSocketContextScope.open()) {
            log.warn("WebSocket【DeviceOpenAccessProtocol】连接 error, Session ID: {}", session.getId(), error);
            try {
                WsDeviceSessionInfo ctx = (WsDeviceSessionInfo) session.getAttributes().get(WsDeviceSessionInfo.SESSION_KEY);
                String tenantId = ctx != null ? ctx.getTenantId() : ContextConstants.BUILT_IN_TENANT_ID_STR;
                String clientId = ctx != null ? ctx.getClientId() : StrUtil.EMPTY;
                DistErrorEvent event = DistErrorEvent.builder()
                        .tenantId(tenantId)
                        .clientId(clientId)
                        .event(DeviceActionTypeEnum.ERROR.getValue())
                        .success("fail")
                        .errorMessage(error.getMessage())
                        .build();
                wsDeviceEventPublisher.publish(
                        KafkaTopicConstant.WEBSOCKET_DISTRIBUTION_ERROR, clientId, tenantId, event);
            } finally {
                closeSilently(session);
            }
        }
    }

    /* ============================ 上行投递(私有,便于维护) ============================ */

    /**
     * 刷新会话存活(任何上行报文都调一次),失败不阻断上行。
     * <p>只更新本地 lastActiveTime(超时判活):{@link WsHeartbeatTracker#update}。
     * Redis session 信息的续期不在此(避免每条上行都写 Redis)── 由 {@code WsHeartbeatTimeoutChecker}
     * 每 30s 对本地在线会话统一重写(刷 TTL + 自愈),"本地有 session ⟺ Redis 有 session" 始终成立。
     */
    private void touchHeartbeat(WsDeviceSessionInfo ctx) {
        try {
            wsHeartbeatTracker.update(ctx.getClientId());
        } catch (Exception e) {
            log.warn("[ws-hb] tracker update failed (non-blocking) clientId={} cause={}",
                    ctx.getClientId(), e.getMessage());
        }
    }

    /**
     * 心跳应答 ── 子协议规约里 PING 必须回 PONG,设备据此判定链路存活。
     * <p>发送失败只记日志:链路真断了,超时检查器会兜住。
     */
    private void replyPong(WebSocketSession session, WsDeviceSessionInfo ctx) {
        try {
            synchronized (session) {
                if (session.isOpen()) {
                    session.sendMessage(new TextMessage(WsCommandProtocolEncoder.encodePong()));
                }
            }
        } catch (Exception e) {
            log.warn("[ws] PONG 应答失败 clientId={} cause={}", ctx.getClientId(), e.getMessage());
        }
    }

    /**
     * PING 心跳 → Kafka(WEBSOCKET_PING_REQUEST)。
     */
    private void publishPing(WebSocketSession session, WsDeviceSessionInfo ctx) {
        PingReqEvent ping = PingReqEvent.builder()
                .tenantId(ctx.getTenantId())
                .clientId(ctx.getClientId())
                .event(DeviceActionTypeEnum.PING.getValue())
                .success("success")
                .version(protocolVersion(session))
                .address(remoteAddress(session))
                .channelId(session.getId())
                .build();
        wsDeviceEventPublisher.publish(
                KafkaTopicConstant.WEBSOCKET_PING_REQUEST, ctx.getClientId(), ctx.getTenantId(), ping);
    }

    /**
     * 设备上行业务报文 → Kafka(WEBSOCKET_DISTRIBUTION_COMPLETED,与 MQTT 主通路对齐)。
     *
     * <p>报文统一协议:{@code {"topic":"<ThingLinks Topic>","payload":"<统一消息体JSON字符串>"}}。
     * topic 决定下游规则脚本 / 物模型 / 时序入库的路由;payload 才是真正的设备数据载荷(下游解码的对象)。
     *
     * @param envelope 已解析的 JSON 对象;非 JSON 报文为 {@code null}
     */
    private void publishUplink(WebSocketSession session, WsDeviceSessionInfo ctx, String text, JSONObject envelope) {
        if (StrUtil.isBlank(text)) {
            return;
        }
        // 宽松解析:仅当是标准信封 {topic, payload} 才拆出 topic / payload;否则(纯文本 / hex /
        // 非约定 JSON)把整条原文当 payload、topic 兜底 #,交规则脚本(topicPattern=#)命中并转换为平台标准报文。
        // 绝不因"格式不符"丢弃 —— 厂商私有协议千差万别,转换正是规则脚本的职责。
        String topic = FALLBACK_TOPIC;
        String payload = text;
        if (envelope != null) {
            String envTopic = envelope.getString(CommonIotConstants.TOPIC);
            Object envPayload = envelope.get(CommonIotConstants.PAYLOAD);
            if (StrUtil.isNotBlank(envTopic) && envPayload != null) {
                topic = envTopic;
                payload = envPayload instanceof String s ? s : JSON.toJSONString(envPayload);
            }
        }

        // 越权门:设备只能往自己名下的 topic 发。放在这里(而不是 mqs)是因为只有接入层能拿到
        // "这一帧是谁发的" —— 到了 mqs,handler 认的是 topic 里的设备段,已经分不清真伪。
        if (!topicBelongsToSession(ctx, topic)) {
            return;
        }

        // payload 用 Base64(下游 decodeBody 统一 Base64.decode),payloadHex 保留原始字节供二进制脚本
        byte[] raw = payload.getBytes(StandardCharsets.UTF_8);
        DistedEvent event = DistedEvent.builder()
                .tenantId(ctx.getTenantId())
                .clientId(ctx.getClientId())
                // 与 MQTT 协议事件命名对齐:下游桥接 / 物模型 / 时序入库都把 ws 设备数据当 PUBLISH 处理
                .event(DeviceActionTypeEnum.PUBLISH.getValue())
                .success("success")
                .messageId(Long.valueOf(SnowflakeIdUtil.nextId()))
                .topic(topic)
                .qos(QosEnum.AT_MOST_ONCE.getValue())
                .payload(Base64.encode(raw))
                .payloadHex(HexUtil.encodeHexStr(raw))
                .encoding(StandardCharsets.UTF_8.name())
                .originalSize(raw.length)
                .build();
        wsDeviceEventPublisher.publish(
                KafkaTopicConstant.WEBSOCKET_DISTRIBUTION_COMPLETED, ctx.getClientId(), ctx.getTenantId(), event);
    }

    /* ============================ 生命周期事件投递 ============================ */

    /**
     * 连接成功事件 → Kafka。
     */
    private void publishClientConnected(WebSocketSession session, WsDeviceSessionInfo ctx) {
        ClientConnectedEvent event = ClientConnectedEvent.builder()
                .tenantId(ctx.getTenantId())
                .clientId(ctx.getClientId())
                .event(DeviceActionTypeEnum.CONNECT.getValue())
                .success("success")
                .version(protocolVersion(session))
                .userId(ctx.getUsername())
                .address(remoteAddress(session))
                .channelId(session.getId())
                .build();
        wsDeviceEventPublisher.publish(
                KafkaTopicConstant.WEBSOCKET_CLIENT_CONNECTED, ctx.getClientId(), ctx.getTenantId(), event);
    }

    /**
     * 关闭事件 → Kafka,按关闭动因分流到与 MQTT 对齐的三个 topic:
     * <ul>
     *   <li>设备自己断 / 网络断 → {@code WEBSOCKET_CLIENT_DISCONNECTED}(DISCONNECT)</li>
     *   <li>心跳超时被服务端关 → {@code WEBSOCKET_SERVER_DISCONNECTED}(HEART_TIMEOUT)</li>
     *   <li>同 clientId 重复接入被顶 → {@code WEBSOCKET_DEVICE_KICKED}(KICKED)</li>
     * </ul>
     * 三者在下游都置 OFFLINE,分开投是为了让 device_action 审计能还原真实动因。
     */
    private void publishClosed(WebSocketSession session, WsDeviceSessionInfo ctx, WsCloseReason reason) {
        if (reason == WsCloseReason.HEART_TIMEOUT) {
            ByServerDisconnectEvent event = ByServerDisconnectEvent.builder()
                    .tenantId(ctx.getTenantId())
                    .clientId(ctx.getClientId())
                    .event(DeviceActionTypeEnum.HEART_TIMEOUT.getValue())
                    .success("success")
                    .address(remoteAddress(session))
                    .reason("heartbeat timeout")
                    .build();
            wsDeviceEventPublisher.publish(
                    KafkaTopicConstant.WEBSOCKET_SERVER_DISCONNECTED, ctx.getClientId(), ctx.getTenantId(), event);
            return;
        }
        if (reason == WsCloseReason.KICKED) {
            KickedEvent event = KickedEvent.builder()
                    .tenantId(ctx.getTenantId())
                    .clientId(ctx.getClientId())
                    .event(DeviceActionTypeEnum.KICKED.getValue())
                    .success("success")
                    .address(remoteAddress(session))
                    .kickReason(KICK_REASON_DUPLICATE)
                    .build();
            wsDeviceEventPublisher.publish(
                    KafkaTopicConstant.WEBSOCKET_DEVICE_KICKED, ctx.getClientId(), ctx.getTenantId(), event);
            return;
        }
        ClientDisconnectEvent event = ClientDisconnectEvent.builder()
                .tenantId(ctx.getTenantId())
                .clientId(ctx.getClientId())
                .event(DeviceActionTypeEnum.DISCONNECT.getValue())
                .success("success")
                .channelId(session.getId())
                .version(protocolVersion(session))
                .address(remoteAddress(session))
                .build();
        wsDeviceEventPublisher.publish(
                KafkaTopicConstant.WEBSOCKET_CLIENT_DISCONNECTED, ctx.getClientId(), ctx.getTenantId(), event);
    }

    /* ============================ 工具 ============================ */

    /**
     * 上行越权门 ── 判定规则见 {@link WsTopicOwnership},此处只负责把拒绝原因打清楚。
     *
     * @return 允许上行返 {@code true};越权返 {@code false}(调用方丢弃该帧)
     */
    private boolean topicBelongsToSession(WsDeviceSessionInfo ctx, String topic) {
        if (WsTopicOwnership.allows(ctx.getDeviceIdentification(), topic)) {
            return true;
        }
        log.warn("[ws-acl] 拒绝越权上行 clientId={} 认证设备={} 报文声称设备={} topic={}",
                ctx.getClientId(), StrUtil.blankToDefault(ctx.getDeviceIdentification(), "-"),
                WsTopicOwnership.claimedDevice(topic).orElse("-"), topic);
        return false;
    }

    /**
     * 是否为 ws 子协议 PING 报文 ── 按 {@code type} 字段严格判定。
     * <p>不做「原文包含 PING 字样」的模糊匹配:那会把
     * {@code {"type":"PUBLISH","payload":"PING"}} 这类业务报文当心跳吞掉。
     */
    private boolean isPingMessage(JSONObject envelope) {
        return envelope != null && TYPE_PING.equalsIgnoreCase(envelope.getString(FIELD_TYPE));
    }

    /**
     * 宽松解析为 JSON 对象 ── 非 JSON / 非对象(纯文本、hex、JSON 数组 / 标量)一律返回 empty,
     * 供上行宽松判定:能解析出标准信封 {@code {topic, payload}} 才拆,否则整条原文作 payload。
     */
    private static Optional<JSONObject> parseJsonObject(String text) {
        try {
            return Optional.ofNullable(JSON.parseObject(text));
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    /** 握手属性取值，缺省空串 */
    private static String attr(WebSocketSession session, String key) {
        Object value = session.getAttributes().get(key);
        return value == null ? "" : String.valueOf(value);
    }

    /**
     * ws 协议版本。jakarta 的 {@code Session#getProtocolVersion} 在 Spring 模型下没有对应 API，
     * 改从握手头读取，缺失时用 RFC 6455 的 13。
     */
    private static String protocolVersion(WebSocketSession session) {
        String version = session.getHandshakeHeaders().getFirst("Sec-WebSocket-Version");
        return StrUtil.isBlank(version) ? DEFAULT_WS_VERSION : version;
    }

    /**
     * 设备来源地址,形如 {@code /192.168.1.10:51234}。
     *
     * <p>取 {@code getRemoteAddress()} 而非 URI 的 host:URI 是<b>本端</b>的接入地址(broker 自己的域名/IP),
     * 每条事件都填成同一个值,做不了 IP 溯源。而 {@code address} 在
     * {@code DeviceProtocolEvent} 的契约里就是"设备来源网络地址",MQTT 侧插件透传的也是对端地址,
     * 两边口径必须一致。
     *
     * <p>⚠ 经四层网关 / LB 接入时这里拿到的是网关地址;要还原真实设备 IP 需要网关透传
     * {@code X-Forwarded-For} 并在此改读握手头 —— 当前部署未开启,故不预埋。
     */
    private static String remoteAddress(WebSocketSession session) {
        return session.getRemoteAddress() == null ? "" : String.valueOf(session.getRemoteAddress());
    }

    /**
     * 认证失败 / 出错时带原因关闭。
     * <p>CANNOT_ACCEPT(1003) 对应 Spring 的 {@link CloseStatus#NOT_ACCEPTABLE}。
     */
    private void closeQuietly(WebSocketSession session, String reason) {
        try {
            session.close(CloseStatus.NOT_ACCEPTABLE.withReason(reason));
        } catch (Exception e) {
            log.error("关闭 WebSocket 连接时出错: {}", e.getMessage());
        }
    }

    /**
     * 清理时静默关闭(吞异常,避免抛 RuntimeException 导致容器持有 session 泄漏)。
     */
    private void closeSilently(WebSocketSession session) {
        if (session == null) {
            return;
        }
        try {
            if (session.isOpen()) {
                session.close();
            }
        } catch (Exception e) {
            log.warn("close ws session failed, sessionId={}", session.getId(), e);
        }
    }
}
