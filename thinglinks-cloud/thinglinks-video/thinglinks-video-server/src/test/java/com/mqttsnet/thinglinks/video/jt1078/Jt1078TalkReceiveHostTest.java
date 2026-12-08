package com.mqttsnet.thinglinks.video.jt1078;

import com.mqttsnet.thinglinks.video.jt1078.config.Jt1078Config;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Description:
 * 对讲下行接收地址的取值。
 *
 * <p>这个地址是给<b>流媒体节点</b>用的，与下发给<b>终端</b>的 mediaIp 是两件事。
 * 取错了不会报错：节点照着回环地址发，音频进了它自己，用户只看到"对讲没声音"。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-11
 */
class Jt1078TalkReceiveHostTest {

    @Test
    @DisplayName("显式配置最优先，运维说了算")
    void explicitConfigurationWins() {
        assertEquals("10.0.0.9", config("10.0.0.9", "10.0.0.1").resolveTalkReceiveHost("10.0.0.2"));
    }

    @Test
    @DisplayName("没配就用 mediaIp——多数部署里终端与节点从同一个地址访问本服务")
    void fallsBackToTheMediaIpTerminalsAlreadyUse() {
        assertEquals("10.0.0.1", config(null, "10.0.0.1").resolveTalkReceiveHost("10.0.0.2"));
    }

    @ParameterizedTest(name = "mediaIp={0} 时改用 sip.public-host")
    @ValueSource(strings = {"127.0.0.1", "127.1.2.3", "localhost", "::1", "[::1]"})
    @DisplayName("mediaIp 是回环时改用 sip.public-host")
    void skipsALoopbackMediaIpInFavourOfThePublicHost(String loopback) {
        // 本机开发的典型形状：终端在 localhost 所以 mediaIp 是回环，
        // 而流媒体节点在容器里，对它而言回环指的是它自己
        assertEquals("10.168.171.116",
                config(null, loopback).resolveTalkReceiveHost("10.168.171.116"));
    }

    @Test
    @DisplayName("两个都是回环时照用回环:节点与本服务同机裸进程部署，这时回环是对的")
    void keepsLoopbackWhenThereIsNoOtherAddress() {
        assertEquals("127.0.0.1", config(null, "127.0.0.1").resolveTalkReceiveHost("127.0.0.1"));
    }

    @Test
    @DisplayName("显式配回环也照用:运维明确要这么填就按他说的来")
    void honoursAnExplicitLoopbackOverride() {
        assertEquals("127.0.0.1", config("127.0.0.1", "10.0.0.1").resolveTalkReceiveHost("10.0.0.2"));
    }

    @Test
    @DisplayName("全空时给 null，由调用方明确报错而不是发到一个猜的地址")
    void returnsNullWhenNothingIsConfigured() {
        assertNull(config(null, null).resolveTalkReceiveHost(null));
    }

    @Test
    @DisplayName("接收地址与下发给终端的 mediaIp 互不影响")
    void doesNotChangeTheAddressHandedToTerminals() {
        Jt1078Config config = config(null, "127.0.0.1");

        assertEquals("127.0.0.1", config.resolveMediaIp("10.168.171.116"), "终端那一路照旧");
        assertEquals("10.168.171.116", config.resolveTalkReceiveHost("10.168.171.116"));
    }

    private static Jt1078Config config(String talkReceiveHost, String mediaIp) {
        Jt1078Config config = new Jt1078Config();
        config.setTalkReceiveHost(talkReceiveHost);
        config.setMediaIp(mediaIp);
        return config;
    }
}
