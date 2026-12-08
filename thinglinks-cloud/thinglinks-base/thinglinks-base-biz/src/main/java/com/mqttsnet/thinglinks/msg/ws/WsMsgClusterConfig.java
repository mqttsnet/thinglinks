package com.mqttsnet.thinglinks.msg.ws;

import cn.hutool.core.net.NetUtil;
import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.cache.repository.CachePlusOps;
import com.mqttsnet.basic.cache.stream.RedisStreamOps;
import com.mqttsnet.thinglinks.common.ws.cluster.WsClusterPusher;
import com.mqttsnet.thinglinks.common.ws.cluster.WsNodeIdProvider;
import com.mqttsnet.thinglinks.common.ws.cluster.WsNodeRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.cloud.commons.util.InetUtils;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/**
 * 站内信 WebSocket 集群推送的发送侧装配。
 *
 * <p>放在 biz 而非启动模块:base-executor 执行定时发消息任务,同样引入本模块并调用
 * {@link WebSocketSubjectHolder#notify},它不持有 ws 连接却必须能把消息投给持有连接的节点。
 * 消费侧(读本节点 Stream、续期注册项)只有真正接入 ws 连接的服务才需要,不在此装配。
 *
 * @author mqttsnet
 */
@Slf4j
@Configuration
public class WsMsgClusterConfig {

    /**
     * 节点标识取 {@code 服务名@IP:端口},与注册中心里的实例一一对应,便于按 nodeId 反查是哪个副本。
     *
     * <p>不取 {@code Registration}:Nacos 的实现未提供 instanceId,而其端口要等 Web 容器启动后
     * 由服务注册流程回填——本配置的 Bean 在容器启动前就已创建,那时读到的端口还不是真正监听的端口。
     * 配置端口则在环境里现成可读,取值时机不受启动顺序影响。
     *
     * <p>随机端口({@code server.port=0})下 IP:端口 无法区分同机副本,此时返回空,
     * 由 {@link WsNodeIdProvider} 退化为随机标识——标识不便于定位,但仍能保证唯一。
     */
    @Bean
    public WsNodeIdProvider wsNodeIdProvider(Environment environment, ObjectProvider<InetUtils> inetUtilsProvider) {
        return new WsNodeIdProvider(() -> {
            String port = environment.getProperty("server.port");
            if (StrUtil.isBlank(port) || "0".equals(port)) {
                return null;
            }
            String appName = environment.getProperty("spring.application.name", "thinglinks");
            return appName + "@" + localHost(inetUtilsProvider) + ":" + port;
        });
    }

    @Bean
    public WsNodeRegistry wsNodeRegistry(CachePlusOps cachePlusOps) {
        return new WsNodeRegistry(cachePlusOps);
    }

    @Bean
    public WsClusterPusher wsClusterPusher(WsNodeRegistry wsNodeRegistry, RedisStreamOps redisStreamOps,
                                           WsNodeIdProvider wsNodeIdProvider) {
        return new WsClusterPusher(wsNodeRegistry, redisStreamOps, wsNodeIdProvider);
    }

    /**
     * 多网卡/容器内取 IP 交给 spring-cloud 的 {@code InetUtils},其可按配置排除回环与指定网段;
     * 该组件缺失时退回本机地址。
     */
    private static String localHost(ObjectProvider<InetUtils> inetUtilsProvider) {
        InetUtils inetUtils = inetUtilsProvider.getIfAvailable();
        if (inetUtils == null) {
            return NetUtil.getLocalhostStr();
        }
        return inetUtils.findFirstNonLoopbackHostInfo().getIpAddress();
    }
}
