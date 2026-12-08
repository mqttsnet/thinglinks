package com.mqttsnet.thinglinks.video.jt1078.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Description:
 * JT/T 1078 模块配置属性。
 * 通过 {@code thinglinks.video.jt1078.*} 前缀进行配置。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-03-30
 */
@Data
@Component
@ConfigurationProperties(prefix = "thinglinks.video.jt1078")
public class Jt1078Config {




    /**
     * 内置 JT808 信令服务端的监听端口。
     * 终端的注册、鉴权、心跳与指令下发都走这个端口。
     */
    private Integer signalPort = 7611;

    /**
     * 读空闲超时（秒）。超过该时长未收到终端任何消息即断开连接。
     *
     * <p>取值要明显大于终端心跳间隔（标准默认 60 秒），
     * 否则会在两次心跳之间误杀正常连接。
     */
    private Integer readIdleSeconds = 180;

    /**
     * 信令服务端的 worker 线程数。0 表示交由 Netty 按 CPU 核数决定。
     */
    private Integer workerThreads = 0;

    /**
     * 媒体连接的读空闲超时（秒）。
     *
     * <p>取值远小于信令的读空闲：正常推流时数据是连续的，
     * 十几秒没有任何音视频包即可判定这条流已经死了。
     */
    private Integer mediaIdleSeconds = 30;

    /**
     * 是否使用 Mock 网关（开发测试用）
     */
    /**
     * 下发给终端的媒体入流IP。
     * 1078 的音视频流不由终端直连流媒体，而是推给网关的入流端口，再由网关转推流媒体。
     * 留空时回落到 sip.public-host，两者都空则实时预览与回放无法下发。
     */
    private String mediaIp;

    /**
     * 下发给终端的媒体入流端口。未配置则实时预览与回放无法下发。
     */
    private Integer mediaPort;


    /**
     * 下发实时预览/回放后，等待流就绪事件回填取流地址的超时时间（毫秒）。
     */
    private Long streamReadyTimeoutMillis = 15_000L;

    /**
     * 对讲下行：流媒体节点把坐席音频发到本服务的哪个地址，<b>正常部署不用配</b>。
     *
     * <p>留空按「{@code mediaIp} → {@code sip.public-host}，优先非回环」取值。只有终端与
     * 流媒体节点走不同的网、且本服务在节点那张网上的地址不在这两者之内时才需要显式指定。
     *
     * <p>不能拿 ZLM 的回调地址当默认值：那个指向网关，多副本下是负载均衡的虚拟地址，
     * 而对讲的接收端口只在持有终端连接的那个副本上。
     */
    private String talkReceiveHost;

    /**
     * 解析下发给终端的媒体入流IP。
     * <p>留空时回落到 {@code sip.public-host}——那本来就是「本实例对外可达地址」，
     * 运维在编排里已经必须配它，没道理为 JT1078 再配一个同样的值。
     *
     * @param sipPublicHost sip.public-host 的取值
     * @return 媒体入流IP，两者都为空时返回 null
     */
    /**
     * 解析对讲下行的接收地址。
     *
     * @param sipPublicHost sip.public-host 兜底值
     * @return 流媒体节点可达的本机地址；都没配返回 null
     */
    public String resolveTalkReceiveHost(String sipPublicHost) {
        if (talkReceiveHost != null && !talkReceiveHost.isBlank()) {
            return talkReceiveHost;
        }
        // 优先非回环：回环对「在容器里或另一台机器上的节点」而言指的是它自己，音频发出去
        // 再也回不到平台，而且一路不报错。mediaIp 是给终端用的，本机开发常被设成回环。
        String preferred = firstNonLoopback(talkReceiveHost, mediaIp, sipPublicHost);
        if (preferred != null) {
            return preferred;
        }
        // 全是回环：节点与本服务同机裸进程部署，这时回环才是对的。
        return resolveMediaIp(sipPublicHost);
    }

    /**
     * 取第一个非空且非回环的地址。
     *
     * @param candidates 候选地址，按优先级排列
     * @return 第一个可用地址；没有则为 null
     */
    private static String firstNonLoopback(String... candidates) {
        for (String candidate : candidates) {
            if (candidate == null || candidate.isBlank() || isLoopback(candidate)) {
                continue;
            }
            return candidate;
        }
        return null;
    }

    /**
     * 是否回环地址。只按字面量判断，不做 DNS 解析——解析要走网络，
     * 而这个方法在下发指令的路径上，不能因为 DNS 慢把起播拖住。
     *
     * @param host 地址
     * @return 是回环返回 true
     */
    private static boolean isLoopback(String host) {
        String trimmed = host.trim();
        return "localhost".equalsIgnoreCase(trimmed)
                || "::1".equals(trimmed)
                || "[::1]".equals(trimmed)
                || trimmed.startsWith("127.");
    }

    public String resolveMediaIp(String sipPublicHost) {
        if (mediaIp != null && !mediaIp.isBlank()) {
            return mediaIp;
        }
        return (sipPublicHost == null || sipPublicHost.isBlank()) ? null : sipPublicHost;
    }
}
