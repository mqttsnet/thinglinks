package com.mqttsnet.thinglinks.video.manager.stream;

import com.mqttsnet.basic.cache.redis2.CacheResult;
import com.mqttsnet.basic.cache.repository.CachePlusOps;
import com.mqttsnet.thinglinks.common.cache.video.stream.SendRtpInfoCacheKeyBuilder;
import com.mqttsnet.thinglinks.video.dto.gb28181.SendRtpInfo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SendRtpInfoRedisStoreTest {

    @Test
    void corruptEntryIsIsolatedWhileValidDurableSessionRemainsRecoverable() {
        CachePlusOps cache = mock(CachePlusOps.class);
        SendRtpInfo valid = new SendRtpInfo();
        valid.setMediaIdentification("zlm-a");
        valid.setSsrc("0340100001");
        valid.setCallId("call-a");
        valid.setTargetId("platform-a");
        valid.setResourceLeaseId("lease-a");
        valid.setStatus(SendRtpInfoManager.SessionStatus.WAIT_ACK.code());
        valid.setAckDeadlineEpochMillis(1L);
        Map<Object, CacheResult<Object>> entries = new LinkedHashMap<>();
        entries.put("corrupt-field", new CacheResult<>("cache-key", "not-a-session"));
        entries.put(SendRtpInfoCacheKeyBuilder.tupleField("zlm-a", "0340100001"),
                new CacheResult<>("cache-key", valid));
        when(cache.hGetAll(any())).thenReturn(entries);

        var sessions = new SendRtpInfoManager.RedisStore(cache).getAll(91L);

        assertEquals(1, sessions.size());
        assertEquals("call-a", sessions.getFirst().getCallId());
        assertEquals("lease-a", sessions.getFirst().getResourceLeaseId());
    }
}
