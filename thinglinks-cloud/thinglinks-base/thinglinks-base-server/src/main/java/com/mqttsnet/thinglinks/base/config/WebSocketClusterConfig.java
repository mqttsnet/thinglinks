package com.mqttsnet.thinglinks.base.config;

import com.mqttsnet.basic.cache.stream.RedisStreamOps;
import com.mqttsnet.thinglinks.common.cache.CacheKeyModular;
import com.mqttsnet.thinglinks.common.cache.CacheKeyTable;
import com.mqttsnet.thinglinks.common.ws.cluster.WsNodeIdProvider;
import com.mqttsnet.thinglinks.common.ws.cluster.WsNodeRegistry;
import com.mqttsnet.thinglinks.common.ws.cluster.WsRegistryRenewer;
import com.mqttsnet.thinglinks.common.ws.cluster.WsStreamConsumer;
import com.mqttsnet.thinglinks.msg.ws.WebSocketSubjectHolder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 站内信 WebSocket 集群路由的接入侧装配。
 *
 * <p>多副本部署时用户连在哪个节点是不确定的,而发消息的往往是另一个节点:
 * 注册表记录连接归属,Stream 把消息投到持有连接的节点,本节点消费后落到本地会话。
 *
 * <p>只有真正持有 ws 连接的服务才需要这两个后台任务,故装配在启动模块;
 * 发送侧(节点标识、注册表、投递器)在 biz 层,见 {@code WsMsgClusterConfig}。
 *
 * @author mqttsnet
 */
@Slf4j
@Configuration
public class WebSocketClusterConfig {

    /**
     * 消费投递到本节点的站内信推送。
     */
    @Bean(initMethod = "start", destroyMethod = "stop")
    public WsStreamConsumer wsMsgStreamConsumer(RedisStreamOps redisStreamOps, WsNodeIdProvider wsNodeIdProvider,
                                                WebSocketSubjectHolder webSocketSubjectHolder) {
        return new WsStreamConsumer(redisStreamOps, CacheKeyModular.BASE, CacheKeyTable.Base.WS_MSG,
                wsNodeIdProvider.getNodeId(), webSocketSubjectHolder::deliverLocal);
    }

    /**
     * 为本节点持有的连接续期注册项,避免连接还在、注册项已过期。
     */
    @Bean(initMethod = "start", destroyMethod = "stop")
    public WsRegistryRenewer wsMsgRegistryRenewer(WsNodeRegistry wsNodeRegistry, WsNodeIdProvider wsNodeIdProvider,
                                                  WebSocketSubjectHolder webSocketSubjectHolder) {
        return new WsRegistryRenewer(wsNodeRegistry, wsNodeIdProvider, CacheKeyModular.BASE,
                CacheKeyTable.Base.WS_MSG, webSocketSubjectHolder::localPrincipals);
    }
}
