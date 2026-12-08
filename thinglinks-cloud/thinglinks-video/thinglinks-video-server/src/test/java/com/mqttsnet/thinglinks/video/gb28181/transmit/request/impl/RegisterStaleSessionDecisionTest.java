package com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 设备注册时是否作废旧 INVITE 会话的判定。
 *
 * <p>这个判定两边都会出事，所以两个方向都要钉住：
 * <ul>
 *   <li>该清不清 —— 设备重启后平台留着死会话，占着 RTP 端口和 SSRC，
 *       下一次点播还会命中"通道已在播放中"直接返回旧流地址、不再发 INVITE，
 *       表现为设备重启后第一次点播必然转圈，要手动停一次才能播。</li>
 *   <li>不该清却清 —— 周期性注册刷新时把正在播放的流打断，
 *       表现为画面每隔一个注册周期黑一次。</li>
 * </ul>
 */
class RegisterStaleSessionDecisionTest {

    /** 设备此前离线：它重启或掉线过，自身已无对话状态，必须清。 */
    @Test
    void reconnectAfterOfflineClosesStaleSessions() {
        assertEquals("设备重新上线",
                RegisterRequestProcessor.staleSessionCloseReason(true, false));
    }

    /** 设备在线但换了地址（NAT 重建 / 网络切换）：旧会话发不到设备了，同样要清。 */
    @Test
    void addressChangeClosesStaleSessions() {
        assertEquals("设备地址变更",
                RegisterRequestProcessor.staleSessionCloseReason(false, true));
    }

    /**
     * 周期性注册刷新：设备一直在线、地址没变，会话仍然有效。
     * 这里返回非 null 就会打断正在播放的流。
     */
    @Test
    void periodicRefreshKeepsLiveSessions() {
        assertNull(RegisterRequestProcessor.staleSessionCloseReason(false, false),
                "周期性注册刷新不得清理会话，否则会打断正在播放的流");
    }

    /** 两个条件同时成立时以"重新上线"为准，原因更贴近实际。 */
    @Test
    void offlineTakesPrecedenceOverAddressChange() {
        assertEquals("设备重新上线",
                RegisterRequestProcessor.staleSessionCloseReason(true, true));
    }
}
