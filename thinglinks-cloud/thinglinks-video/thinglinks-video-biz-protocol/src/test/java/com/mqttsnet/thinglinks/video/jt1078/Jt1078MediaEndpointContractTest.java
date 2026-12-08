package com.mqttsnet.thinglinks.video.jt1078;

import com.mqttsnet.thinglinks.video.jt1078.codec.Jt1078AvCommands;
import com.mqttsnet.thinglinks.video.jt1078.config.Jt1078Config;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 0x9101 下发的媒体入流地址。
 *
 * <p>这条钉的是一个<b>改错了不会报错、只是不出画面</b>的地方：
 * 0x9101 告诉终端「把码流推到哪」，而 JT1078 的码流是<b>平台自己收</b>的
 * （{@code Jt1078MediaServer} 监听 {@code media-port}，收到后自转 PS 再送 ZLM）——
 * <b>不是让终端直接推给 ZLM</b>。</p>
 *
 * <p>危险在于「改成 ZLM 端口」看起来非常合理：别的协议确实都是往 ZLM 推。
 * 真改了的话，终端会老老实实往 ZLM 的 RTP 口发 1078 裸流，
 * ZLM 不认这个封装、平台侧也收不到任何包，两边日志全绿，前端一直转圈。</p>
 *
 * @author mqttsnet
 */
class Jt1078MediaEndpointContractTest {

    @Test
    void liveRequestCarriesTheGivenMediaPortTwice() {
        // 0x9101 的体里 TCP 端口与 UDP 端口各占一个 WORD，两个都要是平台媒体口
        byte[] body = Jt1078AvCommands.liveRequest("192.0.2.30", 7612, 1, (byte) 0, (byte) 0);

        int ipLen = body[0] & 0xff;
        int at = 1 + ipLen;
        int tcpPort = ((body[at] & 0xff) << 8) | (body[at + 1] & 0xff);
        int udpPort = ((body[at + 2] & 0xff) << 8) | (body[at + 3] & 0xff);

        assertEquals(7612, tcpPort, "0x9101 的 TCP 端口必须是平台媒体口");
        assertEquals(7612, udpPort, "0x9101 的 UDP 端口必须是平台媒体口");
    }

    @Test
    void mediaIpFallsBackToSipPublicHostNotLoopback() {
        Jt1078Config config = new Jt1078Config();

        // 没单独配 media-ip 时用 SIP 的对外地址：两者都是「本实例对外可达地址」
        assertEquals("203.0.113.7", config.resolveMediaIp("203.0.113.7"));

        // 单独配了就以它为准
        config.setMediaIp("198.51.100.9");
        assertEquals("198.51.100.9", config.resolveMediaIp("203.0.113.7"));
    }

    @Test
    void mediaIpIsNullWhenNeitherConfigured() {
        // 返回 null 是为了让上层抛出「媒体入流地址未配置」而不是下发一个空地址：
        // 终端收到空地址不会报错，只是永远不推流。
        Jt1078Config config = new Jt1078Config();

        assertNull(config.resolveMediaIp(null));
        assertNull(config.resolveMediaIp("  "));
    }

    @Test
    void mediaPortHasNoDefaultSoMisconfigurationFailsLoudly() {
        // media-port 刻意不给默认值：给了默认值的话，配置漏填时会静默下发一个
        // 平台根本没监听的端口，表现同样是「不报错、不出画面」。
        Jt1078Config config = new Jt1078Config();

        assertNull(config.getMediaPort(), "media-port 不应有默认值");
        // 信令口有默认值是合理的：它是平台自己监听的固定口
        assertTrue(config.getSignalPort() != null && config.getSignalPort() > 0);
    }
}
