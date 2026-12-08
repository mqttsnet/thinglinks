package com.mqttsnet.thinglinks.video.manager.stream;

import cn.hutool.core.util.IdUtil;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.ObjectUtils;

import java.net.InetAddress;

/**
 * Description:
 * 存活探测的分片节点标识。
 *
 * <p>回答的是「这一轮该由哪个副本探这台设备」，取值 {@code 主机名@IP:HTTP端口}。
 *
 * <p><b>为什么不复用 {@code VideoInstanceIdentity}</b>：那个是「JT1078 连接握在谁手里」，
 * 取值 {@code 主机名@IP} 且已经作为 owner 写进 Redis，格式不能动——改了会让存量记录
 * 全部判成「别的副本」，表现是点播报「终端不在线」。两者语义本就不同：
 * 连接归属看的是进程身份，分片看的是「集群里互不相同的一个位置」。
 *
 * <p><b>为什么必须带端口</b>：同一台宿主机跑两个副本时（容器共享 host 网络、或同机多实例），
 * {@code 主机名@IP} 完全相同，节点表里只会留下一条记录，分片总数恒为 1，
 * 两个副本都认为「只有我一个」从而各探全量——分片静默失效，失败计数被放大，
 * 阈值防抖随之失灵。加上进程独占的 HTTP 端口才能天然区分。
 *
 * <p>主机名解析不出来时退回随机串：重启后标识会变，旧记录滞留到 TTL 过期，
 * 分片总数短暂偏大、下一轮自行收敛，不影响正确性。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-12
 */
@Slf4j
@Component
public class LivenessProbeNodeIdentity {

    private final String nodeId;

    public LivenessProbeNodeIdentity(@Value("${server.port:0}") int serverPort) {
        this.nodeId = resolve(serverPort);
        log.info("[存活探测] 本副本分片标识: {}", nodeId);
    }

    /**
     * @return 分片标识，进程生命周期内不变
     */
    public String nodeId() {
        return nodeId;
    }

    private String resolve(int serverPort) {
        String host = null;
        String ip = null;
        try {
            InetAddress local = InetAddress.getLocalHost();
            host = local.getHostName();
            ip = local.getHostAddress();
        } catch (Exception unresolved) {
            log.warn("[存活探测] 主机名解析失败: {}", unresolved.getMessage());
        }
        if (ObjectUtils.isEmpty(host)) {
            host = System.getenv("HOSTNAME");
        }
        if (ObjectUtils.isEmpty(host)) {
            host = IdUtil.fastSimpleUUID().substring(0, 8);
            log.warn("[存活探测] 无法获取主机名，分片标识退回随机串，重启后会变化: {}", host);
        }
        String hostPart = ObjectUtils.isEmpty(ip) ? host : host + "@" + ip;
        return serverPort > 0 ? hostPart + ":" + serverPort : hostPart;
    }
}
