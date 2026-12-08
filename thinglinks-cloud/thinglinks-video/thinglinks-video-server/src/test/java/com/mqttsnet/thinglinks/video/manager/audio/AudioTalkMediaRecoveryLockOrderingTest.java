package com.mqttsnet.thinglinks.video.manager.audio;

import java.util.List;
import com.mqttsnet.thinglinks.video.service.stream.talk.TalkMediaStarterRegistry;
import com.mqttsnet.basic.cache.lock.DistributedLock;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.video.dto.gb28181.SendRtpInfo;
import com.mqttsnet.thinglinks.video.dto.gb28181.audio.AudioBroadcastSession;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.enumeration.media.MediaServerCapabilityEnum;
import com.mqttsnet.thinglinks.video.gb28181.service.talk.AudioTalkMediaRecoveryService;
import com.mqttsnet.thinglinks.video.manager.stream.OutboundRtpResourceLeaseCoordinator;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeService;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeServiceFactory;
import com.mqttsnet.thinglinks.video.media.common.MediaRestConfig;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Duration;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AudioTalkMediaRecoveryLockOrderingTest {

    private static final long TENANT = 41L;
    private static final long ORG = 4100L;

    @AfterEach
    void clearContext() {
        ContextUtil.remove();
    }

    @Test
    void mediaRestRunsOutsideSessionLockWhileOperationLockCoversExactManagerWrite() {
        AudioBroadcastManagerTest.InMemoryAudioStore store =
                new AudioBroadcastManagerTest.InMemoryAudioStore();
        AtomicBoolean operationHeld = new AtomicBoolean();
        AtomicBoolean sessionLockHeld = new AtomicBoolean();
        AtomicBoolean mediaObserved = new AtomicBoolean();
        DistributedLock locks = mock(DistributedLock.class);
        when(locks.tryLockAndRun(anyString(), anyLong(), anyLong(),
                any(TimeUnit.class), any(Runnable.class))).thenAnswer(invocation -> {
            assertFalse(sessionLockHeld.get(), "session lock must not nest itself");
            if (mediaObserved.get()) {
                assertTrue(operationHeld.get(),
                        "exact recovery write must remain inside operation lock");
            }
            sessionLockHeld.set(true);
            try {
                invocation.<Runnable>getArgument(4).run();
                return true;
            } finally {
                sessionLockHeld.set(false);
            }
        });
        when(locks.lock(anyString(), anyLong(), anyInt(), anyLong()))
                .thenAnswer(ignored -> operationHeld.compareAndSet(false, true));
        when(locks.releaseLock(anyString())).thenAnswer(ignored -> {
            operationHeld.set(false);
            return true;
        });
        AtomicLong attempts = new AtomicLong();
        AudioBroadcastManager manager = new AudioBroadcastManager(
                store, locks, store::currentTimeMillis,
                () -> "lock-order-attempt-" + attempts.incrementAndGet());
        AudioBroadcastSession candidate = AudioBroadcastManagerTest.durableSession(
                "lock-order", "lock-order-device", "lock-order-channel", 98001L);
        AudioBroadcastManager.ResourceBinding binding =
                AudioBroadcastManagerTest.resourceBinding(candidate, false);
        withTenant(() -> {
            assertTrue(manager.tryCreateRecoverableSession(
                    candidate, "lock-order-token").created());
            assertEquals(AudioBroadcastManager.ResourceBindStatus.BOUND,
                    manager.bindInviteResources(candidate.getSessionId(),
                            candidate.getDeviceIdentification(),
                            candidate.getChannelIdentification(), binding).status());
            assertFalse(manager.markDeviceReadyForDialog(candidate.getSessionId(),
                    binding.inviteCallId(), false).shouldStartRtp());
            assertTrue(manager.authorizeTalkPublish(candidate.getSessionId(),
                    "lock-order-token", candidate.getMediaIdentification(),
                    candidate.getApp(), candidate.getStream()).shouldStartRtp());
            return null;
        });
        store.advance(Duration.ofSeconds(61));
        AudioBroadcastManager.RecoveryTask due =
                manager.listDueForTenant(TENANT, 64).getFirst();

        VideoMediaServerService mediaServers = mock(VideoMediaServerService.class);
        MediaNodeServiceFactory mediaFactory = mock(MediaNodeServiceFactory.class);
        MediaNodeService mediaNode = mock(MediaNodeService.class);
        VideoMediaServerResultDTO media = VideoMediaServerResultDTO.builder()
                .id(1L).mediaIdentification(candidate.getMediaIdentification())
                .createdOrgId(ORG).onlineStatus(true).type("zlm")
                .host("192.0.2.30").httpPort(80)
                .sendRtpPortRange("30000-30100").build();
        when(mediaServers.getVideoMediaServerResultDTO(candidate.getMediaIdentification()))
                .thenReturn(media);
        when(mediaFactory.getServiceByType("zlm")).thenReturn(mediaNode);
        Set<MediaServerCapabilityEnum> capabilities = Set.of(
                MediaServerCapabilityEnum.RTP_SEND_TALK,
                MediaServerCapabilityEnum.RTP_SEND_ACTIVE,
                MediaServerCapabilityEnum.STOP_SEND_RTP,
                MediaServerCapabilityEnum.MEDIA_LIST);
        when(mediaNode.supports(any())).thenAnswer(
                invocation -> capabilities.contains(invocation.getArgument(0)));
        when(mediaNode.checkServerOnline(any())).thenReturn(true);
        when(mediaNode.inspectSendRtp(any(), any(SendRtpInfo.class))).thenAnswer(ignored -> {
            assertTrue(operationHeld.get());
            assertFalse(sessionLockHeld.get(),
                    "media REST must never run under Manager/session lock");
            mediaObserved.set(true);
            return MediaNodeService.OutboundSenderState.UNKNOWN;
        });
        OutboundRtpResourceLeaseCoordinator leases =
                mock(OutboundRtpResourceLeaseCoordinator.class);
        when(leases.ensureAttached(any(SendRtpInfo.class))).thenReturn(
                OutboundRtpResourceLeaseCoordinator.Outcome.APPLIED);
        lenient().when(leases.verifyAttached(any(SendRtpInfo.class))).thenReturn(
                OutboundRtpResourceLeaseCoordinator.Outcome.APPLIED);
        AudioTalkMediaRecoveryService recovery = new AudioTalkMediaRecoveryService(
                manager, mediaServers, mediaFactory, locks, new MediaRestConfig(), leases,
                new TalkMediaStarterRegistry(List.of()));

        AudioTalkMediaRecoveryService.RecoveryResult result =
                withTenant(() -> recovery.recover(due));

        assertEquals(AudioTalkMediaRecoveryService.RecoveryDisposition.PENDING,
                result.disposition());
        assertTrue(mediaObserved.get());
        assertFalse(operationHeld.get());
        assertFalse(sessionLockHeld.get());
    }

    private static <T> T withTenant(java.util.function.Supplier<T> action) {
        ContextUtil.setTenantId(TENANT);
        ContextUtil.setCurrentCompanyId(ORG);
        try {
            return action.get();
        } finally {
            ContextUtil.remove();
        }
    }
}
