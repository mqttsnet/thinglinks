package com.mqttsnet.thinglinks.common.ws.cluster;

import cn.hutool.core.util.IdUtil;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.common.cache.ws.WsNodeRegistryCacheKeyBuilder;
import lombok.extern.slf4j.Slf4j;

import java.time.Duration;
import java.util.Collections;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/**
 * 周期续期本节点持有的 WebSocket 连接注册项。
 *
 * <p>注册项带 TTL,靠过期收敛节点异常退出留下的脏数据;连接只要还活着就必须持续续期,
 * 否则 TTL 一到,推送方查不到本节点,连接虽在却收不到消息。
 *
 * <p>续期动作与注册相同({@link WsNodeRegistry#register}):Redis 重启或 key 被逐出时,
 * 单纯延长过期时间无济于事,重新写入才能让存活的连接自愈。
 *
 * <p>自带守护线程而非依赖 {@code @Scheduled}:该能力面向所有接入 ws 集群的服务,
 * 不应要求宿主服务开启 Spring 定时任务。
 *
 * @author mqttsnet
 */
@Slf4j
public class WsRegistryRenewer implements Runnable {

    /**
     * 续期周期。取 TTL 的三分之一,允许连续两次续期失败仍不至于让注册项过期。
     */
    private static final Duration INTERVAL = WsNodeRegistryCacheKeyBuilder.EXPIRE.dividedBy(3);

    private final WsNodeRegistry registry;
    private final WsNodeIdProvider nodeIdProvider;
    private final String modular;
    private final String bizTable;
    private final Supplier<Set<WsPrincipal>> localPrincipals;
    private final AtomicBoolean running = new AtomicBoolean(false);

    private Thread worker;

    /**
     * @param localPrincipals 本节点当前持有连接的标识集合,由会话表提供
     */
    public WsRegistryRenewer(WsNodeRegistry registry, WsNodeIdProvider nodeIdProvider,
                             String modular, String bizTable, Supplier<Set<WsPrincipal>> localPrincipals) {
        this.registry = registry;
        this.nodeIdProvider = nodeIdProvider;
        this.modular = modular;
        this.bizTable = bizTable;
        this.localPrincipals = localPrincipals;
    }

    /**
     * 启动续期线程。重复调用无副作用。
     */
    public void start() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        worker = new Thread(this, "ws-registry-renewer");
        worker.setDaemon(true);
        worker.start();
        log.info("[ws-cluster] 注册表续期启动 modular={} bizTable={} interval={}s",
                modular, bizTable, INTERVAL.getSeconds());
    }

    /**
     * 停止续期。剩余注册项由 TTL 过期收敛。
     */
    public void stop() {
        if (!running.compareAndSet(true, false)) {
            return;
        }
        if (worker != null) {
            worker.interrupt();
        }
        log.info("[ws-cluster] 注册表续期停止 modular={} bizTable={}", modular, bizTable);
    }

    @Override
    public void run() {
        while (running.get()) {
            try {
                Thread.sleep(INTERVAL.toMillis());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            if (!running.get()) {
                return;
            }
            renewOnce();
        }
    }

    private void renewOnce() {
        // 每轮续期是一次独立的执行入口,注入链路 id 以便日志串联(ContextUtil 会同步写入 MDC)。
        // 本方法跑在专属守护线程上,不与请求线程共享,故只需覆盖不需清理。
        ContextUtil.setLogTraceId(IdUtil.fastSimpleUUID());

        String nodeId = nodeIdProvider.getNodeId();
        Set<WsPrincipal> principals = principals();
        for (WsPrincipal target : principals) {
            // 单个失败不影响其余:register 内部已吞异常并记日志
            registry.register(modular, bizTable, target, nodeId);
        }
        if (!principals.isEmpty()) {
            log.debug("[ws-cluster] 注册表续期完成 node={} count={}", nodeId, principals.size());
        }
    }

    private Set<WsPrincipal> principals() {
        try {
            Set<WsPrincipal> principals = localPrincipals.get();
            return principals == null ? Collections.emptySet() : principals;
        } catch (Exception e) {
            log.warn("[ws-cluster] 读取本节点连接标识失败 cause={}", e.getMessage());
            return Collections.emptySet();
        }
    }
}
