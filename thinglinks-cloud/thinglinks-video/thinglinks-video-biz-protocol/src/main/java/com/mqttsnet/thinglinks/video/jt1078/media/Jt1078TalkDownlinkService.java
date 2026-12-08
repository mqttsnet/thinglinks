package com.mqttsnet.thinglinks.video.jt1078.media;

import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.video.config.gb28181.SipConfig;
import com.mqttsnet.thinglinks.video.service.stream.VideoMediaServerConverter;
import com.mqttsnet.thinglinks.video.dto.gb28181.SendRtpInfo;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.jt1078.config.Jt1078Config;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeService;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeServiceFactory;
import io.netty.bootstrap.Bootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelOption;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.MultiThreadIoEventLoopGroup;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.channel.nio.NioIoHandler;
import io.netty.channel.socket.DatagramPacket;
import io.netty.channel.socket.nio.NioDatagramChannel;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.net.InetSocketAddress;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Description:
 * 对讲下行链路：让流媒体节点把坐席音频发到本服务，再按 1078 格式写回终端。
 *
 * <p>与国标对讲的根本区别在这里：国标是让节点直接把 RTP 发给设备，平台不碰媒体字节；
 * 1078 的终端只认 1078 封装、而且要走它上行用的<b>同一条 TCP 连接</b>，节点做不到，
 * 只能由平台居中转一道。
 *
 * <p>要求节点以「裸音频、不封 PS」发过来（{@code use_ps=0, only_audio=1, pt=8}），
 * 这样剥掉 RTP 头就是 G.711A，省掉一次 PS 解复用。
 *
 * <p><b>目前还没有调用方</b>，这是有意的：坐席推流要经 {@code on_publish} 鉴权，而 app=talk 的
 * 鉴权判据是「推流地址里的 sessionId + publishToken 能在 {@code AudioBroadcastManager} 里对上」。
 * 也就是说，接上它之前必须先决定 1078 对讲是复用国标那套会话模型，还是自建一套。
 * 复用是更好的选择（一套会话、一条鉴权路径、现成的恢复与清理），但 {@code BroadcastService}
 * 的起播流程绑死了国标前置（要求先有 PLAY 会话、INVITE/ACK 分期），需要先把协议中立的部分拆出来。
 * 在那之前不接线，免得造出一条「点了没反应」的假通路。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-10
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class Jt1078TalkDownlinkService {

    /** G.711A 在 RTP 里的静态负载类型。 */
    private static final int PAYLOAD_TYPE_PCMA = 8;

    private final Jt1078Config jt1078Config;

    private final SipConfig sipConfig;

    private final MediaNodeServiceFactory mediaNodeServiceFactory;

    /**
     * 平台给 ZLM 的回调地址前缀。这里<b>只用来判断接收地址配得对不对</b>，绝不当作发送目的地：
     * 它指向网关，多副本下是虚拟地址，而接收端口只在持有终端连接的那个副本上。
     */
    @Value("${media.hook-domain-prefix:}")
    private String hookDomainPrefix;

    private final EventLoopGroup group = new MultiThreadIoEventLoopGroup(1, NioIoHandler.newFactory());

    private final Map<String, ActiveDownlink> active = new ConcurrentHashMap<>();

    /**
     * 在<b>本副本</b>开一个接收端口，等着流媒体节点把坐席音频发过来。
     *
     * <p>必须由持有终端媒体连接的那个副本来开：下行音频只能写回终端上行用的那条 TCP，
     * 别的副本内存里没有这条连接。开好之后把地址记进会话，后面哪个副本处理推流回调都能用。
     *
     * @param session 终端的转推会话
     * @return 本副本监听的「地址:端口」
     */
    public ReceiveEndpoint openReceiver(Jt1078StreamSession session) {
        String key = session.key();
        ActiveDownlink existing = active.get(key);
        if (existing != null) {
            return new ReceiveEndpoint(existing.receiveHost(), existing.port());
        }
        String receiveHost = jt1078Config.resolveTalkReceiveHost(sipConfig.getPublicHost());
        if (!StringUtils.hasText(receiveHost)) {
            // 不配就没法告诉节点往哪发。默认成 127.0.0.1 更糟：容器里的节点会发给它自己
            throw BizException.wrap("JT1078 对讲下行没有可用的接收地址，"
                    + "请配置 thinglinks.video.jt1078.media-ip，"
                    + "或在节点与本服务不同网时另配 talk-receive-host");
        }
        Jt1078TalkDownlink downlink = new Jt1078TalkDownlink(session);
        Channel receiver = bindReceiver(downlink);
        int port = ((InetSocketAddress) receiver.localAddress()).getPort();
        active.put(key, new ActiveDownlink(receiver, downlink, receiveHost, port));
        log.info("[JT1078] 对讲下行接收端口已就绪: sim={}, ch={}, 接收={}:{}",
                session.getSimNumber(), session.getChannelNo(), receiveHost, port);
        return new ReceiveEndpoint(receiveHost, port);
    }

    /**
     * 让流媒体节点把坐席音频发到指定地址。
     *
     * <p><b>任意副本都能调</b>：这一步只是一次节点 API 调用，目的地址来自会话里记的
     * 接收端点，不依赖本副本持有终端连接。集群里处理推流回调的副本与持有终端连接的副本
     * 常常不是同一个，这个分工就是为此。
     *
     * @param mediaServer 坐席音频所在的流媒体节点
     * @param app         坐席推流的应用名
     * @param stream      坐席推流的流标识
     * @param host        接收地址
     * @param port        接收端口
     * @param ssrcSeed    用于生成 SSRC 的稳定种子（同一路对讲每次取值一致）
     */
    public void attachSource(VideoMediaServerResultDTO mediaServer, String app, String stream,
                             String host, int port, String ssrcSeed) {
        warnIfUnreachable(mediaServer, host);
        SendRtpInfo sendRtpInfo = buildSendRtpInfo(mediaServer, app, stream, host, port, ssrcSeed);
        MediaNodeService nodeService = mediaNodeServiceFactory.getServiceByType(mediaServer.getType());
        var result = nodeService.startSendRtp(
                VideoMediaServerConverter.toEntity(mediaServer), sendRtpInfo);
        if (result == null || !result.isSuccess()) {
            throw BizException.wrap("JT1078 对讲下行启动失败: "
                    + (result == null ? "节点无响应" : result.getMsg()));
        }
        log.info("[JT1078] 对讲下行已接上音源: app={}, stream={}, 目的地={}:{}", app, stream, host, port);
    }

    /**
     * 通知节点停止发送坐席音频。任意副本都能调。
     */
    public void detachSource(VideoMediaServerResultDTO mediaServer, String app, String stream,
                             String host, int port, String ssrcSeed) {
        try {
            MediaNodeService nodeService = mediaNodeServiceFactory.getServiceByType(mediaServer.getType());
            nodeService.stopSendRtp(VideoMediaServerConverter.toEntity(mediaServer),
                    buildSendRtpInfo(mediaServer, app, stream, host, port, ssrcSeed));
        } catch (RuntimeException failure) {
            log.warn("[JT1078] 通知节点停止对讲下行失败: app={}, stream={}, 原因={}",
                    app, stream, failure.getMessage());
        }
    }

    /**
     * 本副本监听的接收端点。
     *
     * @param host 地址
     * @param port 端口
     */
    public record ReceiveEndpoint(String host, int port) {
    }

    /**
     * 关掉本副本上这一路的接收端口。只有持有它的副本调得动，别的副本调是空操作。
     *
     * @param session 终端的转推会话
     */
    public void closeReceiver(Jt1078StreamSession session) {
        ActiveDownlink downlink = active.remove(session.key());
        if (downlink == null) {
            return;
        }
        downlink.receiver().close();
        log.info("[JT1078] 对讲下行接收端口已回收: sim={}, ch={}, 已转发={}, 丢弃={}",
                session.getSimNumber(), session.getChannelNo(),
                downlink.downlink().forwardedCount(), downlink.downlink().droppedCount());
    }

    /**
     * @param session 终端的转推会话
     * @return 该会话是否正在对讲
     */
    public boolean isActive(Jt1078StreamSession session) {
        return active.containsKey(session.key());
    }

    private Channel bindReceiver(Jt1078TalkDownlink downlink) {
        try {
            Bootstrap bootstrap = new Bootstrap()
                    .group(group)
                    .channel(NioDatagramChannel.class)
                    .option(ChannelOption.SO_BROADCAST, false)
                    .handler(new SimpleChannelInboundHandler<DatagramPacket>() {
                        @Override
                        protected void channelRead0(ChannelHandlerContext ctx, DatagramPacket msg) {
                            downlink.onRtp(msg);
                        }
                    });
            // 端口交给系统分配：对讲是短会话，固定端口只会在并发几路时互相撞
            return bootstrap.bind(0).sync().channel();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw BizException.wrap("JT1078 对讲下行接收端口绑定被中断");
        }
    }

    /**
     * 接收地址是回环、而节点明显不在本机时告警。
     *
     * <p>这个组合一定收不到音频：节点照着回环地址发，音频进了它自己。而链路上不会有任何错误——
     * 指令下发成功、节点应答成功，用户只看到「对讲没声音」。
     *
     * @param mediaServer 流媒体节点
     * @param host        本次下发给节点的接收地址
     */
    private void warnIfUnreachable(VideoMediaServerResultDTO mediaServer, String host) {
        if (!isLoopback(host)) {
            return;
        }
        // hookHost 是「这个节点访问本服务用的地址」，节点自己在用，比任何推断都可靠
        String evidence = unreachableEvidence(mediaServer);
        if (evidence == null) {
            return;
        }
        log.warn("[JT1078] 对讲下行的接收地址是回环，节点发出去到不了本服务，对讲将没有声音: "
                        + "接收={}, {}。请配置 thinglinks.video.jt1078.talk-receive-host "
                        + "为本服务在节点那张网上的地址",
                host, evidence);
    }

    /**
     * 找一条「本服务其实不在回环上」的证据。三个来源都是平台已有的事实，不做任何探测。
     *
     * @param mediaServer 流媒体节点
     * @return 证据描述；没有证据返回 null（此时平台无从判断，不打扰）
     */
    private String unreachableEvidence(VideoMediaServerResultDTO mediaServer) {
        // hookHost 存的是完整回调前缀，取里面的主机名——日志里要的是能直接填进配置的那个值
        String nodeHookHost = hostOrRaw(mediaServer.getHookHost());
        if (StringUtils.hasText(nodeHookHost) && !isLoopback(nodeHookHost)) {
            return "该节点回调本服务用的是 " + nodeHookHost;
        }
        if (StringUtils.hasText(mediaServer.getHost()) && !isLoopback(mediaServer.getHost())) {
            return "该节点在 " + mediaServer.getHost();
        }
        String globalHookHost = hostOrRaw(hookDomainPrefix);
        return StringUtils.hasText(globalHookHost) && !isLoopback(globalHookHost)
                ? "节点回调本服务用的是 " + globalHookHost : null;
    }

    /**
     * 取主机名。入参可能是完整 URL，也可能就是个裸地址——两种都要认。
     *
     * @param value URL 或裸地址
     * @return 主机名；取不出时返回原值
     */
    private static String hostOrRaw(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        String trimmed = value.trim();
        try {
            String host = new java.net.URI(trimmed).getHost();
            return StringUtils.hasText(host) ? host : trimmed;
        } catch (java.net.URISyntaxException notAUrl) {
            return trimmed;
        }
    }

    /** 是否回环地址。只看字面量，不做 DNS 解析——这在下发路径上，不能被解析拖住。 */
    private static boolean isLoopback(String host) {
        if (!StringUtils.hasText(host)) {
            return false;
        }
        String trimmed = host.trim();
        return "localhost".equalsIgnoreCase(trimmed)
                || "::1".equals(trimmed)
                || "[::1]".equals(trimmed)
                || trimmed.startsWith("127.");
    }

    private SendRtpInfo buildSendRtpInfo(VideoMediaServerResultDTO mediaServer,
                                         String app, String stream,
                                         String receiveHost, int receivePort, String ssrcSeed) {
        SendRtpInfo info = new SendRtpInfo();
        info.setApp(app);
        info.setStream(stream);
        info.setHost(receiveHost);
        info.setPort(receivePort);
        info.setTcp(false);
        info.setPt(PAYLOAD_TYPE_PCMA);
        // 关键的两项：不封 PS、只发音频。封了 PS 这边还得再解一层，
        // 带上视频则会把车载终端的下行带宽全占掉——对讲只需要声音。
        info.setUsePs(false);
        info.setOnlyAudio(true);
        // SSRC 由稳定种子推出：停止时要用同一个值去匹配，跨副本也必须算得出同一个
        info.setSsrc(String.valueOf(Math.abs(ssrcSeed.hashCode())));
        info.setMediaIdentification(mediaServer.getMediaIdentification());
        return info;
    }

    @PreDestroy
    public void shutdown() {
        active.values().forEach(downlink -> downlink.receiver().close());
        active.clear();
        group.shutdownGracefully();
    }

    private record ActiveDownlink(Channel receiver, Jt1078TalkDownlink downlink,
                                  String receiveHost, int port) {
    }
}
