package com.mqttsnet.thinglinks.broker.ws.service.impl;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.broker.common.counter.DownLinkDataReportCounter;
import com.mqttsnet.thinglinks.broker.common.session.WsDeviceSessionRegistry;
import com.mqttsnet.thinglinks.broker.ws.service.WebSocketBrokerService;
import com.mqttsnet.thinglinks.broker.ws.session.WebSocketSubject;
import com.mqttsnet.thinglinks.broker.ws.session.WsDeviceClusterHolder;
import com.mqttsnet.thinglinks.broker.ws.session.WsTenantResolver;
import com.mqttsnet.thinglinks.entity.ws.protocol.WsCommandProtocolEncoder;
import com.mqttsnet.thinglinks.vo.query.PublishWebSocketMessageRequestVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;


/**
 * WebSocketBroker API 实现类。
 *
 * <h3>下行命令:注册表定位 + 定向投递</h3>
 * publishMessage 流程:
 * <ol>
 *   <li>在线校验:查 Redis session 信息,离线直接抛"设备不在线"</li>
 *   <li>编码 ws 子协议报文</li>
 *   <li>交 {@link WsDeviceClusterHolder} 投递:查集群注册表得到持有该设备连接的节点,
 *       本节点持有则直推 socket(不绕 Redis),否则投一条 Redis Stream 给目标节点</li>
 * </ol>
 * 不走 Kafka 全量广播:每个节点消费后自行过滤是 N 个节点 N 倍无效投递,
 * 且为了让每个节点都收到还得用 assign 模式绕开消费组、把分区区间写死在代码里。定向投递没有这两个问题,WS 扇出也不依赖 Kafka。
 *
 * @author ShiHuan Sun
 */
@Slf4j
@RequiredArgsConstructor
@Service
public class WebSocketBrokerServiceImpl implements WebSocketBrokerService {

    private final DownLinkDataReportCounter downLinkDataReportCounter;
    private final WsDeviceSessionRegistry wsDeviceSessionRegistry;
    private final WsDeviceClusterHolder wsDeviceClusterHolder;

    /**
     * 下行命令入口 ── 在线校验 + 编码 + 定向投递。
     *
     * @param publishMessageRequestVO 命令参数(含 clientId / topic / payload / reqId)
     * @return 已编码并投递的子协议 JSON
     * @throws BizException 设备不在线
     */
    @Override
    public String publishMessage(PublishWebSocketMessageRequestVO publishMessageRequestVO) throws BizException {
        String clientId = publishMessageRequestVO.getClientId();
        String topic = publishMessageRequestVO.getTopic();
        log.info("[ws-publish] preparing clientId={} topic={}", clientId, topic);

        if (StrUtil.isBlank(clientId)) {
            throw new BizException("clientId 不能为空");
        }

        // 租户口径必须与接入端点登记时完全一致(见 WsTenantResolver):
        // 请求带了就用请求的,没带则退到 clientId 的 @租户 后缀。对不齐会直接判成"设备不在线"。
        String tenant = WsTenantResolver.resolve(publishMessageRequestVO.getTenantId(), clientId);
        Long tenantId = WsTenantResolver.toLong(tenant);
        // 下行数据下发计数(broker 自维护,旁路统计不影响主链路)
        downLinkDataReportCounter.incrementDownLink();

        // 1. 在线校验(查 Redis session 信息;离线直接返回,免无谓投递)
        if (!wsDeviceSessionRegistry.isOnline(tenantId, clientId)) {
            log.warn("[ws-publish] device offline (no session) clientId={}", clientId);
            throw new BizException("设备不在线: " + clientId);
        }

        // 2. 编码为 ws 子协议 JSON(一次性;本地直推 / 跨节点投递都用同一份)
        String json = encodeCommand(publishMessageRequestVO);

        // 3. 定向投递:查集群注册表定位持有该连接的节点。本节点持有则直推 socket(不绕 Redis),
        //    否则投一条 Stream 给目标节点,由其 WsStreamConsumer 落地。
        wsDeviceClusterHolder.push(tenant, clientId, json,
                (target, type, payload) -> publishLocal(target.principal(), payload));
        return json;
    }

    /**
     * 本节点直推 ── 集群投递判定目标是本节点、或 Stream 消费方落地时调用。
     * <p>用非创建式 {@code Holder.getSubject().get(clientId)} 探测:本节点未持有该 session 时返回 null,
     * 说明注册表已过期或设备刚迁走,抛出"未找到"。
     *
     * @param clientId    客户端 ID
     * @param encodedJson 已编码的子协议 JSON
     * @return 已发送的子协议 JSON
     */
    public String publishLocal(String clientId, String encodedJson) {
        WebSocketSubject subject = WebSocketSubject.Holder.getSubject().get(clientId);
        if (subject == null) {
            throw new BizException("Local ws session not found: " + clientId);
        }
        try {
            subject.notify(encodedJson);
            log.info("[ws-publish] pushed locally clientId={}", clientId);
            return encodedJson;
        } catch (Exception e) {
            log.error("[ws-publish] local push failed clientId={} cause={}", clientId, e.getMessage(), e);
            throw new BizException("Push to local session failed: " + e.getMessage());
        }
    }

    private String encodeCommand(PublishWebSocketMessageRequestVO vo) {
        String messageId = vo.getReqId() == null ? null : String.valueOf(vo.getReqId());
        return messageId == null
                ? WsCommandProtocolEncoder.encodeDown(vo.getTopic(), vo.getPayload())
                : WsCommandProtocolEncoder.encodeDown(vo.getTopic(), vo.getPayload(), messageId);
    }
}
