package com.mqttsnet.thinglinks.video.manager.audio;

import com.mqttsnet.basic.cache.lock.DistributedLock;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.video.dto.gb28181.SendRtpInfo;
import com.mqttsnet.thinglinks.video.dto.gb28181.audio.AudioBroadcastSession;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.entity.media.VideoMediaServer;
import com.mqttsnet.thinglinks.video.enumeration.media.MediaServerCapabilityEnum;
import com.mqttsnet.thinglinks.video.gb28181.cmd.SipMessageBuilder;
import com.mqttsnet.thinglinks.video.gb28181.service.talk.AudioTalkCleanupService;
import com.mqttsnet.thinglinks.video.service.stream.SsrcPoolService;
import com.mqttsnet.thinglinks.video.gb28181.transmit.SIPSender;
import com.mqttsnet.thinglinks.video.manager.stream.SendRtpPortManager;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeService;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeServiceFactory;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AudioTalkCleanupPersistentSagaTest {

    private static final long TENANT = 41L;
    private static final long ORG = 4100L;
    private static final String SESSION = "cleanup-persistent-saga";
    private static final String MEDIA = "media-main@41";

    private AudioBroadcastManagerTest.InMemoryAudioStore store;
    private AudioBroadcastManager manager;
    private AudioBroadcastManager.ResourceBinding binding;
    private MediaNodeService mediaNode;
    private SendRtpPortManager sendPorts;
    private SsrcPoolService ssrcPool;
    private AudioTalkCleanupService cleanup;

    @BeforeEach
    void setUp() {
        ContextUtil.setTenantId(TENANT);
        ContextUtil.setCurrentCompanyId(ORG);
        store = new AudioBroadcastManagerTest.InMemoryAudioStore();
        manager = AudioBroadcastManagerTest.manager(store);
        AudioBroadcastSession candidate = AudioBroadcastManagerTest.durableSession(
                SESSION, "34020000001370000001", "34020000001370000002", 991L);
        binding = AudioBroadcastManagerTest.resourceBinding(candidate, false);

        assertTrue(manager.tryCreateRecoverableSession(candidate, "cleanup-token").created());
        assertEquals(AudioBroadcastManager.ResourceBindStatus.BOUND,
                manager.bindInviteResources(candidate.getSessionId(),
                        candidate.getDeviceIdentification(), candidate.getChannelIdentification(),
                        binding).status());

        VideoMediaServerService mediaServers = mock(VideoMediaServerService.class);
        MediaNodeServiceFactory mediaFactory = mock(MediaNodeServiceFactory.class);
        mediaNode = mock(MediaNodeService.class);
        sendPorts = mock(SendRtpPortManager.class);
        ssrcPool = mock(SsrcPoolService.class);
        DistributedLock cleanupLock = mock(DistributedLock.class);
        lenient().when(cleanupLock.lock(anyString(), anyLong(), anyInt(), anyLong())).thenReturn(true);
        lenient().when(cleanupLock.releaseLock(anyString())).thenReturn(true);
        lenient().when(mediaServers.getVideoMediaServerResultDTO(MEDIA)).thenReturn(mediaServer());
        lenient().when(mediaFactory.getService(any(VideoMediaServer.class))).thenReturn(mediaNode);
        lenient().when(mediaNode.checkServerOnline(any(VideoMediaServer.class))).thenReturn(true);
        lenient().when(mediaNode.supports(MediaServerCapabilityEnum.STOP_SEND_RTP)).thenReturn(true);
        lenient().when(mediaNode.supports(MediaServerCapabilityEnum.MEDIA_LIST)).thenReturn(true);
        lenient().when(sendPorts.release(eq(MEDIA), eq(30000), any(SendRtpInfo.class))).thenReturn(true);
        lenient().when(sendPorts.commitRelease(eq(MEDIA), eq(30000), any(SendRtpInfo.class))).thenReturn(true);
        lenient().when(ssrcPool.releaseOutboundSsrc(MEDIA, binding.ssrc(), SESSION, binding.inviteCallId()))
                .thenReturn(true);
        lenient().when(ssrcPool.commitOutboundSsrcRelease(MEDIA, binding.ssrc(), SESSION, binding.inviteCallId()))
                .thenReturn(true);
        cleanup = new AudioTalkCleanupService(manager, mediaServers, mediaFactory,
                new com.mqttsnet.thinglinks.video.gb28181.service.talk.AudioTalkSenderProbe(
                        mediaServers, mediaFactory), sendPorts,
                ssrcPool, new SipMessageBuilder(null), mock(SIPSender.class), cleanupLock,
                new com.mqttsnet.thinglinks.video.media.common.MediaRestConfig());
    }

    @AfterEach
    void clearContext() {
        ContextUtil.remove();
    }

    @Test
    void persistentRecoveryFinishesCleanupAfterTerminalProjectionExpires() {
        assertFalse(manager.markDeviceReadyForDialog(
                SESSION, binding.inviteCallId(), false).shouldStartRtp());
        AudioBroadcastManager.TalkPublishAuthorization authorization = manager.authorizeTalkPublish(
                SESSION, "cleanup-token", MEDIA, "talk",
                "34020000001370000001_34020000001370000002");
        assertTrue(authorization.authorized());
        assertTrue(authorization.shouldStartRtp());
        assertTrue(manager.markFailed(SESSION, "failed", "sender uncertain"));
        long originalDue = manager.getRecovery(TENANT, SESSION).getNextActionEpochMillis();
        when(mediaNode.stopSendRtp(any(VideoMediaServer.class), any(SendRtpInfo.class)))
                .thenReturn(false);
        when(mediaNode.inspectSendRtp(any(VideoMediaServer.class), any(SendRtpInfo.class)))
                .thenReturn(MediaNodeService.OutboundSenderState.UNKNOWN,
                        MediaNodeService.OutboundSenderState.ABSENT);

        assertEquals(AudioTalkCleanupService.CleanupOutcome.PENDING,
                cleanup.cleanup(command()));
        store.advance(Duration.ofSeconds(61));
        assertNull(manager.getSession(SESSION));

        assertEquals(AudioTalkCleanupService.CleanupOutcome.COMPLETE,
                cleanup.cleanup(command()));

        assertNull(manager.getSession(SESSION));
        AudioBroadcastSession released = manager.getRecovery(TENANT, SESSION);
        assertEquals(AudioBroadcastSession.RESOURCE_STAGE_RELEASED,
                released.getResourceStage());
        assertTrue(released.isStopCompleted());
        assertTrue(released.isPortReleasePrepared());
        assertTrue(released.isSsrcReleasePrepared());
        assertEquals(originalDue, released.getNextActionEpochMillis());
        List<AudioBroadcastManager.RecoveryTask> due = manager.listDueForTenant(TENANT, 64);
        assertEquals(1, due.size());
        assertTrue(manager.completeRecovery(due.getFirst()));
        assertNull(manager.getRecovery(TENANT, SESSION));
    }

    @Test
    void recoveryCasFailureNeverProjectsCheckpointCommitsPortOrTouchesSsrc() {
        assertTrue(manager.markFailed(SESSION, "failed", "cleanup"));
        store.failNextRecoveryCasAttempts(9);

        assertEquals(AudioTalkCleanupService.CleanupOutcome.UNKNOWN,
                cleanup.cleanup(command()));

        verify(sendPorts, never()).release(anyString(), anyInt(), any(SendRtpInfo.class));
        verify(sendPorts, never()).commitRelease(anyString(), anyInt(), any(SendRtpInfo.class));
        verifyNoInteractions(ssrcPool);
        AudioBroadcastSession recovery = manager.getRecovery(TENANT, SESSION);
        assertFalse(recovery.isStopCompleted());
        assertFalse(manager.getSession(SESSION).isStopCompleted());
    }

    @Test
    void durableCheckpointReportsUnknownUntilRecoveryCasIsProvenThenReplaysReadOnly() {
        assertTrue(manager.markFailed(SESSION, "failed", "cleanup"));
        long originalDue = manager.getRecovery(TENANT, SESSION).getNextActionEpochMillis();
        store.failNextRecoveryCasAttempts(1);

        assertEquals(AudioBroadcastManager.DurableCleanupCheckpointOutcome.UNKNOWN,
                manager.advanceResourceCleanupDurably(SESSION, binding.inviteCallId(),
                        AudioBroadcastManager.ResourceCleanupCheckpoint.STOP_COMPLETED));
        assertFalse(manager.getRecovery(TENANT, SESSION).isStopCompleted());

        assertEquals(AudioBroadcastManager.DurableCleanupCheckpointOutcome.APPLIED,
                manager.advanceResourceCleanupDurably(SESSION, binding.inviteCallId(),
                        AudioBroadcastManager.ResourceCleanupCheckpoint.STOP_COMPLETED));
        AudioBroadcastSession applied = manager.getRecovery(TENANT, SESSION);
        long appliedVersion = applied.getRecoveryVersion();
        assertTrue(applied.isStopCompleted());
        assertEquals(originalDue, applied.getNextActionEpochMillis());

        assertEquals(AudioBroadcastManager.DurableCleanupCheckpointOutcome.ALREADY_APPLIED,
                manager.advanceResourceCleanupDurably(SESSION, binding.inviteCallId(),
                        AudioBroadcastManager.ResourceCleanupCheckpoint.STOP_COMPLETED));
        assertEquals(appliedVersion,
                manager.getRecovery(TENANT, SESSION).getRecoveryVersion());
        assertEquals(originalDue,
                manager.getRecovery(TENANT, SESSION).getNextActionEpochMillis());
    }

    @Test
    void persistentCleanupLookupNeverExposesCorruptRecovery() {
        assertTrue(manager.markFailed(SESSION, "failed", "cleanup"));

        AudioBroadcastSession corrupt = manager.getRecovery(TENANT, SESSION);
        long originalDue = corrupt.getNextActionEpochMillis();
        store.setDueIndex(TENANT, SESSION, originalDue + 1L);
        AudioBroadcastManager.CleanupSessionLookup dueMismatch = manager.lookupCleanupSession(
                SESSION, binding.inviteCallId());
        assertEquals(AudioBroadcastManager.CleanupSessionLookupStatus.UNAVAILABLE,
                dueMismatch.status());
        assertNull(dueMismatch.session());

        store.setDueIndex(TENANT, SESSION, originalDue);
        corrupt.setRemoteRtpPort(0);
        store.setRecoverySnapshot(TENANT, corrupt);
        AudioBroadcastManager.CleanupSessionLookup unavailable = manager.lookupCleanupSession(
                SESSION, binding.inviteCallId());
        assertEquals(AudioBroadcastManager.CleanupSessionLookupStatus.UNAVAILABLE,
                unavailable.status());
        assertNull(unavailable.session());
    }

    private AudioTalkCleanupService.CleanupCommand command() {
        return new AudioTalkCleanupService.CleanupCommand(
                SESSION, binding.inviteCallId(), false, false);
    }

    private VideoMediaServerResultDTO mediaServer() {
        return VideoMediaServerResultDTO.builder()
                .id(1L).mediaIdentification(MEDIA).host("127.0.0.1")
                .httpPort(80).secret("media-secret-must-not-log")
                .type("zlm").onlineStatus(true).createdOrgId(ORG)
                .sendRtpPortRange("30000-30100")
                .build();
    }
}
