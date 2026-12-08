package com.mqttsnet.thinglinks.video.config.gb28181;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * SIP 服务器全局配置（物理层与实例级参数）。
 * <p>
 * domain/id/password 属于租户身份，在 video_sip_config 表；
 * 监听网卡由 SipLayer 自动扫描；对外可达地址与端口是实例属性，
 * 由运维在编排里注入 {@link #publicHost} / {@link #publicPort}；
 * ptzSpeed/alarm 使用代码默认值。
 *
 * @author mqttsnet
 */
@Component
@ConfigurationProperties(prefix = "sip", ignoreInvalidFields = true)
@Order(0)
@Data
public class SipConfig {

    /**
     * SIP 监听端口（容器内，全局共享）。
     * <p>对外可达端口另见 {@link #publicPort}——做了宿主机端口映射时两者不同。
     */
    private Integer port = 5060;

    /**
     * 本实例的对外可达地址，写进 SIP 报文的 Via / Contact。
     * <p>由运维在编排里按实例注入（环境变量 {@code SIP_PUBLIC_HOST}）。留空则回落到
     * {@code SipLayer} 扫到的网卡地址——那只适合本地开发。
     * <p><b>生产必须显式配置。</b>不配会写成容器内网 IP：Via 带 rport 尚能让响应回来，
     * 但设备按 Contact 主动发的 BYE 会打不回来。
     */
    private String publicHost;

    /**
     * 本实例的对外可达端口，写进 SIP 报文的 Via / Contact。
     * <p>留空则与 {@link #port} 相同。做了宿主机端口映射时必须显式配置成映射后的端口
     * （例如宿主 15060 → 容器 5060 就填 15060），否则设备按 Contact 回连会打到错误端口。
     * <p>同一宿主上部署多个实例，就是靠不同的映射端口区分的。
     */
    private Integer publicPort;

    /** 对外地址，未配置时回落到扫描到的网卡地址。 */
    public String resolvePublicHost(String scannedHost) {
        return publicHost == null || publicHost.isBlank() ? scannedHost : publicHost.trim();
    }

    /** 对外端口，未配置时与监听端口相同。 */
    public Integer resolvePublicPort() {
        return publicPort == null || publicPort <= 0 ? port : publicPort;
    }

    /**
     * 默认注册有效期（秒），租户可在 video_sip_config.register_interval 中覆盖
     */
    private Integer registerTimeInterval = 60;

    /**
     * 命令发送等待回复的超时时间（毫秒）
     */
    private Long timeout = 5000L;
}
