package com.mqttsnet.thinglinks.link.config;

import com.mqttsnet.basic.cache.stream.RedisStreamOps;
import com.mqttsnet.thinglinks.common.cache.CacheKeyModular;
import com.mqttsnet.thinglinks.common.cache.CacheKeyTable;
import com.mqttsnet.thinglinks.common.ws.cluster.WsNodeIdProvider;
import com.mqttsnet.thinglinks.common.ws.cluster.WsNodeRegistry;
import com.mqttsnet.thinglinks.common.ws.cluster.WsRegistryRenewer;
import com.mqttsnet.thinglinks.common.ws.cluster.WsStreamConsumer;
import com.mqttsnet.thinglinks.ws.session.DeviceShadowWebSocketHolder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 设备影子 WebSocket 集群路由的接入侧装配。
 *
 * <p>多副本部署时观察者连在哪个节点是不确定的,而产生影子变更的往往是另一个节点:
 * 注册表记录连接归属,Stream 把消息投到持有连接的节点,本节点消费后落到本地会话。
 *
 * <p>只有真正持有 ws 连接的服务才需要这两个后台任务,故装配在启动模块;
 * 发送侧(节点标识、注册表、投递器)在 biz 层,见 {@code WsDeviceShadowClusterConfig}。
 *
 * @author mqttsnet
 */
@Slf4j
@Configuration
public class WebSocketClusterConfig {

    /**
     * 消费投递到本节点的设备影子推送。
     */
    @Bean(initMethod = "start", destroyMethod = "stop")
    public WsStreamConsumer wsDeviceShadowStreamConsumer(RedisStreamOps redisStreamOps,
                                                         WsNodeIdProvider wsNodeIdProvider,
                                                         DeviceShadowWebSocketHolder deviceShadowWebSocketHolder) {
        return new WsStreamConsumer(redisStreamOps, CacheKeyModular.LINK, CacheKeyTable.Link.WS_DEVICE_SHADOW,
                wsNodeIdProvider.getNodeId(), deviceShadowWebSocketHolder::deliverLocal);
    }

    /**
     * 为本节点持有的连接续期注册项,避免连接还在、注册项已过期。
     */
    @Bean(initMethod = "start", destroyMethod = "stop")
    public WsRegistryRenewer wsDeviceShadowRegistryRenewer(WsNodeRegistry wsNodeRegistry,
                                                           WsNodeIdProvider wsNodeIdProvider,
                                                           DeviceShadowWebSocketHolder deviceShadowWebSocketHolder) {
        return new WsRegistryRenewer(wsNodeRegistry, wsNodeIdProvider, CacheKeyModular.LINK,
                CacheKeyTable.Link.WS_DEVICE_SHADOW, deviceShadowWebSocketHolder::localPrincipals);
    }
}
