package com.mqttsnet.thinglinks.video.cache;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * SIP 服务信息缓存对象
 * <p>
 * 存储在 Redis 中，供集群部署时各实例共享 SIP 节点信息。
 * 每个 video-server 实例启动 SipLayer 后，将自身的 SIP 监听信息写入 Redis，
 * 其他实例可通过此缓存查找目标 SIP 节点。
 * </p>
 *
 * @author mqttsnet
 * @date 2026-04-05
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
@Schema(description = "SIP 服务信息缓存对象")
public class SipServerInfoCacheVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 实例唯一标识（如 IP:PORT 或 UUID）
     */
    @Schema(description = "实例唯一标识")
    private String instanceId;

    /**
     * SIP 监听 IP 列表
     */
    @Schema(description = "SIP 监听 IP 列表")
    private List<String> monitorIps;

    /**
     * SIP 监听端口（容器内）
     */
    @Schema(description = "SIP 监听端口（容器内）")
    private Integer port;

    /**
     * 本实例的对外可达地址：设备要填到摄像头「SIP 服务器地址」里的值。
     * <p>来自 {@code sip.public-host}；未配置时是自动扫描到的网卡地址。
     */
    @Schema(description = "对外可达地址（设备填这个）")
    private String publicHost;

    /**
     * 本实例的对外可达端口：设备要填到摄像头「SIP 服务器端口」里的值。
     * <p>来自 {@code sip.public-port}；未配置时与监听端口相同。
     * 做了宿主机端口映射时两者不同，同宿主多实例正是靠它区分。
     */
    @Schema(description = "对外可达端口（设备填这个）")
    private Integer publicPort;

    /**
     * SIP 域
     */
    @Schema(description = "SIP 域")
    private String domain;

    /**
     * SIP 服务器编号（设备端 GB28181 配置里的「SIP 服务器编号」值）。
     */
    @Schema(description = "SIP 服务器编号")
    private String sipId;

    /**
     * 在线状态
     */
    @Schema(description = "在线状态")
    private Boolean onlineStatus;

    /**
     * 注册/续期时间
     */
    @Schema(description = "注册时间")
    private LocalDateTime registerTime;
}
