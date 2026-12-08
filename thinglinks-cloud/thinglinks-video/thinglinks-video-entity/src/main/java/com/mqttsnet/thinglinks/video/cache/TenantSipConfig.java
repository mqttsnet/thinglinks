package com.mqttsnet.thinglinks.video.cache;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * Description:
 * 租户 SIP 配置值对象（组合租户业务参数 + 物理层参数）。
 * <p>
 * 供 SipMessageBuilder、Commander 等使用，替代原 SipConfig 全局单例。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-04-10
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TenantSipConfig implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    // === 租户级（从 Redis/DB）：只放身份，不放地址 ===
    private String sipId;
    private String domain;
    private String password;
    private Integer registerInterval;
    /** 注册来源IP白名单，留空表示不启用 */
    private String ipWhitelist;
    /** 是否允许设备自动建档；为空按允许处理 */
    private Integer allowDeviceAutoRegister;
    /** 自动建档设备的通道数上限，为空取 {@link #DEFAULT_AUTO_REGISTER_CHANNEL_LIMIT} */
    private Integer autoRegisterChannelLimit;

    // === 实例级（由 TenantSipConfigProvider 解析后传入）===
    /** 本实例的对外可达地址，见 {@link #getEffectiveHost()} */
    private String host;
    /** 本实例的对外可达端口；容器内监听端口另由 {@code sip.port} 决定，两者可以不同 */
    private Integer port;

    /**
     * 本平台"对外身份"地址，用于 Via / Contact / CallId 与发送 Provider 选择。
     *
     * <p>取值由 {@code TenantSipConfigProvider} 解析：优先 {@code sip.public-host}
     * （运维在编排里按实例注入），留空则回落到 {@code SipLayer} 扫到的网卡地址。
     * <b>生产必须显式配置</b>——不配会写成容器内网 IP，虽然 Via 带 rport 能让响应回来，
     * 但设备按 Contact 主动发的 BYE 会打不回来。</p>
     *
     * <p>各部署形态该填什么：</p>
     * <ul>
     *   <li><b>云服务器（ECS/EIP）</b>：填公网 IP 或 LB IP。云 IaaS 通常把 EIP 以 NAT 方式挂在
     *       内网卡上，本机网卡列表里没有公网 IP，因此 {@code getUdpSipProvider} 精确匹配会失败并
     *       fallback 到本机任意 Provider——包从内网卡出去、经云 NAT 改写源地址发出，设备回包再经
     *       NAT 反向映射回来。<b>这里的 fallback 是预期行为，不是错误。</b></li>
     *   <li><b>Docker bridge + 端口映射</b>：填宿主机对外 IP，{@link #getPort()} 填映射后的宿主端口。
     *       容器内 Provider 从 eth0（172.17.x）发包，iptables MASQUERADE 改写源 IP；
     *       回包经端口映射回到容器。同宿主多实例就是靠不同的映射端口区分。</li>
     *   <li><b>K8s NodePort / LB</b>：填节点公网 IP 或 LB IP，端口填 NodePort（例如外 30060 → Pod 5060）。
     *       摄像头配置的端口要和这里一致。</li>
     * </ul>
     *
     * <p>对外地址是实例属性而非租户属性，多实例部署下不能从租户级字段解析；优先级解析在 Provider 中完成。</p>
     */
    public String getEffectiveHost() {
        return host;
    }

    /**
     * 从 CacheVO + 物理参数构建
     */
    /** 自动建档设备的通道数上限缺省值 */
    public static final int DEFAULT_AUTO_REGISTER_CHANNEL_LIMIT = 64;

    /** 取通道数上限；空值或非正数一律取缺省，避免配错成 0 把所有设备都挡住。 */
    public int effectiveAutoRegisterChannelLimit() {
        return autoRegisterChannelLimit == null || autoRegisterChannelLimit <= 0
                ? DEFAULT_AUTO_REGISTER_CHANNEL_LIMIT : autoRegisterChannelLimit;
    }

    /** 允许自动建档否；空值按允许，保证存量租户升级后行为不变。 */
    public boolean allowsDeviceAutoRegister() {
        return allowDeviceAutoRegister == null || allowDeviceAutoRegister == 1;
    }

    public static TenantSipConfig of(TenantSipConfigCacheVO cache, String publicHost, Integer publicPort) {
        return TenantSipConfig.builder()
                .sipId(cache.getSipId())
                .domain(cache.getSipDomain())
                .password(cache.getSipPassword())
                .registerInterval(cache.getRegisterInterval())
                .ipWhitelist(cache.getIpWhitelist())
                .allowDeviceAutoRegister(cache.getAllowDeviceAutoRegister())
                .autoRegisterChannelLimit(cache.getAutoRegisterChannelLimit())
                .host(publicHost)
                .port(publicPort)
                .build();
    }
}
