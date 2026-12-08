package com.mqttsnet.thinglinks.video.media;

import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 「节点是否真的离线」的统一判据。
 *
 * <p>核心要钉住的是：{@code onlineStatus} 抖一下不算离线——只要宽限窗口内还有存活证据
 * （hook 到达或探测成功都会刷 {@code lastAliveTime}），节点就仍然可用。
 * 这条判据同时被点播选节点和 JT1078 取流用，判错就是"能放的流放不出来"。
 *
 * @author mqttsnet
 */
class MediaServerOfflineJudgementTest {

    @Test
    void onlineStatusTrueIsAlwaysUsable() {
        assertFalse(node(true, null, 10).isOffline(),
                "状态在线就是可用，不需要再看存活时间");
    }

    @Test
    void recentAliveEvidenceOutweighsAnOfflineFlag() {
        // 生产上的真实形态：别的实例探测不通把它写成了离线，而我们的 hook 5 秒前刚到
        VideoMediaServerResultDTO flapping = node(false, LocalDateTime.now().minusSeconds(5), 10);

        assertFalse(flapping.isOffline(),
                "宽限窗口内有存活证据，不能当成离线——否则抖动的瞬间就拒播了");
    }

    @Test
    void staleAliveEvidenceMeansReallyOffline() {
        assertTrue(node(false, LocalDateTime.now().minusMinutes(10), 10).isOffline(),
                "两路信号都停了这么久，就是真的没了");
    }

    @Test
    void neverSeenAliveMeansOffline() {
        assertTrue(node(false, null, 10).isOffline(),
                "从来没有过存活证据的节点不能被当作可用");
    }

    @Test
    void graceWindowIsThreeHeartbeatsClampedToSaneBounds() {
        assertEquals(30, node(false, null, null).aliveGraceSeconds(), "缺省按 10 秒心跳算");
        assertEquals(30, node(false, null, 10).aliveGraceSeconds());
        // 心跳配得过小，窗口也不能短到失去意义
        assertEquals(30, node(false, null, 1).aliveGraceSeconds());
        assertEquals(30, node(false, null, 0).aliveGraceSeconds());
        assertEquals(60, node(false, null, 20).aliveGraceSeconds());
        // 心跳配得过大，节点死了也不该挂太久
        assertEquals(120, node(false, null, 40).aliveGraceSeconds());
        assertEquals(120, node(false, null, 600).aliveGraceSeconds());
    }

    @Test
    void graceWindowFollowsTheNodesOwnHeartbeatInterval() {
        // 20 秒心跳 → 窗口 60 秒：50 秒前的证据还算数，70 秒前的不算
        assertFalse(node(false, LocalDateTime.now().minusSeconds(50), 20).isOffline());
        assertTrue(node(false, LocalDateTime.now().minusSeconds(70), 20).isOffline());
    }

    private static VideoMediaServerResultDTO node(Boolean onlineStatus,
                                                  LocalDateTime lastAliveTime,
                                                  Integer hookAliveInterval) {
        return VideoMediaServerResultDTO.builder()
                .mediaIdentification("zlm-a@1")
                .onlineStatus(onlineStatus)
                .lastAliveTime(lastAliveTime)
                .hookAliveInterval(hookAliveInterval)
                .build();
    }
}
