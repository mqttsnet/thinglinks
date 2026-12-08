package com.mqttsnet.thinglinks.video.jt1078;

import com.mqttsnet.thinglinks.video.jt1078.media.Jt1078RtpForwarder;
import com.mqttsnet.thinglinks.video.jt1078.media.Jt1078StreamSession;
import org.junit.jupiter.api.Test;

import java.net.DatagramPacket;
import java.net.DatagramSocket;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Description:
 * JT/T 1078 的 PS 流转推出口。
 *
 * <p>这条 UDP 通道是所有 1078 码流通往流媒体节点的唯一出口。Netty 的 {@code Bootstrap} 在 bind 前
 * 必须装 handler，否则通道建不起来且失败只落日志：终端推流正常、平台一帧也发不出去，
 * 最终超时报「设备未推流」，容易被误判为终端问题。所以这里用一个真实的本地 UDP 端口收一次，确认包真的发得出去。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-09
 */
class Jt1078RtpForwarderTest {

    @Test
    void forwardedPsDataActuallyLeavesTheProcess() throws Exception {
        try (DatagramSocket receiver = new DatagramSocket(0)) {
            receiver.setSoTimeout(5000);
            Jt1078RtpForwarder forwarder = new Jt1078RtpForwarder();
            Jt1078StreamSession session = new Jt1078StreamSession(
                    "13800138000", 1, "127.0.0.1", receiver.getLocalPort(), 0x1234, "0000004065", "play");
            try {
                forwarder.forward(session, new byte[]{0x00, 0x00, 0x01, (byte) 0xBA, 0x44}, 90_000L);

                DatagramPacket received = new DatagramPacket(new byte[2048], 2048);
                receiver.receive(received);
                assertTrue(received.getLength() > 0, "转推通道建起来了才会有包到达");
            } finally {
                forwarder.stop();
            }
        }
    }
}
