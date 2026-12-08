package com.mqttsnet.thinglinks.video.gb28181.service.talk;

import com.mqttsnet.thinglinks.video.service.stream.talk.TalkMediaStarterRegistry;
import com.alibaba.fastjson2.JSONObject;
import com.mqttsnet.basic.cache.lock.DistributedLock;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.video.dto.gb28181.SendRtpInfo;
import com.mqttsnet.thinglinks.video.dto.gb28181.audio.AudioBroadcastSession;
import com.mqttsnet.thinglinks.video.entity.media.VideoMediaServer;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.enumeration.gb28181.AudioBroadcastCatchStatusEnum;
import com.mqttsnet.thinglinks.video.enumeration.media.MediaServerCapabilityEnum;
import com.mqttsnet.thinglinks.video.manager.audio.AudioBroadcastManager;
import com.mqttsnet.thinglinks.video.manager.stream.OutboundRtpResourceLeaseCoordinator;
import com.mqttsnet.thinglinks.video.media.common.MediaApiResult;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeService;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeServiceFactory;
import com.mqttsnet.thinglinks.video.media.common.MediaRestConfig;
import com.mqttsnet.thinglinks.video.media.zlm.ZlmRestClient;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
class AudioTalkRtpServiceTest {

    private static final long TENANT = 71L;
    private static final long ORG = 72L;
    private static final String SESSION = "talk-session-1";
    private static final String ATTEMPT = "start-attempt-1";

    private AudioBroadcastManager broadcasts;
    private VideoMediaServerService mediaServers;
    private MediaNodeServiceFactory mediaFactory;
    private MediaNodeService mediaNode;
    private AudioTalkCleanupDispatcher cleanup;
    private DistributedLock distributedLock;
    private AudioBroadcastSession owner;
    private AudioTalkRtpService service;
    private OutboundRtpResourceLeaseCoordinator leaseCoordinator;
    private MediaRestConfig mediaRestConfig;
    private VideoMediaServerResultDTO mediaDto;

    @BeforeEach
    void setUp() {
        ContextUtil.setTenantId(TENANT);
        ContextUtil.setCurrentCompanyId(ORG);
        broadcasts = mock(AudioBroadcastManager.class);
        mediaServers = mock(VideoMediaServerService.class);
        mediaFactory = mock(MediaNodeServiceFactory.class);
        mediaNode = mock(MediaNodeService.class);
        cleanup = mock(AudioTalkCleanupDispatcher.class);
        distributedLock = mock(DistributedLock.class);
        leaseCoordinator = mock(OutboundRtpResourceLeaseCoordinator.class);
        lenient().when(leaseCoordinator.ensureAttached(any(SendRtpInfo.class))).thenReturn(
                OutboundRtpResourceLeaseCoordinator.Outcome.APPLIED);
        lenient().when(leaseCoordinator.verifyAttached(any(SendRtpInfo.class))).thenReturn(
                OutboundRtpResourceLeaseCoordinator.Outcome.APPLIED);
        owner = startingOwner();
        when(distributedLock.lock(anyString(), anyLong(), anyInt(), anyLong())).thenReturn(true);
        when(distributedLock.releaseLock(anyString())).thenReturn(true);
        eligibleOwner();
        mediaDto = new VideoMediaServerResultDTO();
        mediaDto.setMediaIdentification(owner.getMediaIdentification());
        mediaDto.setCreatedOrgId(ORG);
        mediaDto.setOnlineStatus(true);
        mediaDto.setType("zlm");
        mediaDto.setHost("192.0.2.30");
        mediaDto.setHttpPort(80);
        mediaDto.setSendRtpPortRange("30000-30100");
        lenient().when(mediaServers.getVideoMediaServerResultDTO(owner.getMediaIdentification())).thenReturn(mediaDto);
        lenient().when(mediaFactory.getServiceByType("zlm")).thenReturn(mediaNode);
        Set<MediaServerCapabilityEnum> capabilities = Set.of(
                MediaServerCapabilityEnum.RTP_SEND_TALK,
                MediaServerCapabilityEnum.RTP_SEND_ACTIVE,
                MediaServerCapabilityEnum.STOP_SEND_RTP,
                MediaServerCapabilityEnum.MEDIA_LIST);
        lenient().when(mediaNode.getSupportedCapabilities()).thenReturn(capabilities);
        lenient().when(mediaNode.supports(any())).thenAnswer(invocation ->
                capabilities.contains(invocation.getArgument(0)));
        lenient().when(mediaNode.checkServerOnline(any())).thenReturn(true);
        lenient().when(mediaNode.inspectSendRtp(any(), any(SendRtpInfo.class)))
                .thenReturn(MediaNodeService.OutboundSenderState.ABSENT);
        mediaRestConfig = new MediaRestConfig();
        service = new AudioTalkRtpService(broadcasts, mediaServers, mediaFactory, cleanup,
                distributedLock, mediaRestConfig, leaseCoordinator, new TalkMediaStarterRegistry(java.util.List.of()), 3, 0L, millis -> { },
                Clock.fixed(Instant.parse("2026-08-30T10:00:00Z"), ZoneOffset.UTC));
    }

