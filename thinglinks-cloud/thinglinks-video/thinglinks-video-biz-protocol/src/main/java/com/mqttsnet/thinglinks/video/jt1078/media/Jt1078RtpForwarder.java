package com.mqttsnet.thinglinks.video.jt1078.media;

import io.netty.bootstrap.Bootstrap;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelOption;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.channel.MultiThreadIoEventLoopGroup;
import io.netty.channel.nio.NioIoHandler;
import io.netty.channel.socket.DatagramPacket;
import io.netty.channel.socket.nio.NioDatagramChannel;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.net.InetSocketAddress;
import java.util.List;

/**
 * Description:
 * 把封装好的 PS 流经 RTP over UDP 转推给流媒体服务。
 *
 * <p>只用一个共享的发送通道：UDP 无连接，目的地址逐包指定即可，
 * 不需要为每条流各开一个 socket。为每条流开 socket 在数百路并发时会耗尽文件描述符。
 *
 * <p>发送失败只记日志不重试：媒体流的实时性高于完整性，
 * 重传一个迟到的包对观看没有帮助，反而会打乱接收端的序列。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-07
 */
@Slf4j
@Component
public class Jt1078RtpForwarder {

    private final EventLoopGroup group =
            new MultiThreadIoEventLoopGroup(1, NioIoHandler.newFactory());

    private volatile Channel channel;

    /**
     * 转推一帧。
     *
     * @param session 转推会话
     * @param ps      PS 数据
     * @param rtpTimestamp RTP 时间戳，单位 90kHz
     */
    public void forward(Jt1078StreamSession session, byte[] ps, long rtpTimestamp) {
        Channel sender = ensureChannel();
        if (sender == null) {
            return;
        }
        int count = RtpPacketizer.packetCount(ps.length);
        int startSequence = session.advanceSequence(count);
        List<byte[]> packets = RtpPacketizer.packetize(
                ps, session.getSsrc(), startSequence, rtpTimestamp);
        InetSocketAddress target =
                new InetSocketAddress(session.getMediaHost(), session.getMediaPort());
        for (byte[] packet : packets) {
            sender.write(new DatagramPacket(Unpooled.wrappedBuffer(packet), target));
        }
        sender.flush();
    }

    /**
     * 惰性建立发送通道。
     *
     * @return 通道，建立失败返回 null
     */
    private Channel ensureChannel() {
        Channel current = channel;
        if (current != null && current.isActive()) {
            return current;
        }
        synchronized (this) {
            if (channel != null && channel.isActive()) {
                return channel;
            }
            try {
                Bootstrap bootstrap = new Bootstrap()
                        .group(group)
                        .channel(NioDatagramChannel.class)
                        .option(ChannelOption.SO_BROADCAST, false)
                        // Netty 要求 bind 之前必须装 handler，只发不收也不例外，
                        // 否则 validate 直接抛 IllegalStateException("handler not set")。
                        // 这条通道是所有 1078 转推的唯一出口，建不起来的表现是终端推流一切正常、
                        // 平台却一帧也发不出去，最后超时报「设备未推流」——错怪到终端头上。
                        .handler(new SimpleChannelInboundHandler<DatagramPacket>() {
                            @Override
                            protected void channelRead0(ChannelHandlerContext ctx, DatagramPacket msg) {
                                // 只发不收：流媒体节点不会往这个端口回包，偶发的串扰报文直接丢弃。
                                // 用 SimpleChannelInboundHandler 是图它自动释放——这条通道与进程同寿，
                                // 漏一个 ByteBuf 就是一处会持续增长的泄漏。
                            }
                        });
                channel = bootstrap.bind(0).sync().channel();
                log.info("[JT1078] RTP 转推通道已建立: local={}", channel.localAddress());
                return channel;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                log.error("[JT1078] 建立 RTP 转推通道被中断", e);
                return null;
            } catch (Exception e) {
                log.error("[JT1078] 建立 RTP 转推通道失败", e);
                return null;
            }
        }
    }

    /**
     * 关闭转推通道。
     */
    @PreDestroy
    public void stop() {
        if (channel != null) {
            channel.close();
            channel = null;
        }
        group.shutdownGracefully();
        log.info("[JT1078] RTP 转推通道已关闭");
    }
}
