package com.mqttsnet.thinglinks.video.config;

import com.mqttsnet.basic.cache.stream.RedisStreamOps;
import com.mqttsnet.thinglinks.common.cache.CacheKeyModular;
import com.mqttsnet.thinglinks.common.cache.CacheKeyTable;
import com.mqttsnet.thinglinks.common.ws.cluster.WsNodeIdProvider;
import com.mqttsnet.thinglinks.common.ws.cluster.WsNodeRegistry;
import com.mqttsnet.thinglinks.common.ws.cluster.WsRegistryRenewer;
import com.mqttsnet.thinglinks.common.ws.cluster.WsStreamConsumer;
import com.mqttsnet.thinglinks.video.ws.VideoWebSocketSessionHolder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * video 的 WebSocket 集群路由接入侧装配（设备状态、告警两个频道各一套）。
 *
 * <p>多副本部署时观察者连在哪个节点是不确定的，而产生事件的往往是另一个节点：
 * 注册表记录连接归属，Stream 把消息投到持有连接的节点，本节点消费后落到本地会话。
 *
 * <p>只有真正持有 ws 连接的服务才需要这些后台任务，故装配在启动模块；
 * 发送侧（节点标识、注册表、投递器）在 biz 层，见 {@code WsVideoClusterConfig}。
 *
 * <p>流媒体指标端点不在此列：它是每条连接自己起定时任务查数据推自己，
 * 推送源就在持有连接的节点上，无需跨节点投递。
 *
 * @author mqttsnet
 */
@Slf4j
@Configuration
public class WebSocketClusterConfig {

    @Bean(initMethod = "start", destroyMethod = "stop")
    public WsStreamConsumer wsDeviceStatusStreamConsumer(RedisStreamOps redisStreamOps,
                                                         WsNodeIdProvider wsNodeIdProvider,
                                                         VideoWebSocketSessionHolder sessionHolder) {
        return new WsStreamConsumer(redisStreamOps, CacheKeyModular.VIDEO, CacheKeyTable.Video.WS_DEVICE_STATUS,
                wsNodeIdProvider.getNodeId(), sessionHolder::deliverDeviceStatus);
    }

    @Bean(initMethod = "start", destroyMethod = "stop")
    public WsRegistryRenewer wsDeviceStatusRegistryRenewer(WsNodeRegistry wsNodeRegistry,
                                                           WsNodeIdProvider wsNodeIdProvider,
                                                           VideoWebSocketSessionHolder sessionHolder) {
        return new WsRegistryRenewer(wsNodeRegistry, wsNodeIdProvider, CacheKeyModular.VIDEO,
                CacheKeyTable.Video.WS_DEVICE_STATUS, sessionHolder::deviceStatusPrincipals);
    }

    @Bean(initMethod = "start", destroyMethod = "stop")
    public WsStreamConsumer wsAlarmStreamConsumer(RedisStreamOps redisStreamOps,
                                                  WsNodeIdProvider wsNodeIdProvider,
                                                  VideoWebSocketSessionHolder sessionHolder) {
        return new WsStreamConsumer(redisStreamOps, CacheKeyModular.VIDEO, CacheKeyTable.Video.WS_ALARM,
                wsNodeIdProvider.getNodeId(), sessionHolder::deliverAlarm);
    }

    @Bean(initMethod = "start", destroyMethod = "stop")
    public WsRegistryRenewer wsAlarmRegistryRenewer(WsNodeRegistry wsNodeRegistry,
                                                    WsNodeIdProvider wsNodeIdProvider,
                                                    VideoWebSocketSessionHolder sessionHolder) {
        return new WsRegistryRenewer(wsNodeRegistry, wsNodeIdProvider, CacheKeyModular.VIDEO,
                CacheKeyTable.Video.WS_ALARM, sessionHolder::alarmPrincipals);
    }
}
