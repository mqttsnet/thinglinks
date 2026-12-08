package com.mqttsnet.thinglinks.video.gb28181.session;

import com.mqttsnet.basic.cache.lock.DistributedLock;
import com.mqttsnet.thinglinks.video.config.UserSetting;
import com.mqttsnet.thinglinks.video.enumeration.stream.SsrcPrefixEnum;
import com.mqttsnet.thinglinks.video.gb28181.TenantSipConfigProvider;
import com.mqttsnet.thinglinks.video.gb28181.event.publisher.SsrcEventPublisher;
import com.mqttsnet.thinglinks.video.gb28181.event.publisher.StreamEventPublisher;
import com.mqttsnet.thinglinks.video.gb28181.event.source.RtpPortAllocatedEventSource;
import com.mqttsnet.thinglinks.video.gb28181.event.source.RtpPortReleasedEventSource;
import com.mqttsnet.thinglinks.video.gb28181.event.source.SsrcAllocatedEventSource;
import com.mqttsnet.thinglinks.video.gb28181.event.source.SsrcReleasedEventSource;
import com.mqttsnet.thinglinks.video.manager.ssrc.SsrcPoolManager;
import com.mqttsnet.thinglinks.video.manager.ssrc.SsrcTransactionManager;
import com.mqttsnet.thinglinks.video.manager.stream.RtpPortManager;
import com.mqttsnet.thinglinks.video.service.stream.SsrcPoolService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ResourcePoolEventIsolationTest {

    private static final String MEDIA_ID = "zlm-synthetic";
    private static final String DEVICE_ID = "34020000001110000001";
    private static final String CHANNEL_ID = "34020000001320000002";
    private static final String USED_BY = DEVICE_ID + ":" + CHANNEL_ID;
    private static final int RTP_PORT = 31000;
    private static final String SSRC = "0123400001";

    @Test
    void rtpAllocationNotificationFailureStillReturnsCredentialThatCanBeReleased() {
        RtpPortManager manager = mock(RtpPortManager.class);
        StreamEventPublisher publisher = mock(StreamEventPublisher.class);
        RtpPortService service = new RtpPortService(manager, publisher);
        when(manager.allocate(MEDIA_ID, USED_BY)).thenReturn(RTP_PORT);
        doThrow(new IllegalStateException("synthetic allocation event failure"))
                .when(publisher).publishRtpPortAllocatedEvent(any(RtpPortAllocatedEventSource.class));

        int allocated = assertDoesNotThrow(() -> service.allocatePort(MEDIA_ID, DEVICE_ID, CHANNEL_ID));
        assertEquals(RTP_PORT, allocated);
        assertDoesNotThrow(() -> service.releasePort(MEDIA_ID, allocated));

        verify(manager).allocate(MEDIA_ID, USED_BY);
        verify(manager).release(MEDIA_ID, RTP_PORT);
    }

    @Test
    void rtpReleaseNotificationFailureDoesNotEscapeAfterManagerRelease() {
        RtpPortManager manager = mock(RtpPortManager.class);
        StreamEventPublisher publisher = mock(StreamEventPublisher.class);
        RtpPortService service = new RtpPortService(manager, publisher);
        doThrow(new IllegalStateException("synthetic release event failure"))
                .when(publisher).publishRtpPortReleasedEvent(any(RtpPortReleasedEventSource.class));

        assertDoesNotThrow(() -> service.releasePort(MEDIA_ID, RTP_PORT));

        verify(manager).release(MEDIA_ID, RTP_PORT);
    }

    @Test
    void ssrcAllocationNotificationFailureStillReturnsCredentialThatCanBeReleased() {
        SsrcPoolManager manager = mock(SsrcPoolManager.class);
        SsrcEventPublisher publisher = mock(SsrcEventPublisher.class);
        SsrcPoolService service = ssrcPoolService(manager, publisher);
        when(manager.allocate(MEDIA_ID, SsrcPrefixEnum.PLAY.getPrefix(), USED_BY)).thenReturn(SSRC);
        doThrow(new IllegalStateException("synthetic allocation event failure"))
                .when(publisher).publishSsrcAllocatedEvent(any(SsrcAllocatedEventSource.class));

        String allocated = assertDoesNotThrow(
                () -> service.allocateSsrc(MEDIA_ID, SsrcPrefixEnum.PLAY, DEVICE_ID, CHANNEL_ID));
        assertEquals(SSRC, allocated);
        assertDoesNotThrow(() -> service.releaseSsrc(MEDIA_ID, allocated));

        verify(manager).allocate(MEDIA_ID, SsrcPrefixEnum.PLAY.getPrefix(), USED_BY);
        verify(manager).release(MEDIA_ID, SSRC);
    }

    @Test
    void ssrcReleaseNotificationFailureDoesNotEscapeAfterManagerRelease() {
        SsrcPoolManager manager = mock(SsrcPoolManager.class);
        SsrcEventPublisher publisher = mock(SsrcEventPublisher.class);
        SsrcPoolService service = ssrcPoolService(manager, publisher);
        doThrow(new IllegalStateException("synthetic release event failure"))
                .when(publisher).publishSsrcReleasedEvent(any(SsrcReleasedEventSource.class));

        assertDoesNotThrow(() -> service.releaseSsrc(MEDIA_ID, SSRC));

        verify(manager).release(MEDIA_ID, SSRC);
    }

    private SsrcPoolService ssrcPoolService(SsrcPoolManager manager, SsrcEventPublisher publisher) {
        return new SsrcPoolService(
                manager,
                mock(SsrcTransactionManager.class),
                mock(TenantSipConfigProvider.class),
                mock(UserSetting.class),
                publisher,
                mock(DistributedLock.class));
    }
}
