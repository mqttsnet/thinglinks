package com.mqttsnet.thinglinks.common.lock.video;

import com.mqttsnet.basic.model.cache.CacheKey;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 点播锁与录像去重锁必须带租户维度。
 *
 * <p>国标编号只在租户内唯一，录像文件名由设备编号与时间拼出，两者都会跨租户重名。
 */
@DisplayName("锁 key 的租户维度")
class VideoLockKeyBuilderTenantScopeTest {

    private static final String DEVICE = "34020000001110000001";
    private static final String CHANNEL = "34020000001320000002";
    private static final String FILE = "34020000001110000001-2026-09-01-10-00-00.mp4";

    @Test
    @DisplayName("相同设备通道在不同租户下得到不同的点播锁")
    void channelPlayLockIsolatesTenants() {
        CacheKey a = VideoLockKeyBuilder.forChannelPlay(11L, DEVICE, CHANNEL);
        CacheKey b = VideoLockKeyBuilder.forChannelPlay(22L, DEVICE, CHANNEL);

        assertNotEquals(a.getKey(), b.getKey(),
                "两个租户用相同国标编号不得互相阻塞点播");
        assertTrue(a.getKey().contains("11"), "key 必须含租户段");
        assertEquals(Duration.ofSeconds(25), a.getExpire(), "租期不应因本次改动变化");
    }

    @Test
    @DisplayName("同名录像文件在不同租户下得到不同的去重锁")
    void recordFileSaveLockIsolatesTenants() {
        CacheKey a = VideoLockKeyBuilder.forRecordFileSave(11L, FILE);
        CacheKey b = VideoLockKeyBuilder.forRecordFileSave(22L, FILE);

        assertNotEquals(a.getKey(), b.getKey(),
                "同名录像文件跨租户共享锁会让其中一条被当成重复直接跳过");
        assertEquals(Duration.ofSeconds(30), a.getExpire(), "租期不应因本次改动变化");
    }

    @Test
    @DisplayName("同租户内相同入参仍是同一把锁")
    void sameTenantSameInputYieldsSameKey() {
        assertEquals(VideoLockKeyBuilder.forChannelPlay(11L, DEVICE, CHANNEL).getKey(),
                VideoLockKeyBuilder.forChannelPlay(11L, DEVICE, CHANNEL).getKey());
        assertEquals(VideoLockKeyBuilder.forRecordFileSave(11L, FILE).getKey(),
                VideoLockKeyBuilder.forRecordFileSave(11L, FILE).getKey());
    }

    @Test
    @DisplayName("设备与通道的分界不因拼接产生歧义")
    void deviceAndChannelBoundaryIsUnambiguous() {
        assertNotEquals(
                VideoLockKeyBuilder.forChannelPlay(11L, "3402000000111", "0000001").getKey(),
                VideoLockKeyBuilder.forChannelPlay(11L, "34020000001", "110000001").getKey(),
                "长度前缀编码必须让不同切分产生不同 key");
    }

    @Test
    @DisplayName("租户为空或非正数时直接失败，不生成共享 key")
    void nonPositiveTenantFailsFast() {
        assertThrows(IllegalArgumentException.class,
                () -> VideoLockKeyBuilder.forChannelPlay(0L, DEVICE, CHANNEL));
        assertThrows(IllegalArgumentException.class,
                () -> VideoLockKeyBuilder.forRecordFileSave(-1L, FILE));
    }
}
