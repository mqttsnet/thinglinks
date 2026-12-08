package com.mqttsnet.thinglinks.video.cache;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * Description:
 * 参与主动拉流设备存活探测的副本节点信息。
 *
 * <p>每个 video-server 副本周期性把自己注册进来，探测时据此计算分片：
 * 把在线节点按 {@code nodeId} 排序，自己所处的位置即分片序号，节点总数即分片总数。
 *
 * <p>只存分片必需的字段。这里不学 SIP 节点表保留离线记录——分片只关心「当前有几个活着的副本」，
 * 把死节点算进分片总数会让它名下那一份设备整轮无人探测。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-12
 */
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class LivenessProbeNodeCacheVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 节点标识，取自 {@code LivenessProbeNodeIdentity.nodeId()}，形如 {@code 主机名@网卡IP:HTTP端口}。
     *
     * <p>分片按它排序，所以要求集群内唯一且进程生命周期内稳定。带端口是硬要求：
     * 同机多副本的主机名与 IP 完全相同，只靠 {@code 主机名@IP} 会在表里合并成一条，
     * 分片总数恒为 1，每个副本都当自己是唯一节点而各探全量。
     *
     * <p>主机名解析不出来时 {@code LivenessProbeNodeIdentity} 会退回随机串并打 warn，
     * 那种情况下重启会换标识，表现为旧记录滞留到 TTL 过期——分片总数短暂偏大，下一轮自行收敛。
     */
    private String nodeId;

    /**
     * 最近一次注册时间，<b>判活就看它</b>。
     *
     * <p>不能改由 Redis TTL 判活：Hash 的过期是整 key 级，任一副本注册都会把整张表
     * （含已下线副本的 field）一起续命，死节点因此永不消失、分片总数被永久撑大。
     */
    private LocalDateTime registerTime;
}