    @AfterEach
    void clearContext() {
        ContextUtil.remove();
    }

    @Test
    void readySourceAndExactLocalPortStartsFrozenSenderAndCommitsSuccess() {
        when(mediaNode.inspectMediaSource(any(), eq("talk"), eq("talk-stream")))
                .thenReturn(MediaNodeService.MediaSourceState.READY);
        JSONObject data = new JSONObject();
        data.put("local_port", 30020);
        when(mediaNode.startSendRtpOnce(any(), any(SendRtpInfo.class)))
                .thenReturn(MediaNodeService.OneShotRtpStartResult.parsed(MediaApiResult.success(data)));
        when(broadcasts.markRtpStartedSuccess(SESSION, ATTEMPT, "2026-08-30T10:00:00Z"))
                .thenReturn(true);

        assertEquals(AudioTalkRtpService.StartOutcome.STARTED,
                service.start(SESSION, ATTEMPT));

        ArgumentCaptor<SendRtpInfo> sender = ArgumentCaptor.forClass(SendRtpInfo.class);
        verify(mediaNode).startSendRtpOnce(any(), sender.capture());
        SendRtpInfo frozen = sender.getValue();
        assertEquals("talk", frozen.getApp());
        assertEquals("talk-stream", frozen.getStream());
        assertEquals("media-talk@71", frozen.getMediaIdentification());
        assertEquals("0340200001", frozen.getSsrc());
        assertEquals("talk-call-1@camera", frozen.getCallId());
        assertEquals(SESSION, frozen.getResourceLeaseId());
        assertEquals("198.51.100.20", frozen.getHost());
        assertEquals(35000, frozen.getPort());
        assertEquals("192.0.2.30", frozen.getLocalIp());
        assertEquals(30020, frozen.getLocalPort());
        assertEquals(8, frozen.getPt());
        assertFalse(frozen.isTcp());
        assertFalse(frozen.isSendToPlatform());
        assertEquals("device-1", frozen.getTargetId());
        assertEquals("device-1", frozen.getSourceDeviceIdentification());
        assertEquals("channel-1", frozen.getSourceChannelIdentification());
        assertEquals(false, frozen.isUsePs());
        verifyNoInteractions(cleanup);
    }

