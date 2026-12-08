package com.mqttsnet.thinglinks.common.ws.cluster;

import cn.hutool.core.util.IdUtil;
import cn.hutool.core.util.StrUtil;
import lombok.extern.slf4j.Slf4j;

import java.util.function.Supplier;

/**
 * 本节点在 WebSocket 集群路由中的标识。
 *
 * <p>标识值由使用方提供（通常取服务注册的 instanceId，与注册中心一致，便于运维定位实例）。
 * 此处不直接依赖 spring-cloud-commons：thinglinks-common 被非注册型模块共用，
 * 不应为取一个标识而引入注册中心相关依赖。
 *
 * <p>该值仅在进程运行期有意义：节点重启后标识变化，旧的注册项由 TTL 过期收敛，
 * 旧的 Stream 由长度裁剪自然消亡。取不到时退化为随机标识，
 * 保证单机开发与测试场景下集群路由逻辑仍可运行。
 *
 * @author mqttsnet
 */
@Slf4j
public class WsNodeIdProvider {

    private final String nodeId;

    /**
     * @param instanceIdSupplier 节点标识来源，返回空则退化为随机标识
     */
    public WsNodeIdProvider(Supplier<String> instanceIdSupplier) {
        this.nodeId = resolve(instanceIdSupplier);
        log.info("[ws-cluster] 本节点标识 nodeId={}", nodeId);
    }

    public String getNodeId() {
        return nodeId;
    }

    private static String resolve(Supplier<String> supplier) {
        String id = null;
        if (supplier != null) {
            try {
                id = supplier.get();
            } catch (Exception e) {
                log.warn("[ws-cluster] 获取节点标识失败 cause={}", e.getMessage());
            }
        }
        if (StrUtil.isNotBlank(id)) {
            return id;
        }
        String fallback = "local-" + IdUtil.fastSimpleUUID();
        log.warn("[ws-cluster] 未取到服务注册标识，使用随机 nodeId={}", fallback);
        return fallback;
    }
}
