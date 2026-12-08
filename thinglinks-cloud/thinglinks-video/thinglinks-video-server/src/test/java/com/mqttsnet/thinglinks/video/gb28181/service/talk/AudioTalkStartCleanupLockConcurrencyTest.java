package com.mqttsnet.thinglinks.video.gb28181.service.talk;

import java.util.List;
import com.mqttsnet.thinglinks.video.service.stream.talk.TalkMediaStarterRegistry;
import com.mqttsnet.basic.cache.lock.DistributedLock;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.video.dto.gb28181.SendRtpInfo;
import com.mqttsnet.thinglinks.video.dto.gb28181.audio.AudioBroadcastSession;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.enumeration.gb28181.AudioBroadcastCatchStatusEnum;
import com.mqttsnet.thinglinks.video.enumeration.media.MediaServerCapabilityEnum;
import com.mqttsnet.thinglinks.video.gb28181.cmd.SipMessageBuilder;
import com.mqttsnet.thinglinks.video.service.stream.SsrcPoolService;
import com.mqttsnet.thinglinks.video.gb28181.transmit.SIPSender;
import com.mqttsnet.thinglinks.video.manager.audio.AudioBroadcastManager;
import com.mqttsnet.thinglinks.video.manager.stream.OutboundRtpResourceLeaseCoordinator;
import com.mqttsnet.thinglinks.video.manager.stream.SendRtpPortManager;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeService;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeServiceFactory;
import com.mqttsnet.thinglinks.video.media.common.MediaRestConfig;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AudioTalkStartCleanupLockConcurrencyTest {

    private static final long TENANT = 71L;
    private static final long ORG = 72L;
    private static final String SESSION = "shared-lock-session";
    private static final String ATTEMPT = "shared-lock-attempt";
    private static final String CALL_ID = "shared-lock-call";

    @AfterEach
    void clearContext() {
        ContextUtil.remove();
    }

    @Test
    void startLeaseBlocksActualCleanupPastOldOneHundredTwentySecondBoundary() throws Exception {
        AtomicLong virtualNow = new AtomicLong();
        AtomicReference<Thread> lockOwner = new AtomicReference<>();
        AtomicLong expiresAt = new AtomicLong();
        DistributedLock sharedLock = mock(DistributedLock.class);
        when(sharedLock.lock(anyString(), anyLong(), anyInt(), anyLong())).thenAnswer(call -> {
            synchronized (lockOwner) {
                if (lockOwner.get() != null && virtualNow.get() < expiresAt.get()) return false;
                lockOwner.set(Thread.currentThread());
                expiresAt.set(virtualNow.get() + call.<Long>getArgument(1));
                return true;
            }
        });
        when(sharedLock.releaseLock(anyString())).thenAnswer(call -> {
            synchronized (lockOwner) {
                if (lockOwner.get() == Thread.currentThread()) lockOwner.set(null);
                return true;
            }
        });

        AudioBroadcastManager broadcasts = mock(AudioBroadcastManager.class);
        AudioBroadcastSession starting = startingSession();
        when(broadcasts.inspectRtpStartOwner(SESSION, ATTEMPT)).thenReturn(
                new AudioBroadcastManager.RtpStartOwnerLookup(
                        AudioBroadcastManager.RtpStartOwnerLookupStatus.ELIGIBLE, starting));
        AudioBroadcastSession terminal = startingSession();
        terminal.setLifecycleStage(AudioBroadcastSession.STAGE_TERMINAL);
        terminal.setResourceStage(AudioBroadcastSession.RESOURCE_STAGE_STOPPING);
        terminal.setStatus(AudioBroadcastCatchStatusEnum.Failed);
        when(broadcasts.lookupCleanupSession(SESSION, CALL_ID)).thenReturn(
                new AudioBroadcastManager.CleanupSessionLookup(
                        AudioBroadcastManager.CleanupSessionLookupStatus.FOUND, terminal));

        VideoMediaServerService startMediaServers = mock(VideoMediaServerService.class);
        MediaNodeServiceFactory startFactory = mock(MediaNodeServiceFactory.class);
        MediaNodeService startNode = mock(MediaNodeService.class);
        when(startMediaServers.getVideoMediaServerResultDTO("media-1"))
                .thenReturn(mediaServer());
        when(startFactory.getServiceByType("zlm")).thenReturn(startNode);
        Set<MediaServerCapabilityEnum> capabilities = Set.of(
                MediaServerCapabilityEnum.RTP_SEND_TALK,
                MediaServerCapabilityEnum.RTP_SEND_ACTIVE,
                MediaServerCapabilityEnum.STOP_SEND_RTP,
                MediaServerCapabilityEnum.MEDIA_LIST);
        when(startNode.supports(any())).thenAnswer(call -> capabilities.contains(call.getArgument(0)));
        when(startNode.checkServerOnline(any())).thenReturn(true);
        CountDownLatch startInsideCriticalSection = new CountDownLatch(1);
        CountDownLatch releaseStart = new CountDownLatch(1);
        when(startNode.inspectSendRtp(any(), any(SendRtpInfo.class))).thenAnswer(call -> {
            startInsideCriticalSection.countDown();
            assertTrue(releaseStart.await(3, TimeUnit.SECONDS));
            return MediaNodeService.OutboundSenderState.UNKNOWN;
        });
        AudioTalkRtpService startService = new AudioTalkRtpService(broadcasts,
                startMediaServers, startFactory, mock(AudioTalkCleanupDispatcher.class), sharedLock,
                new MediaRestConfig(), attachedLeases(),
                new TalkMediaStarterRegistry(java.util.List.of()),
                5, 100L, millis -> { }, Clock.systemUTC());

        VideoMediaServerService cleanupMediaServers = mock(VideoMediaServerService.class);
        MediaNodeServiceFactory cleanupFactory = mock(MediaNodeServiceFactory.class);
        SendRtpPortManager ports = mock(SendRtpPortManager.class);
        SsrcPoolService ssrcPool = mock(SsrcPoolService.class);
        AudioTalkCleanupService cleanupService = new AudioTalkCleanupService(broadcasts,
                cleanupMediaServers, cleanupFactory,
                new AudioTalkSenderProbe(cleanupMediaServers, cleanupFactory), ports, ssrcPool,
                new SipMessageBuilder(null), mock(SIPSender.class), sharedLock,
                new MediaRestConfig());

        AtomicReference<AudioTalkRtpService.StartOutcome> startOutcome = new AtomicReference<>();
        Thread startThread = new Thread(() -> {
            ContextUtil.setTenantId(TENANT);
            ContextUtil.setCurrentCompanyId(ORG);
            try {
                startOutcome.set(startService.start(SESSION, ATTEMPT));
            } finally {
                ContextUtil.remove();
            }
        }, "direct-start-lock-owner");
        startThread.start();
        assertTrue(startInsideCriticalSection.await(3, TimeUnit.SECONDS));
        virtualNow.set(120_001L);
        ContextUtil.setTenantId(TENANT);
        ContextUtil.setCurrentCompanyId(ORG);

        AudioTalkCleanupService.CleanupOutcome cleanupOutcome = cleanupService.cleanup(
                new AudioTalkCleanupService.CleanupCommand(SESSION, CALL_ID, false, false));

        assertEquals(AudioTalkCleanupService.CleanupOutcome.PENDING, cleanupOutcome);
        verifyNoInteractions(cleanupMediaServers, cleanupFactory, ports, ssrcPool);
        releaseStart.countDown();
        startThread.join(3_000L);
        assertEquals(AudioTalkRtpService.StartOutcome.PENDING, startOutcome.get());
    }

    @Test
    void recoveryLeaseBlocksActualCleanupPastOldOneHundredTwentySecondBoundary()
            throws Exception {
        AtomicLong virtualNow = new AtomicLong();
        AtomicReference<Thread> lockOwner = new AtomicReference<>();
        AtomicLong expiresAt = new AtomicLong();
        DistributedLock sharedLock = mock(DistributedLock.class);
        when(sharedLock.lock(anyString(), anyLong(), anyInt(), anyLong())).thenAnswer(call -> {
            synchronized (lockOwner) {
                if (lockOwner.get() != null && virtualNow.get() < expiresAt.get()) return false;
                lockOwner.set(Thread.currentThread());
                expiresAt.set(virtualNow.get() + call.<Long>getArgument(1));
                return true;
            }
        });
        when(sharedLock.releaseLock(anyString())).thenAnswer(call -> {
            synchronized (lockOwner) {
                if (lockOwner.get() == Thread.currentThread()) lockOwner.set(null);
                return true;
            }
        });

        AudioBroadcastManager broadcasts = mock(AudioBroadcastManager.class);
        AudioBroadcastSession starting = startingSession();
        starting.setNextActionEpochMillis(1L);
        AudioBroadcastManager.RecoveryTask task =
                new AudioBroadcastManager.RecoveryTask(TENANT, starting, 1L);
        when(broadcasts.inspectRecoveryOwner(task)).thenReturn(
                new AudioBroadcastManager.RecoveryOwnerLookup(
                        AudioBroadcastManager.RecoveryOwnerStatus.CURRENT, starting));
        when(broadcasts.rescheduleMediaRecovery(task)).thenReturn(
                new AudioBroadcastManager.RecoveryActionResult(
                        AudioBroadcastManager.RecoveryActionStatus.PENDING, task, null));
        AudioBroadcastSession terminal = startingSession();
        terminal.setLifecycleStage(AudioBroadcastSession.STAGE_TERMINAL);
        terminal.setResourceStage(AudioBroadcastSession.RESOURCE_STAGE_STOPPING);
        terminal.setStatus(AudioBroadcastCatchStatusEnum.Failed);
        when(broadcasts.lookupCleanupSession(SESSION, CALL_ID)).thenReturn(
                new AudioBroadcastManager.CleanupSessionLookup(
                        AudioBroadcastManager.CleanupSessionLookupStatus.FOUND, terminal));

        VideoMediaServerService recoveryMediaServers = mock(VideoMediaServerService.class);
        MediaNodeServiceFactory recoveryFactory = mock(MediaNodeServiceFactory.class);
        MediaNodeService recoveryNode = mock(MediaNodeService.class);
        when(recoveryMediaServers.getVideoMediaServerResultDTO("media-1"))
                .thenReturn(mediaServer());
        when(recoveryFactory.getServiceByType("zlm")).thenReturn(recoveryNode);
        Set<MediaServerCapabilityEnum> capabilities = Set.of(
                MediaServerCapabilityEnum.RTP_SEND_TALK,
                MediaServerCapabilityEnum.RTP_SEND_ACTIVE,
                MediaServerCapabilityEnum.STOP_SEND_RTP,
                MediaServerCapabilityEnum.MEDIA_LIST);
        when(recoveryNode.supports(any())).thenAnswer(
                call -> capabilities.contains(call.getArgument(0)));
        when(recoveryNode.checkServerOnline(any())).thenReturn(true);
        CountDownLatch recoveryInsideCriticalSection = new CountDownLatch(1);
        CountDownLatch releaseRecovery = new CountDownLatch(1);
        when(recoveryNode.inspectSendRtp(any(), any(SendRtpInfo.class))).thenAnswer(call -> {
            recoveryInsideCriticalSection.countDown();
            assertTrue(releaseRecovery.await(3, TimeUnit.SECONDS));
            return MediaNodeService.OutboundSenderState.UNKNOWN;
        });
        AudioTalkMediaRecoveryService recoveryService =
                new AudioTalkMediaRecoveryService(broadcasts, recoveryMediaServers,
                        recoveryFactory, sharedLock, new MediaRestConfig(), attachedLeases(),
                        new TalkMediaStarterRegistry(List.of()));

        VideoMediaServerService cleanupMediaServers = mock(VideoMediaServerService.class);
        MediaNodeServiceFactory cleanupFactory = mock(MediaNodeServiceFactory.class);
        SendRtpPortManager ports = mock(SendRtpPortManager.class);
        SsrcPoolService ssrcPool = mock(SsrcPoolService.class);
        AudioTalkCleanupService cleanupService = new AudioTalkCleanupService(broadcasts,
                cleanupMediaServers, cleanupFactory,
                new AudioTalkSenderProbe(cleanupMediaServers, cleanupFactory), ports, ssrcPool,
                new SipMessageBuilder(null), mock(SIPSender.class), sharedLock,
                new MediaRestConfig());

        AtomicReference<AudioTalkMediaRecoveryService.RecoveryResult> recoveryResult =
                new AtomicReference<>();
        Thread recoveryThread = new Thread(() -> {
            ContextUtil.setTenantId(TENANT);
            ContextUtil.setCurrentCompanyId(ORG);
            try {
                recoveryResult.set(recoveryService.recover(task));
            } finally {
                ContextUtil.remove();
            }
        }, "media-recovery-lock-owner");
        recoveryThread.start();
        assertTrue(recoveryInsideCriticalSection.await(3, TimeUnit.SECONDS));
        virtualNow.set(120_001L);
        ContextUtil.setTenantId(TENANT);
        ContextUtil.setCurrentCompanyId(ORG);

        AudioTalkCleanupService.CleanupOutcome cleanupOutcome = cleanupService.cleanup(
                new AudioTalkCleanupService.CleanupCommand(SESSION, CALL_ID, false, false));

        assertEquals(AudioTalkCleanupService.CleanupOutcome.PENDING, cleanupOutcome);
        verifyNoInteractions(cleanupMediaServers, cleanupFactory, ports, ssrcPool);
        releaseRecovery.countDown();
        recoveryThread.join(3_000L);
        assertEquals(AudioTalkMediaRecoveryService.RecoveryDisposition.PENDING,
                recoveryResult.get().disposition());
    }

    private static OutboundRtpResourceLeaseCoordinator attachedLeases() {
        OutboundRtpResourceLeaseCoordinator leases =
                mock(OutboundRtpResourceLeaseCoordinator.class);
        when(leases.ensureAttached(any(SendRtpInfo.class))).thenReturn(
                OutboundRtpResourceLeaseCoordinator.Outcome.APPLIED);
        lenient().when(leases.verifyAttached(any(SendRtpInfo.class))).thenReturn(
                OutboundRtpResourceLeaseCoordinator.Outcome.APPLIED);
        return leases;
    }

    private static AudioBroadcastSession startingSession() {
        return AudioBroadcastSession.builder()
                .tenantId(TENANT).createdOrgId(ORG).sessionId(SESSION).startAttemptId(ATTEMPT)
                .lifecycleStage(AudioBroadcastSession.STAGE_STARTING)
                .resourceStage(AudioBroadcastSession.RESOURCE_STAGE_STARTING)
                .status(AudioBroadcastCatchStatusEnum.Starting)
                .publishReady(true).deviceReady(true).rtpStarted(true)
                .mediaIdentification("media-1").app("talk").stream("talk-stream")
                .ssrc("0340200001").inviteCallId(CALL_ID)
                .localRtpHost("192.0.2.30").localRtpPort(30020)
                .remoteRtpHost("198.51.100.20").remoteRtpPort(35000)
                .payloadType(8).onlyAudio(true).deviceIdentification("device-1")
                .channelIdentification("channel-1").originalInviteCseq(1L).remoteDialogCseq(1L)
                .build();
    }

    private static VideoMediaServerResultDTO mediaServer() {
        VideoMediaServerResultDTO media = new VideoMediaServerResultDTO();
        media.setMediaIdentification("media-1");
        media.setCreatedOrgId(ORG);
        media.setOnlineStatus(true);
        media.setType("zlm");
        media.setHost("192.0.2.30");
        media.setHttpPort(80);
        return media;
    }
}