    @Test
    void postStartFenceMismatchFailsExactAttemptAndCleansUpLiveSender() {
        when(mediaNode.inspectMediaSource(any(), eq("talk"), eq("talk-stream")))
                .thenReturn(MediaNodeService.MediaSourceState.READY);
        JSONObject data = new JSONObject();
        data.put("local_port", 30020);
        when(mediaNode.startSendRtpOnce(any(), any(SendRtpInfo.class)))
                .thenReturn(MediaNodeService.OneShotRtpStartResult.parsed(
                        MediaApiResult.success(data)));
        when(leaseCoordinator.verifyAttached(any(SendRtpInfo.class))).thenReturn(
                OutboundRtpResourceLeaseCoordinator.Outcome.OWNER_MISMATCH);
        when(broadcasts.markRtpStartFailed(eq(SESSION), eq(ATTEMPT), anyString(), anyString()))
                .thenReturn(true);

        assertEquals(AudioTalkRtpService.StartOutcome.FAILED,
                service.start(SESSION, ATTEMPT));

        verify(broadcasts, never()).markRtpStartedSuccess(anyString(), anyString(), anyString());
        verify(cleanup).submit(new AudioTalkCleanupService.CleanupCommand(
                SESSION, owner.getInviteCallId(), true, false));
    }

    @Test
    void postStartFenceUnavailableRetainsPendingAttemptWithoutCleanup() {
        when(mediaNode.inspectMediaSource(any(), eq("talk"), eq("talk-stream")))
                .thenReturn(MediaNodeService.MediaSourceState.READY);
        JSONObject data = new JSONObject();
        data.put("local_port", 30020);
        when(mediaNode.startSendRtpOnce(any(), any(SendRtpInfo.class)))
                .thenReturn(MediaNodeService.OneShotRtpStartResult.parsed(
                        MediaApiResult.success(data)));
        when(leaseCoordinator.verifyAttached(any(SendRtpInfo.class))).thenReturn(
                OutboundRtpResourceLeaseCoordinator.Outcome.LOCK_UNAVAILABLE);

        assertEquals(AudioTalkRtpService.StartOutcome.PENDING,
                service.start(SESSION, ATTEMPT));

        verify(broadcasts, never()).markRtpStartFailed(
                anyString(), anyString(), anyString(), anyString());
        verify(broadcasts, never()).markRtpStartedSuccess(anyString(), anyString(), anyString());
        verifyNoInteractions(cleanup);
    }

    @Test
    void absentSourceIsPolledToBoundAndRemainsPendingWithoutMediaStart() {
        when(mediaNode.inspectMediaSource(any(), eq("talk"), eq("talk-stream")))
                .thenReturn(MediaNodeService.MediaSourceState.ABSENT);

        assertEquals(AudioTalkRtpService.StartOutcome.PENDING,
                service.start(SESSION, ATTEMPT));

        verify(mediaNode, org.mockito.Mockito.times(3))
                .inspectMediaSource(any(), eq("talk"), eq("talk-stream"));
        verify(mediaNode, never()).startSendRtpOnce(any(), any(SendRtpInfo.class));
        verifyNoInteractions(cleanup);
    }

