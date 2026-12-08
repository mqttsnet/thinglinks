package com.mqttsnet.thinglinks.video.protocol;

import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.video.dto.media.stream.StreamInfo;
import com.mqttsnet.thinglinks.video.manager.stream.StreamInfoManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * JT1078 的下发是异步的：命令发出后要等网关把码流转推到流媒体，
 * 再由流就绪事件回填缓存。等待器给上层一个同步语义。
 * <p>
 * 这里钉住超时行为：等不到地址必须抛出带处置说明的业务异常，而不是返回空壳或者一直等下去。
 *
 * @author mqttsnet
 */
@ExtendWith(MockitoExtension.class)
class StreamReadyAwaiterTest {

    private static final String DEVICE = "13800138000";
    private static final String CHANNEL = "1";
    private static final String SESSION_TYPE = "play";

    @Test
    void returnsTheStreamAsSoonAsTheReadyEventHasFilledTheCache() {
        StreamInfoManager streamInfoManager = mock(StreamInfoManager.class);
        StreamInfo cached = new StreamInfo();
        when(streamInfoManager.get(DEVICE, CHANNEL, SESSION_TYPE)).thenReturn(Optional.of(cached));

        StreamInfo actual = new StreamReadyAwaiter(streamInfoManager)
                .await("JT1078", DEVICE, CHANNEL, SESSION_TYPE, 5_000L);

        assertSame(cached, actual);
    }

    @Test
    void failsWithAnActionableMessageWhenNothingEverPushes() {
        StreamInfoManager streamInfoManager = mock(StreamInfoManager.class);
        when(streamInfoManager.get(anyString(), anyString(), anyString())).thenReturn(Optional.empty());

        long startedAt = System.nanoTime();
        BizException error = assertThrows(BizException.class,
                () -> new StreamReadyAwaiter(streamInfoManager)
                        .await("JT1078", DEVICE, CHANNEL, SESSION_TYPE, 300L));
        long elapsedMillis = (System.nanoTime() - startedAt) / 1_000_000L;

        assertTrue(error.getMessage().contains("超时"), "异常文案要说清是等超时了: " + error.getMessage());
        assertTrue(error.getMessage().contains(DEVICE), "异常文案要带上设备标识便于定位");
        // 必须真的在超时后返回，而不是一直阻塞住调用线程
        assertTrue(elapsedMillis < 5_000L, "等待时间应受超时约束, elapsedMillis=" + elapsedMillis);
    }
}
