package com.mqttsnet.thinglinks.video.dto.jt1078;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * JT/T 1078 终端连接缓存对象。
 * <p>
 * Jt1078ConnectionInfo (record) 的可序列化 POJO 镜像，用于 Redis 存储。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-04-11
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Jt1078ConnectionCache implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private String simNumber;

    private String plateNumber;

    private Integer channelCount;

    private String ip;

    private Integer port;

    private LocalDateTime loginTime;

    /**
     * 持有这条连接的副本节点标识。
     *
     * <p>连接是 Netty Channel，只活在某一个 JVM 里；在线状态却写在共享 Redis。
     * 没有这个字段，别的副本只能判断「在线」却下发不了命令，还会报成「终端不在线」。</p>
     */
    private String instanceId;
}