    @Test
    void unknownSourceRemainsPendingWithoutStartingOrFailing() {
        when(mediaNode.inspectMediaSource(any(), anyString(), anyString()))
                .thenReturn(MediaNodeService.MediaSourceState.UNKNOWN);

        assertEquals(AudioTalkRtpService.StartOutcome.PENDING,
                service.start(SESSION, ATTEMPT));

        verify(mediaNode, never()).startSendRtpOnce(any(), any(SendRtpInfo.class));
        verify(broadcasts, never()).markRtpStartFailed(anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void successfulApiWithDriftingPortTerminalizesExactAttemptAndSubmitsCleanup() {
        when(mediaNode.inspectMediaSource(any(), anyString(), anyString()))
                .thenReturn(MediaNodeService.MediaSourceState.READY);
        JSONObject data = new JSONObject();
        data.put("local_port", 30021);
        when(mediaNode.startSendRtpOnce(any(), any(SendRtpInfo.class)))
                .thenReturn(MediaNodeService.OneShotRtpStartResult.parsed(MediaApiResult.success(data)));
        when(broadcasts.markRtpStartFailed(eq(SESSION), eq(ATTEMPT), anyString(), anyString()))
                .thenReturn(true);

        assertEquals(AudioTalkRtpService.StartOutcome.FAILED,
                service.start(SESSION, ATTEMPT));

        verify(cleanup).submit(new AudioTalkCleanupService.CleanupCommand(
                SESSION, owner.getInviteCallId(), true, false));
    }

    @Test
    void successfulApiWithoutLocalPortTerminalizesExactAttempt() {
        assertInvalidSuccessfulLocalPort(null);
    }

    @Test
    void successfulApiWithZeroLocalPortTerminalizesExactAttempt() {
        assertInvalidSuccessfulLocalPort(0);
    }

    @Test
    void timeoutUsesExactSenderProbeAndActiveCommitsSuccess() {
        when(mediaNode.inspectMediaSource(any(), anyString(), anyString()))
                .thenReturn(MediaNodeService.MediaSourceState.READY);
        when(mediaNode.inspectSendRtp(any(), any()))
                .thenReturn(MediaNodeService.OutboundSenderState.ABSENT,
                        MediaNodeService.OutboundSenderState.ACTIVE);
        when(mediaNode.startSendRtpOnce(any(), any(SendRtpInfo.class)))
                .thenReturn(MediaNodeService.OneShotRtpStartResult.unknown());
        when(broadcasts.markRtpStartedSuccess(SESSION, ATTEMPT, "2026-08-30T10:00:00Z"))
                .thenReturn(true);

        assertEquals(AudioTalkRtpService.StartOutcome.STARTED,
                service.start(SESSION, ATTEMPT));
        verifyNoInteractions(cleanup);
    }

    @Test
    void transportUnknownWithImmediateAbsentSenderRemainsPendingWithoutCleanup() {
        when(mediaNode.inspectMediaSource(any(), anyString(), anyString()))
                .thenReturn(MediaNodeService.MediaSourceState.READY);
        when(mediaNode.inspectSendRtp(any(), any()))
                .thenReturn(MediaNodeService.OutboundSenderState.ABSENT,
                        MediaNodeService.OutboundSenderState.ABSENT);
        when(mediaNode.startSendRtpOnce(any(), any(SendRtpInfo.class)))
                .thenReturn(MediaNodeService.OneShotRtpStartResult.unknown());
        assertEquals(AudioTalkRtpService.StartOutcome.PENDING,
                service.start(SESSION, ATTEMPT));
        verifyNoInteractions(cleanup);
        verify(broadcasts, never()).markRtpStartFailed(anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void oneShotUnknownWithImmediateUnknownSenderRemainsPendingWithoutCleanup() {
        when(mediaNode.inspectMediaSource(any(), anyString(), anyString()))
                .thenReturn(MediaNodeService.MediaSourceState.READY);
        when(mediaNode.inspectSendRtp(any(), any()))
                .thenReturn(MediaNodeService.OutboundSenderState.ABSENT,
                        MediaNodeService.OutboundSenderState.UNKNOWN);
        when(mediaNode.startSendRtpOnce(any(), any(SendRtpInfo.class)))
                .thenReturn(MediaNodeService.OneShotRtpStartResult.unknown());

        assertEquals(AudioTalkRtpService.StartOutcome.PENDING,
                service.start(SESSION, ATTEMPT));

        verifyNoInteractions(cleanup);
        verify(broadcasts, never()).markRtpStartFailed(anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void malformedRemoteObjectWithoutCodeRemainsPendingWithZeroCleanup() {
        ZlmRestClient oneShotClient = new ZlmRestClient(new MediaRestConfig());
        RestTemplate restTemplate = mock(RestTemplate.class);
        ReflectionTestUtils.setField(oneShotClient, "restTemplate", restTemplate);
        when(restTemplate.postForObject(any(java.net.URI.class),
                org.mockito.ArgumentMatchers.isNull(), eq(String.class))).thenReturn("{}");
        VideoMediaServer zlmServer = new VideoMediaServer();
        zlmServer.setHost("192.0.2.30");
        zlmServer.setHttpPort(80);
        zlmServer.setSecret("secret");
        when(mediaNode.inspectMediaSource(any(), anyString(), anyString()))
                .thenReturn(MediaNodeService.MediaSourceState.READY);
        when(mediaNode.inspectSendRtp(any(), any()))
                .thenReturn(MediaNodeService.OutboundSenderState.ABSENT,
                        MediaNodeService.OutboundSenderState.UNKNOWN);
        when(mediaNode.startSendRtpOnce(any(), any(SendRtpInfo.class)))
                .thenAnswer(ignored -> oneShotClient.postOneShot(
                        zlmServer, "startSendRtp", new JSONObject()));

        assertEquals(AudioTalkRtpService.StartOutcome.PENDING,
                service.start(SESSION, ATTEMPT));

        verify(restTemplate, org.mockito.Mockito.times(1)).postForObject(any(java.net.URI.class),
                org.mockito.ArgumentMatchers.isNull(), eq(String.class));
        verifyNoInteractions(cleanup);
        verify(broadcasts, never()).markRtpStartFailed(anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void oldAttemptOrTerminalWinnerPreventsEveryMediaCallAfterCleanupLock() {
        when(broadcasts.inspectRtpStartOwner(SESSION, ATTEMPT))
                .thenReturn(new AudioBroadcastManager.RtpStartOwnerLookup(
                        AudioBroadcastManager.RtpStartOwnerLookupStatus.CONFLICT, null));

        assertEquals(AudioTalkRtpService.StartOutcome.CONFLICT,
                service.start(SESSION, ATTEMPT));

        verifyNoInteractions(mediaServers, mediaFactory, mediaNode, cleanup);
    }

    @Test
    void sameAttemptReentryExactProbesActiveBeforeIssuingAnotherStart() {
        lenient().when(mediaNode.inspectMediaSource(any(), anyString(), anyString()))
                .thenReturn(MediaNodeService.MediaSourceState.READY);
        when(mediaNode.inspectSendRtp(any(), any())).thenReturn(MediaNodeService.OutboundSenderState.ACTIVE);
        when(broadcasts.markRtpStartedSuccess(SESSION, ATTEMPT, "2026-08-30T10:00:00Z"))
                .thenReturn(true);

        assertEquals(AudioTalkRtpService.StartOutcome.STARTED, service.start(SESSION, ATTEMPT));

        verify(mediaNode, never()).startSendRtpOnce(any(), any());
        verify(mediaNode, never()).inspectMediaSource(any(), anyString(), anyString());
        verifyNoInteractions(cleanup);
    }

    @Test
    void sameAttemptReentryUnknownProbeRemainsPendingWithoutIssuingStart() {
        lenient().when(mediaNode.inspectMediaSource(any(), anyString(), anyString()))
                .thenReturn(MediaNodeService.MediaSourceState.READY);
        when(mediaNode.inspectSendRtp(any(), any())).thenReturn(MediaNodeService.OutboundSenderState.UNKNOWN);

        assertEquals(AudioTalkRtpService.StartOutcome.PENDING, service.start(SESSION, ATTEMPT));

        verify(mediaNode, never()).startSendRtpOnce(any(), any());
        verifyNoInteractions(cleanup);
    }

    @Test
    void nullOneShotOutcomeIsUnknownAndImmediateAbsentDoesNotCleanup() {
        when(mediaNode.inspectMediaSource(any(), anyString(), anyString()))
                .thenReturn(MediaNodeService.MediaSourceState.READY);
        when(mediaNode.inspectSendRtp(any(), any()))
                .thenReturn(MediaNodeService.OutboundSenderState.ABSENT,
                        MediaNodeService.OutboundSenderState.ABSENT);
        when(mediaNode.startSendRtpOnce(any(), any())).thenReturn(null);

        assertEquals(AudioTalkRtpService.StartOutcome.PENDING, service.start(SESSION, ATTEMPT));
        verifyNoInteractions(cleanup);
    }

    @Test
    void successCheckpointUncertaintyRereadsActiveWinnerAsStarted() {
        AudioBroadcastSession active = startingOwner();
        active.setStatus(AudioBroadcastCatchStatusEnum.Ok);
        active.setLifecycleStage(AudioBroadcastSession.STAGE_ACTIVE);
        active.setResourceStage(AudioBroadcastSession.RESOURCE_STAGE_ACTIVE);
        when(mediaNode.inspectSendRtp(any(), any())).thenReturn(MediaNodeService.OutboundSenderState.ACTIVE);
        when(broadcasts.markRtpStartedSuccess(SESSION, ATTEMPT, "2026-08-30T10:00:00Z"))
                .thenThrow(new IllegalStateException("CAS result unavailable"));
        when(broadcasts.inspectRtpStartOwner(SESSION, ATTEMPT))
                .thenReturn(new AudioBroadcastManager.RtpStartOwnerLookup(
                                AudioBroadcastManager.RtpStartOwnerLookupStatus.ELIGIBLE, owner),
                        new AudioBroadcastManager.RtpStartOwnerLookup(
                                AudioBroadcastManager.RtpStartOwnerLookupStatus.ALREADY_HANDLED, active));

        assertEquals(AudioTalkRtpService.StartOutcome.STARTED, service.start(SESSION, ATTEMPT));
        verifyNoInteractions(cleanup);
    }

    @Test
    void parsedNegativeOneIsDefiniteFailureAndIsNotReclassifiedAsTransportUnknown() {
        when(mediaNode.inspectMediaSource(any(), anyString(), anyString()))
                .thenReturn(MediaNodeService.MediaSourceState.READY);
        when(mediaNode.startSendRtpOnce(any(), any()))
                .thenReturn(MediaNodeService.OneShotRtpStartResult.parsed(
                        MediaApiResult.fail(-1, "remote business failure")));
        when(broadcasts.markRtpStartFailed(eq(SESSION), eq(ATTEMPT), anyString(), anyString()))
                .thenReturn(true);

        assertEquals(AudioTalkRtpService.StartOutcome.FAILED, service.start(SESSION, ATTEMPT));

        verify(mediaNode, org.mockito.Mockito.times(1)).inspectSendRtp(any(), any());
        verify(cleanup).submit(any());
    }

    @Test
    void delayedFailureThatLosesToActiveWinnerPerformsZeroCleanup() {
        AudioBroadcastSession active = startingOwner();
        active.setStatus(AudioBroadcastCatchStatusEnum.Ok);
        when(mediaNode.inspectMediaSource(any(), anyString(), anyString()))
                .thenReturn(MediaNodeService.MediaSourceState.READY);
        JSONObject data = new JSONObject();
        data.put("local_port", 0);
        when(mediaNode.startSendRtpOnce(any(), any()))
                .thenReturn(MediaNodeService.OneShotRtpStartResult.parsed(MediaApiResult.success(data)));
        when(broadcasts.markRtpStartFailed(eq(SESSION), eq(ATTEMPT), anyString(), anyString()))
                .thenThrow(new IllegalStateException("CAS result unavailable"));
        when(broadcasts.inspectRtpStartOwner(SESSION, ATTEMPT))
                .thenReturn(new AudioBroadcastManager.RtpStartOwnerLookup(
                                AudioBroadcastManager.RtpStartOwnerLookupStatus.ELIGIBLE, owner),
                        new AudioBroadcastManager.RtpStartOwnerLookup(
                                AudioBroadcastManager.RtpStartOwnerLookupStatus.ALREADY_HANDLED, active));

        assertEquals(AudioTalkRtpService.StartOutcome.ALREADY_HANDLED, service.start(SESSION, ATTEMPT));
        verifyNoInteractions(cleanup);
    }

    @Test
    void failureCheckpointUncertaintyWithUnknownRereadRemainsPendingWithoutCleanup() {
        when(mediaNode.inspectMediaSource(any(), anyString(), anyString()))
                .thenReturn(MediaNodeService.MediaSourceState.READY);
        JSONObject data = new JSONObject();
        data.put("local_port", 0);
        when(mediaNode.startSendRtpOnce(any(), any()))
                .thenReturn(MediaNodeService.OneShotRtpStartResult.parsed(MediaApiResult.success(data)));
        when(broadcasts.markRtpStartFailed(eq(SESSION), eq(ATTEMPT), anyString(), anyString()))
                .thenThrow(new IllegalStateException("CAS result unavailable"));
        when(broadcasts.inspectRtpStartOwner(SESSION, ATTEMPT))
                .thenReturn(new AudioBroadcastManager.RtpStartOwnerLookup(
                                AudioBroadcastManager.RtpStartOwnerLookupStatus.ELIGIBLE, owner),
                        new AudioBroadcastManager.RtpStartOwnerLookup(
                                AudioBroadcastManager.RtpStartOwnerLookupStatus.UNKNOWN, null));

        assertEquals(AudioTalkRtpService.StartOutcome.PENDING, service.start(SESSION, ATTEMPT));
        verifyNoInteractions(cleanup);
    }

    @Test
    void failureCheckpointFalseWithEligibleRereadRemainsPendingWithoutCleanup() {
        when(mediaNode.inspectMediaSource(any(), anyString(), anyString()))
                .thenReturn(MediaNodeService.MediaSourceState.READY);
        JSONObject data = new JSONObject();
        data.put("local_port", 0);
        when(mediaNode.startSendRtpOnce(any(), any()))
                .thenReturn(MediaNodeService.OneShotRtpStartResult.parsed(MediaApiResult.success(data)));
        when(broadcasts.markRtpStartFailed(eq(SESSION), eq(ATTEMPT), anyString(), anyString()))
                .thenReturn(false);
        when(broadcasts.inspectRtpStartOwner(SESSION, ATTEMPT))
                .thenReturn(new AudioBroadcastManager.RtpStartOwnerLookup(
                        AudioBroadcastManager.RtpStartOwnerLookupStatus.ELIGIBLE, owner));

        assertEquals(AudioTalkRtpService.StartOutcome.PENDING, service.start(SESSION, ATTEMPT));
        verifyNoInteractions(cleanup);
    }

    @Test
    void lockLeaseCoversAllConfiguredProbeBudgetsAndOneShotCall() {
        mediaRestConfig.setConnectTimeout(10_000);
        mediaRestConfig.setReadTimeout(20_000);
        mediaRestConfig.setRetryMaxAttempts(2);
        mediaRestConfig.setRetryInitialInterval(5_000L);
        mediaRestConfig.setRetryMultiplier(2.0d);
        service = new AudioTalkRtpService(broadcasts, mediaServers, mediaFactory, cleanup,
                distributedLock, mediaRestConfig, leaseCoordinator, new TalkMediaStarterRegistry(java.util.List.of()), 3, 0L, millis -> { },
                Clock.fixed(Instant.parse("2026-08-30T10:00:00Z"), ZoneOffset.UTC));
        when(mediaNode.inspectMediaSource(any(), anyString(), anyString()))
                .thenReturn(MediaNodeService.MediaSourceState.UNKNOWN);

        service.start(SESSION, ATTEMPT);

        ArgumentCaptor<Long> lease = ArgumentCaptor.forClass(Long.class);
        verify(distributedLock).lock(anyString(), lease.capture(), anyInt(), anyLong());
        // retrying call = 3*30s + 5s+10s = 105s; live admission + 5 probes + one-shot + safety
        assertEquals(670_000L, lease.getValue());
    }

    @Test
    void missingMediaOwnerFailsClosedBeforeAnyMediaCall() {
        when(mediaServers.getVideoMediaServerResultDTO(owner.getMediaIdentification())).thenReturn(null);
        assertAdmissionRejected();
    }

    @Test
    void offlineMediaSnapshotFailsClosedBeforeAnyMediaCall() {
        mediaDto.setOnlineStatus(false);
        assertAdmissionRejected();
    }

    @Test
    void missingMediaAdapterFailsClosed() {
        when(mediaFactory.getServiceByType("zlm")).thenReturn(null);
        assertAdmissionRejected();
    }

    @Test
    void missingDirectTalkCapabilitiesFailsClosed() {
        org.mockito.Mockito.doReturn(false).when(mediaNode).supports(any());
        assertAdmissionRejected();
    }

    @Test
    void liveOnlineAdmissionFailureFailsClosedBeforeSourceOrStart() {
        when(mediaNode.checkServerOnline(any())).thenReturn(false);
        assertAdmissionRejected();
    }

    private void assertInvalidSuccessfulLocalPort(Integer localPort) {
        when(mediaNode.inspectMediaSource(any(), anyString(), anyString()))
                .thenReturn(MediaNodeService.MediaSourceState.READY);
        JSONObject data = new JSONObject();
        if (localPort != null) data.put("local_port", localPort);
        when(mediaNode.startSendRtpOnce(any(), any()))
                .thenReturn(MediaNodeService.OneShotRtpStartResult.parsed(MediaApiResult.success(data)));
        when(broadcasts.markRtpStartFailed(eq(SESSION), eq(ATTEMPT), anyString(), anyString()))
                .thenReturn(true);

        assertEquals(AudioTalkRtpService.StartOutcome.FAILED, service.start(SESSION, ATTEMPT));
        verify(cleanup).submit(any());
    }

    private void assertAdmissionRejected() {
        assertEquals(AudioTalkRtpService.StartOutcome.UNKNOWN, service.start(SESSION, ATTEMPT));
        verify(mediaNode, never()).inspectMediaSource(any(), anyString(), anyString());
        verify(mediaNode, never()).startSendRtpOnce(any(), any());
        verifyNoInteractions(cleanup);
    }

    private void eligibleOwner() {
        when(broadcasts.inspectRtpStartOwner(SESSION, ATTEMPT))
                .thenReturn(new AudioBroadcastManager.RtpStartOwnerLookup(
                        AudioBroadcastManager.RtpStartOwnerLookupStatus.ELIGIBLE, owner));
    }

    private AudioBroadcastSession startingOwner() {
        return AudioBroadcastSession.builder()
                .tenantId(TENANT).createdOrgId(ORG)
                .sessionId(SESSION).startAttemptId(ATTEMPT)
                .lifecycleStage(AudioBroadcastSession.STAGE_STARTING)
                .resourceStage(AudioBroadcastSession.RESOURCE_STAGE_STARTING)
                .status(AudioBroadcastCatchStatusEnum.Starting)
                .publishReady(true).deviceReady(true).rtpStarted(true)
                .mediaIdentification("media-talk@71")
                .app("talk").stream("talk-stream")
                .ssrc("0340200001").inviteCallId("talk-call-1@camera")
                .localRtpHost("192.0.2.30").localRtpPort(30020)
                .remoteRtpHost("198.51.100.20").remoteRtpPort(35000)
                .payloadType(8).tcp(false).tcpActive(false).onlyAudio(true)
                .deviceIdentification("device-1").channelIdentification("channel-1")
                .originalInviteCseq(1L).remoteDialogCseq(1L)
                .talkUsePs(false)
                .build();
    }
}
