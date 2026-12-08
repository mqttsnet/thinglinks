package com.mqttsnet.thinglinks.broker.config;

import com.mqttsnet.basic.cache.stream.RedisStreamOps;
import com.mqttsnet.thinglinks.broker.ws.service.impl.WebSocketBrokerServiceImpl;
import com.mqttsnet.thinglinks.broker.ws.session.WsDeviceClusterHolder;
import com.mqttsnet.thinglinks.common.cache.CacheKeyModular;
import com.mqttsnet.thinglinks.common.cache.CacheKeyTable;
import com.mqttsnet.thinglinks.common.ws.cluster.WsNodeIdProvider;
import com.mqttsnet.thinglinks.common.ws.cluster.WsNodeRegistry;
import com.mqttsnet.thinglinks.common.ws.cluster.WsRegistryRenewer;
import com.mqttsnet.thinglinks.common.ws.cluster.WsStreamConsumer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 设备 ws 下行命令的集群路由接入侧装配。
 *
 * <p>不采用 Kafka 消费者全量消费再按本地 session 过滤的方式（那需要用 {@code topicPartitions} 的 assign 模式
 * 绕开消费组语义）：由注册表定位目标节点、Stream 定向投递，只有持有连接的节点会收到。
 *
 * <p>只有真正持有 ws 连接的服务才需要这两个后台任务，故装配在启动模块；
 * 发送侧（节点标识、注册表、投递器）在 biz 层，见 {@code WsBrokerClusterConfig}。
 *
 * @author mqttsnet
 */
@Slf4j
@Configuration
public class WebSocketClusterConfig {

    /**
     * 消费投递到本节点的下行命令，落到本地 ws session。
     */
    @Bean(initMethod = "start", destroyMethod = "stop")
    public WsStreamConsumer wsCommandDownlinkStreamConsumer(RedisStreamOps redisStreamOps,
                                                            WsNodeIdProvider wsNodeIdProvider,
                                                            WebSocketBrokerServiceImpl webSocketBrokerService) {
        return new WsStreamConsumer(redisStreamOps, CacheKeyModular.BROKER,
                CacheKeyTable.Broker.WS_COMMAND_DOWNLINK, wsNodeIdProvider.getNodeId(),
                (target, type, payload) -> webSocketBrokerService.publishLocal(target.principal(), payload));
    }

    /**
     * 为本节点持有的设备连接续期注册项，避免连接还在、注册项已过期导致下行投不到。
     */
    @Bean(initMethod = "start", destroyMethod = "stop")
    public WsRegistryRenewer wsCommandDownlinkRegistryRenewer(WsNodeRegistry wsNodeRegistry,
                                                              WsNodeIdProvider wsNodeIdProvider,
                                                              WsDeviceClusterHolder wsDeviceClusterHolder) {
        return new WsRegistryRenewer(wsNodeRegistry, wsNodeIdProvider, CacheKeyModular.BROKER,
                CacheKeyTable.Broker.WS_COMMAND_DOWNLINK, wsDeviceClusterHolder::localPrincipals);
    }
}
