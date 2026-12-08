package com.mqttsnet.thinglinks.video.manager.jt1078;

import cn.hutool.core.util.IdUtil;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.ObjectUtils;

import java.net.InetAddress;

/**
 * 本进程的节点标识。
 *
 * <p>用来回答一个多副本部署下才会出现的问题：<b>这条终端连接握在哪个副本手里。</b>
 * JT1078 的连接是 Netty Channel，只存在于某一个 JVM 的内存里，而在线状态写在共享 Redis。
 * 不记下持有者的话，另一个副本收到点播请求时只知道「Redis 说它在线」，
 * 却拿不到那条连接——报出来的是「终端不在线」，和界面上的「在线」自相矛盾。</p>
 *
 * <p>注意与 SIP 的 {@code instanceId} 不是同一个值：那个是 {@code host@ip:sipPort}，
 * 已经被 SIP 节点视图持久化，格式不能动。这里只取节点身份 {@code host@ip}，
 * 两者可以互相对上，但不要混用。</p>
 */
@Slf4j
@Component
public class VideoInstanceIdentity {

    private final String nodeId;

    public VideoInstanceIdentity() {
        this.nodeId = resolve();
        log.info("[VIDEO] 本实例节点标识: {}", nodeId);
    }

    /**
     * @return 节点标识，进程生命周期内不变
     */
    public String nodeId() {
        return nodeId;
    }

    /**
     * 判断某个标识是否指向本进程。
     *
     * @param candidate 待判断的标识，可为空
     * @return 是本进程返回 true
     */
    public boolean isSelf(String candidate) {
        return candidate != null && candidate.equals(nodeId);
    }

    private String resolve() {
        String host = null;
        String ip = null;
        try {
            InetAddress local = InetAddress.getLocalHost();
            host = local.getHostName();
            ip = local.getHostAddress();
        } catch (Exception unresolved) {
            log.warn("[VIDEO] 主机名解析失败: {}", unresolved.getMessage());
        }
        if (ObjectUtils.isEmpty(host)) {
            host = System.getenv("HOSTNAME");
        }
        if (ObjectUtils.isEmpty(host)) {
            // 退回随机串意味着重启后标识会变：旧的连接记录会被判成「别的副本」而不是「自己的陈旧记录」，
            // 表现是清理不掉。记 warn 让运维知道该配 HOSTNAME。
            host = IdUtil.fastSimpleUUID().substring(0, 8);
            log.warn("[VIDEO] 无法获取主机名，节点标识退回随机串，重启后会变化: {}", host);
        }
        return ObjectUtils.isEmpty(ip) ? host : host + "@" + ip;
    }
}
