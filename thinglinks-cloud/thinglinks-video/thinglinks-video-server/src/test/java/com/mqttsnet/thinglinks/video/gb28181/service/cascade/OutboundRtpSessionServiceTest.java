package com.mqttsnet.thinglinks.video.gb28181.service.cascade;

import com.alibaba.fastjson2.JSONObject;
import com.mqttsnet.basic.context.ContextConstants;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.common.lock.video.VideoLockKeyBuilder;
import com.mqttsnet.thinglinks.video.dto.gb28181.SendRtpInfo;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.entity.media.VideoMediaServer;
import com.mqttsnet.thinglinks.video.entity.platform.VideoPlatform;
import com.mqttsnet.thinglinks.video.enumeration.media.MediaServerCapabilityEnum;
import com.mqttsnet.thinglinks.video.gb28181.platform.PlatformRegisterService;
import com.mqttsnet.thinglinks.video.gb28181.platform.PlatformCascadeCommander;
import com.mqttsnet.thinglinks.video.service.stream.SsrcPoolService;
import com.mqttsnet.thinglinks.video.manager.stream.OutboundRtpResourceLeaseCoordinator;
import com.mqttsnet.thinglinks.video.manager.stream.SendRtpInfoManager;
import com.mqttsnet.thinglinks.video.manager.stream.SendRtpPortManager;
import com.mqttsnet.thinglinks.video.media.common.MediaApiResult;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeService;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeServiceFactory;
import com.mqttsnet.thinglinks.video.media.common.MediaRestConfig;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import com.mqttsnet.thinglinks.video.service.platform.VideoPlatformService;
import gov.nist.javax.sip.message.SIPRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.MDC;

import javax.sip.SipFactory;
import javax.sip.address.Address;
import javax.sip.address.SipURI;
import javax.sip.header.CallIdHeader;
import javax.sip.header.FromHeader;
import javax.sip.header.ToHeader;
import javax.sip.message.Request;
import java.net.InetAddress;
import java.time.Duration;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OutboundRtpSessionServiceTest {

    private static final long TENANT_ID = 91L;
    private static final long ORG_ID = 910L;
    private static final String PLATFORM_ID = "34020000002000000999";
    private static final String LOCAL_ID = "34020000002000000001";
    private static final String CALL_ID = "cascade-call-1";
    private static final String MEDIA_ID = "zlm-a";
    private static final String SSRC = "0123400001";

    private SendRtpInfoManager sessions;
    private SendRtpPortManager ports;
    private SsrcPoolService ssrcPool;
    private VideoMediaServerService mediaServers;
    private MediaNodeServiceFactory mediaFactory;
    private MediaNodeService mediaNode;
    private VideoPlatformService platforms;
    private PlatformRegisterService registrations;
    private PlatformCascadeCommander cascadeCommander;
    private SuperiorChannelAuthorizationService channelAuthorization;
    private OutboundRtpResourceLeaseCoordinator leaseCoordinator;
    private AtomicReference<Runnable> scheduled;
    private AtomicInteger scheduleCount;
    private OutboundRtpSessionService service;

    @BeforeEach
    void setUp() {
        ContextUtil.setTenantId(TENANT_ID);
        ContextUtil.setCurrentCompanyId(ORG_ID);
        ContextUtil.setCurrentDeptId(ORG_ID);
        sessions = mock(SendRtpInfoManager.class);
        ports = mock(SendRtpPortManager.class);
        ssrcPool = mock(SsrcPoolService.class);
        mediaServers = mock(VideoMediaServerService.class);
        mediaFactory = mock(MediaNodeServiceFactory.class);
        mediaNode = mock(MediaNodeService.class);
        platforms = mock(VideoPlatformService.class);
        registrations = mock(PlatformRegisterService.class);
        cascadeCommander = mock(PlatformCascadeCommander.class);
        channelAuthorization = mock(SuperiorChannelAuthorizationService.class);
        leaseCoordinator = mock(OutboundRtpResourceLeaseCoordinator.class);
        lenient().when(leaseCoordinator.ensureAttached(any())).thenReturn(
                OutboundRtpResourceLeaseCoordinator.Outcome.APPLIED);
        lenient().when(leaseCoordinator.verifyAttached(any())).thenReturn(
                OutboundRtpResourceLeaseCoordinator.Outcome.APPLIED);
        lenient().when(channelAuthorization.requireUnique(any(), any())).thenReturn(
                new SuperiorChannelAuthorizationService.AuthorizedChannel(
                        "34020000001320000001", "device-a", "channel-a"));
        scheduled = new AtomicReference<>();
        scheduleCount = new AtomicInteger();
        lenient().when(sessions.claimStarting(eq(MEDIA_ID), eq(SSRC), eq(CALL_ID),
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyLong())).thenReturn(true);
        lenient().when(sessions.markSending(eq(MEDIA_ID), eq(SSRC), eq(CALL_ID),
                org.mockito.ArgumentMatchers.anyString())).thenReturn(true);
        service = new OutboundRtpSessionService(
                sessions, ports, ssrcPool, mediaServers, mediaFactory, platforms, registrations,
                cascadeCommander, channelAuthorization, leaseCoordinator,
                new OutboundRtpSessionService.CleanupLockRunner() {
                    @Override
                    public <T> T withLock(SendRtpInfo ignored, Supplier<T> action) {
                        return action.get();
                    }
                },
                (task, delay) -> {
                    scheduled.set(task);
                    scheduleCount.incrementAndGet();
                }, Duration.ofSeconds(20));
    }

    @AfterEach
    void clearContext() {
        ContextUtil.remove();
        MDC.clear();
    }

    @Test
    void validAckHasOneStartWinnerAndDuplicateAckDoesNotStartAgain() throws Exception {
        SendRtpInfo session = session(false, false);
        when(sessions.getByCallId(CALL_ID)).thenReturn(session);
        when(sessions.claimStarting(eq(MEDIA_ID), eq(SSRC), eq(CALL_ID),
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyLong())).thenReturn(true, false);
        registeredPlatform();
        readyMediaNode(successAtAdvertisedPort());
        SIPRequest ack = request(CALL_ID, PLATFORM_ID, "remote-tag", "local-tag", LOCAL_ID,
                "198.51.100.27");

        assertEquals(OutboundRtpSessionService.AckOutcome.STARTED, service.handleAck(ack));
        assertEquals(OutboundRtpSessionService.AckOutcome.ALREADY_HANDLED, service.handleAck(ack));

        verify(mediaNode, times(1)).startSendRtp(any(VideoMediaServer.class), any(SendRtpInfo.class));
    }

    @Test
    void startSucceededButSendingCheckpointTimedOutRetainsStartingForReconciler() throws Exception {
        SendRtpInfo session = session(false, false);
        when(sessions.getByCallId(CALL_ID)).thenReturn(session);
        when(sessions.claimStarting(eq(MEDIA_ID), eq(SSRC), eq(CALL_ID), any(),
                org.mockito.ArgumentMatchers.anyLong())).thenAnswer(invocation -> {
            session.setStatus(SendRtpInfoManager.SessionStatus.STARTING.code());
            session.setStartAttemptId(invocation.getArgument(3));
            session.setStartDeadlineEpochMillis(invocation.getArgument(4));
            return true;
        });
        when(sessions.markSending(eq(MEDIA_ID), eq(SSRC), eq(CALL_ID), any()))
                .thenThrow(new IllegalStateException("redis response timeout"));
        registeredPlatform();
        readyMediaNode(successAtAdvertisedPort());

        assertEquals(OutboundRtpSessionService.AckOutcome.ALREADY_HANDLED,
                service.handleAck(request(CALL_ID, PLATFORM_ID, "remote-tag", "local-tag",
                        LOCAL_ID, "198.51.100.27")));

        verify(mediaNode).startSendRtp(any(VideoMediaServer.class), eq(session));
        verify(cascadeCommander, never()).byeAcceptedInvite(any(), any());
        verify(sessions, never()).claimTermination(any(), any(), any());
        assertTrue(scheduled.get() != null, "STARTING must retain a durable recovery trigger");
    }

    @Test
    void postStartFenceMismatchStopsExactSenderBeforeDeletingStaleSession() throws Exception {
        SendRtpInfo session = session(false, false);
        when(sessions.getByCallId(CALL_ID)).thenReturn(session);
        registeredPlatform();
        readyMediaNode(successAtAdvertisedPort());
        when(leaseCoordinator.verifyAttached(session)).thenReturn(
                OutboundRtpResourceLeaseCoordinator.Outcome.OWNER_MISMATCH);
        when(mediaNode.stopSendRtp(any(VideoMediaServer.class), eq(session))).thenReturn(true);
        when(sessions.removeExactLease(MEDIA_ID, SSRC, CALL_ID, "lease-a")).thenReturn(true);

        assertEquals(OutboundRtpSessionService.AckOutcome.ALREADY_HANDLED,
                service.handleAck(request(CALL_ID, PLATFORM_ID, "remote-tag", "local-tag",
                        LOCAL_ID, "198.51.100.27")));

        org.mockito.InOrder ordered = inOrder(mediaNode, sessions);
        ordered.verify(mediaNode).startSendRtp(any(VideoMediaServer.class), eq(session));
        ordered.verify(mediaNode).stopSendRtp(any(VideoMediaServer.class), eq(session));
        ordered.verify(sessions).removeExactLease(MEDIA_ID, SSRC, CALL_ID, "lease-a");
        verifyNoInteractions(ports, ssrcPool);
    }

    @Test
    void postStartFenceMismatchWithUnknownStopRetainsSessionAndSchedulesRetry()
            throws Exception {
        SendRtpInfo session = session(false, false);
        when(sessions.getByCallId(CALL_ID)).thenReturn(session);
        registeredPlatform();
        readyMediaNode(successAtAdvertisedPort());
        when(leaseCoordinator.verifyAttached(session)).thenReturn(
                OutboundRtpResourceLeaseCoordinator.Outcome.OWNER_MISMATCH);
        when(mediaNode.stopSendRtp(any(VideoMediaServer.class), eq(session))).thenReturn(false);
        when(mediaNode.inspectSendRtp(any(VideoMediaServer.class), eq(session))).thenReturn(
                MediaNodeService.OutboundSenderState.UNKNOWN);

        assertEquals(OutboundRtpSessionService.AckOutcome.ALREADY_HANDLED,
                service.handleAck(request(CALL_ID, PLATFORM_ID, "remote-tag", "local-tag",
                        LOCAL_ID, "198.51.100.27")));

        verify(sessions, never()).removeExactLease(any(), any(), any(), any());
        verifyNoInteractions(ports, ssrcPool);
        assertEquals(2, scheduleCount.get(),
                "starting timeout and stale-sender retirement must both remain armed");
    }

    @Test
    void startingClaimAppliedThenClientTimedOutDoesNotStartOrDestroyOutcomeUncertainState()
            throws Exception {
        SendRtpInfo session = session(false, false);
        when(sessions.getByCallId(CALL_ID)).thenReturn(session);
        when(sessions.claimStarting(eq(MEDIA_ID), eq(SSRC), eq(CALL_ID), any(),
                org.mockito.ArgumentMatchers.anyLong())).thenAnswer(invocation -> {
            session.setStatus(SendRtpInfoManager.SessionStatus.STARTING.code());
            session.setStartAttemptId(invocation.getArgument(3));
            session.setStartDeadlineEpochMillis(invocation.getArgument(4));
            throw new IllegalStateException("redis response timeout");
        });
        registeredPlatform();

        assertEquals(OutboundRtpSessionService.AckOutcome.ALREADY_HANDLED,
                service.handleAck(request(CALL_ID, PLATFORM_ID, "remote-tag", "local-tag",
                        LOCAL_ID, "198.51.100.27")));

        verify(mediaNode, never()).startSendRtp(
                any(VideoMediaServer.class), any(SendRtpInfo.class));
        verify(cascadeCommander, never()).byeAcceptedInvite(any(), any());
        verify(sessions, never()).claimTermination(any(), any(), any());
    }

    @Test
    void duplicateAckWhileFirstStartHoldsOperationLockDoesNotKillTheValidSession() throws Exception {
        SendRtpInfo session = session(false, false);
        ReentrantLock operationLock = new ReentrantLock();
        CountDownLatch startEntered = new CountDownLatch(1);
        CountDownLatch allowStartReturn = new CountDownLatch(1);
        OutboundRtpSessionService nonBlockingDuplicate = new OutboundRtpSessionService(
                sessions, ports, ssrcPool, mediaServers, mediaFactory, platforms, registrations,
                cascadeCommander, channelAuthorization, leaseCoordinator,
                new OutboundRtpSessionService.CleanupLockRunner() {
                    @Override
                    public <T> T withLock(SendRtpInfo ignored, Supplier<T> action) {
                        if (!operationLock.tryLock()) {
                            return null;
                        }
                        try {
                            return action.get();
                        } finally {
                            operationLock.unlock();
                        }
                    }
                },
                (task, delay) -> scheduled.set(task), Duration.ofSeconds(20));
        when(sessions.getByCallId(CALL_ID)).thenReturn(session);
        registeredPlatform();
        readyMediaNode(successAtAdvertisedPort());
        when(mediaNode.startSendRtp(any(VideoMediaServer.class), any(SendRtpInfo.class)))
                .thenAnswer(invocation -> {
                    startEntered.countDown();
                    assertTrue(allowStartReturn.await(2, TimeUnit.SECONDS));
                    return successAtAdvertisedPort();
                });
        SIPRequest ack = request(CALL_ID, PLATFORM_ID, "remote-tag", "local-tag", LOCAL_ID,
                "198.51.100.27");

        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<OutboundRtpSessionService.AckOutcome> first = executor.submit(() ->
                    withRequestContext(() -> nonBlockingDuplicate.handleAck(ack)));
            assertTrue(startEntered.await(2, TimeUnit.SECONDS));
            Future<OutboundRtpSessionService.AckOutcome> duplicate = executor.submit(() ->
                    withRequestContext(() -> nonBlockingDuplicate.handleAck(ack)));

            assertEquals(OutboundRtpSessionService.AckOutcome.ALREADY_HANDLED,
                    duplicate.get(2, TimeUnit.SECONDS));
            verify(cascadeCommander, never()).byeAcceptedInvite(any(), any());
            verify(sessions, never()).claimTermination(any(), any(), any());

            allowStartReturn.countDown();
            assertEquals(OutboundRtpSessionService.AckOutcome.STARTED,
                    first.get(2, TimeUnit.SECONDS));
            verify(mediaNode, times(1)).startSendRtp(any(VideoMediaServer.class), any(SendRtpInfo.class));
        } finally {
            allowStartReturn.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void operationLockLeaseCoversConfiguredMediaRetryUpperBoundWithMargin() {
        MediaRestConfig defaults = new MediaRestConfig();
        Duration defaultBudget = OutboundRtpSessionService.mediaOperationLockLease(defaults);

        assertEquals(Duration.ofSeconds(211), defaultBudget);
        assertTrue(VideoLockKeyBuilder.forSendRtpCleanup(TENANT_ID, MEDIA_ID, SSRC)
                .getExpire().compareTo(defaultBudget) > 0);

        MediaRestConfig larger = new MediaRestConfig();
        larger.setRetryMaxAttempts(4);
        assertEquals(Duration.ofSeconds(280),
                OutboundRtpSessionService.mediaOperationLockLease(larger));

        MediaRestConfig invalid = new MediaRestConfig();
        invalid.setRetryMultiplier(0.5);
        assertThrows(IllegalArgumentException.class,
                () -> OutboundRtpSessionService.mediaOperationLockLease(invalid));
    }

    @Test
    void ackToExposedChannelIdentityIsRejectedBecausePlatformContactIsAlwaysLocalDeviceId()
            throws Exception {
        SendRtpInfo session = session(false, false);
        when(sessions.getByCallId(CALL_ID)).thenReturn(session);
        registeredPlatform();

        assertEquals(OutboundRtpSessionService.AckOutcome.REJECTED,
                service.handleAck(request(CALL_ID, PLATFORM_ID, "remote-tag", "local-tag",
                        session.getChannelIdentification(), "198.51.100.27")));
        verify(sessions, never()).claimStarting(any(), any(), any(), any(),
                org.mockito.ArgumentMatchers.anyLong());
        verifyNoInteractions(mediaFactory);
    }

    @Test
    void invalidAckTagOrPeerIsRejectedBeforeStateTransitionAndMediaCall() throws Exception {
        SendRtpInfo session = session(false, false);
        when(sessions.getByCallId(CALL_ID)).thenReturn(session);
        registeredPlatform();
        SIPRequest ack = request(CALL_ID, PLATFORM_ID, "wrong-tag", "local-tag", LOCAL_ID,
                "198.51.100.27");

        assertEquals(OutboundRtpSessionService.AckOutcome.REJECTED, service.handleAck(ack));

        verify(sessions, never()).claimStarting(any(), any(), any(), any(),
                org.mockito.ArgumentMatchers.anyLong());
        verifyNoInteractions(mediaFactory);
    }

    @Test
    void newRegisteredAddressCannotTakeOverAnOldDialogsAck() throws Exception {
        SendRtpInfo session = session(false, false);
        when(sessions.getByCallId(CALL_ID)).thenReturn(session);
        registeredPlatform();
        lenient().when(registrations.isRegisteredPeer(7L, "198.51.100.28")).thenReturn(true);

        assertEquals(OutboundRtpSessionService.AckOutcome.REJECTED,
                service.handleAck(request(CALL_ID, PLATFORM_ID, "remote-tag", "local-tag",
                        LOCAL_ID, "198.51.100.28")));
        assertEquals(OutboundRtpSessionService.ByeOutcome.REJECTED,
                service.handleRemoteBye(request(CALL_ID, PLATFORM_ID, "remote-tag", "local-tag",
                        LOCAL_ID, "198.51.100.28", Request.BYE, 2L)));

        verify(sessions, never()).claimStarting(any(), any(), any(), any(),
                org.mockito.ArgumentMatchers.anyLong());
        verify(sessions, never()).advanceRemoteDialogCseq(any(), any(), any(),
                org.mockito.ArgumentMatchers.anyLong());
        verifyNoInteractions(mediaFactory);
    }

    @Test
    void localPlatformIdChangeDoesNotInvalidateThePersistedDialogContact() throws Exception {
        SendRtpInfo session = session(false, false);
        when(sessions.getByCallId(CALL_ID)).thenReturn(session);
        VideoPlatform changed = VideoPlatform.builder()
                .enable(true)
                .serverGbId(PLATFORM_ID)
                .deviceGbId("34020000002000000088")
                .createdOrgId(ORG_ID)
                .build();
        changed.setId(7L);
        when(platforms.getByServerGbId(PLATFORM_ID)).thenReturn(changed);
        when(registrations.isRegisteredPeer(7L, "198.51.100.27")).thenReturn(true);
        readyMediaNode(successAtAdvertisedPort());

        assertEquals(OutboundRtpSessionService.AckOutcome.STARTED,
                service.handleAck(request(CALL_ID, PLATFORM_ID, "remote-tag", "local-tag",
                        LOCAL_ID, "198.51.100.27")));

        verify(mediaNode).startSendRtp(any(VideoMediaServer.class), eq(session));
    }

    @Test
    void ackRequiresTheOriginalInviteCseqAndAckMethod() throws Exception {
        SendRtpInfo session = session(false, false);
        when(sessions.getByCallId(CALL_ID)).thenReturn(session);
        registeredPlatform();
        SIPRequest missing = request(CALL_ID, PLATFORM_ID, "remote-tag", "local-tag",
                LOCAL_ID, "198.51.100.27");
        when(missing.getCSeqHeader()).thenReturn(null);
        SIPRequest wrongSequence = request(CALL_ID, PLATFORM_ID, "remote-tag", "local-tag",
                LOCAL_ID, "198.51.100.27", Request.ACK, 2L);
        SIPRequest wrongMethod = request(CALL_ID, PLATFORM_ID, "remote-tag", "local-tag",
                LOCAL_ID, "198.51.100.27", Request.BYE, 1L);

        assertEquals(OutboundRtpSessionService.AckOutcome.REJECTED, service.handleAck(missing));
        assertEquals(OutboundRtpSessionService.AckOutcome.REJECTED,
                service.handleAck(wrongSequence));
        assertEquals(OutboundRtpSessionService.AckOutcome.REJECTED,
                service.handleAck(wrongMethod));

        verify(sessions, never()).claimStarting(any(), any(), any(), any(),
                org.mockito.ArgumentMatchers.anyLong());
        verifyNoInteractions(mediaFactory);
    }

    @Test
    void ackAfterDurableDeadlineCannotStartAndClaimsWaitAckCleanup() throws Exception {
        SendRtpInfo session = session(false, false);
        session.setAckDeadlineEpochMillis(System.currentTimeMillis() - 1L);
        when(sessions.getByCallId(CALL_ID)).thenReturn(session);
        stubCompleteWaitAckCleanup(session);
        registeredPlatform();

        assertEquals(OutboundRtpSessionService.AckOutcome.EXPIRED,
                service.handleAck(request(CALL_ID, PLATFORM_ID, "remote-tag", "local-tag",
                        LOCAL_ID, "198.51.100.27")));

        verify(sessions, never()).claimStarting(any(), any(), any(), any(),
                org.mockito.ArgumentMatchers.anyLong());
        verify(mediaNode, never()).startSendRtp(
                any(VideoMediaServer.class), any(SendRtpInfo.class));
        verify(sessions).claimWaitAckTimeout(MEDIA_ID, SSRC, CALL_ID);
        verify(sessions).removeExactLease(MEDIA_ID, SSRC, CALL_ID, "lease-a");
    }

    @Test
    void channelAssignmentRevokedAfter200PreventsAckStartAndReleasesWaitAckLeases()
            throws Exception {
        SendRtpInfo session = session(false, false);
        when(sessions.getByCallId(CALL_ID)).thenReturn(session);
        when(channelAuthorization.requireUnique(any(), eq(session.getChannelIdentification())))
                .thenThrow(new SuperiorChannelAuthorizationService.AuthorizationException(
                        "assignment revoked"));
        when(sessions.claimTermination(MEDIA_ID, SSRC, CALL_ID)).thenAnswer(invocation -> {
            session.setStatus(SendRtpInfoManager.SessionStatus.TERMINAL.code());
            return new SendRtpInfoManager.TerminationClaim(
                    session, SendRtpInfoManager.SessionStatus.WAIT_ACK, true);
        });
        when(ports.release(MEDIA_ID, 32000, session)).thenReturn(true);
        when(sessions.markPortReleasePrepared(MEDIA_ID, SSRC, CALL_ID)).thenAnswer(invocation -> {
            session.setStatus(SendRtpInfoManager.SessionStatus.PORT_RELEASE_PREPARED.code());
            return true;
        });
        when(ports.commitRelease(MEDIA_ID, 32000, session)).thenReturn(true);
        when(ssrcPool.releaseOutboundSsrc(
                MEDIA_ID, SSRC, "lease-a", CALL_ID)).thenReturn(true);
        when(sessions.markSsrcReleasePrepared(MEDIA_ID, SSRC, CALL_ID)).thenAnswer(invocation -> {
            session.setStatus(SendRtpInfoManager.SessionStatus.SSRC_RELEASE_PREPARED.code());
            return true;
        });
        when(ssrcPool.commitOutboundSsrcRelease(
                MEDIA_ID, SSRC, "lease-a", CALL_ID)).thenReturn(true);
        when(sessions.removeExactLease(
                MEDIA_ID, SSRC, CALL_ID, "lease-a")).thenReturn(true);
        registeredPlatform();

        assertEquals(OutboundRtpSessionService.AckOutcome.FAILED,
                service.handleAck(request(CALL_ID, PLATFORM_ID, "remote-tag", "local-tag",
                        LOCAL_ID, "198.51.100.27")));

        verify(mediaNode, never()).startSendRtp(
                any(VideoMediaServer.class), any(SendRtpInfo.class));
        verify(sessions, never()).claimStarting(any(), any(), any(), any(),
                org.mockito.ArgumentMatchers.anyLong());
        verify(sessions).removeExactLease(MEDIA_ID, SSRC, CALL_ID, "lease-a");
    }

    @Test
    void remoteByeSessionLookupFailureIsReportedAsUnavailableForSafeLegacyFallback()
            throws Exception {
        when(sessions.getByCallId(CALL_ID))
                .thenThrow(new IllegalStateException("redis unavailable"));

        assertEquals(OutboundRtpSessionService.ByeOutcome.LOOKUP_UNAVAILABLE,
                service.handleRemoteBye(request(CALL_ID, PLATFORM_ID, "remote-tag", "local-tag",
                        LOCAL_ID, "198.51.100.27")));

        verify(sessions, never()).claimTermination(any(), any(), any());
    }

    @Test
    void staleRemoteByeCseqIsRejectedWithoutCleanupSideEffects() throws Exception {
        SendRtpInfo session = session(false, false);
        when(sessions.getByCallId(CALL_ID)).thenReturn(session);
        registeredPlatform();

        assertEquals(OutboundRtpSessionService.ByeOutcome.REJECTED,
                service.handleRemoteBye(request(CALL_ID, PLATFORM_ID, "remote-tag", "local-tag",
                        LOCAL_ID, "198.51.100.27", Request.BYE, 1L)));

        verify(sessions, never()).advanceRemoteDialogCseq(any(), any(), any(),
                org.mockito.ArgumentMatchers.anyLong());
        verify(sessions, never()).claimTermination(any(), any(), any());
    }

    @Test
    void passiveStartMustReturnTheExactAdvertisedPort() throws Exception {
        SendRtpInfo session = session(true, true);
        session.setStatus(SendRtpInfoManager.SessionStatus.TERMINAL_SENDING.code());
        when(sessions.getByCallId(CALL_ID)).thenReturn(session);
        when(sessions.claimTermination(MEDIA_ID, SSRC, CALL_ID)).thenAnswer(invocation -> {
            session.setStatus(SendRtpInfoManager.SessionStatus.TERMINAL_SENDING.code());
            return new SendRtpInfoManager.TerminationClaim(
                    session, SendRtpInfoManager.SessionStatus.STARTING, true);
        });
        when(sessions.markStopCompleted(MEDIA_ID, SSRC, CALL_ID)).thenReturn(true);
        when(ports.release(MEDIA_ID, 32000, session)).thenReturn(true);
        when(sessions.markPortReleasePrepared(MEDIA_ID, SSRC, CALL_ID)).thenReturn(true);
        when(ports.commitRelease(MEDIA_ID, 32000, session)).thenReturn(true);
        when(ssrcPool.releaseOutboundSsrc(MEDIA_ID, SSRC, "lease-a", CALL_ID)).thenReturn(true);
        when(sessions.markSsrcReleasePrepared(MEDIA_ID, SSRC, CALL_ID)).thenReturn(true);
        when(ssrcPool.commitOutboundSsrcRelease(MEDIA_ID, SSRC, "lease-a", CALL_ID)).thenReturn(true);
        when(sessions.removeExactLease(MEDIA_ID, SSRC, CALL_ID, "lease-a")).thenReturn(true);
        registeredPlatform();
        JSONObject response = new JSONObject();
        response.put("local_port", 32002);
        readyMediaNode(MediaApiResult.success(response));
        when(mediaNode.stopSendRtp(any(VideoMediaServer.class), any(SendRtpInfo.class))).thenReturn(true);

        assertEquals(OutboundRtpSessionService.AckOutcome.FAILED,
                service.handleAck(request(CALL_ID, PLATFORM_ID, "remote-tag", "local-tag",
                        LOCAL_ID, "198.51.100.27")));

        verify(mediaNode).stopSendRtp(any(VideoMediaServer.class), any(SendRtpInfo.class));
        verify(cascadeCommander).byeAcceptedInvite(any(VideoPlatform.class), any(SendRtpInfo.class));
        verify(sessions).removeExactLease(MEDIA_ID, SSRC, CALL_ID, "lease-a");
    }

    @Test
    void udpStartPortMismatchFailsClosesTheDialogAndStopsTheSender() throws Exception {
        assertStartPortMismatchFailsAndStops(false, false);
    }

    @Test
    void peerPassiveTcpStartPortMismatchFailsClosesTheDialogAndStopsTheSender() throws Exception {
        assertStartPortMismatchFailsAndStops(true, false);
    }

    @Test
    void failureByeLookupExceptionCannotSkipTerminalResourceCleanup() throws Exception {
        SendRtpInfo session = session(false, false);
        when(sessions.getByCallId(CALL_ID)).thenReturn(session);
        when(sessions.claimTermination(MEDIA_ID, SSRC, CALL_ID)).thenAnswer(invocation -> {
            session.setStatus(SendRtpInfoManager.SessionStatus.TERMINAL_SENDING.code());
            return new SendRtpInfoManager.TerminationClaim(
                    session, SendRtpInfoManager.SessionStatus.SENDING, true);
        });
        when(sessions.markStopCompleted(MEDIA_ID, SSRC, CALL_ID)).thenAnswer(invocation -> {
            session.setStatus(SendRtpInfoManager.SessionStatus.TERMINAL_STOPPED.code());
            return true;
        });
        when(sessions.markPortReleasePrepared(MEDIA_ID, SSRC, CALL_ID)).thenAnswer(invocation -> {
            session.setStatus(SendRtpInfoManager.SessionStatus.PORT_RELEASE_PREPARED.code());
            return true;
        });
        when(sessions.markSsrcReleasePrepared(MEDIA_ID, SSRC, CALL_ID)).thenAnswer(invocation -> {
            session.setStatus(SendRtpInfoManager.SessionStatus.SSRC_RELEASE_PREPARED.code());
            return true;
        });
        when(ports.release(MEDIA_ID, 32000, session)).thenReturn(true);
        when(ports.commitRelease(MEDIA_ID, 32000, session)).thenReturn(true);
        when(ssrcPool.releaseOutboundSsrc(MEDIA_ID, SSRC, "lease-a", CALL_ID)).thenReturn(true);
        when(ssrcPool.commitOutboundSsrcRelease(MEDIA_ID, SSRC, "lease-a", CALL_ID)).thenReturn(true);
        when(sessions.removeExactLease(MEDIA_ID, SSRC, CALL_ID, "lease-a")).thenReturn(true);
        registeredPlatform();
        VideoPlatform platform = platforms.getByServerGbId(PLATFORM_ID);
        when(platforms.getByServerGbId(PLATFORM_ID))
                .thenReturn(platform, platform)
                .thenThrow(new IllegalStateException("database unavailable"));
        readyMediaNode(MediaApiResult.fail(-1, "synthetic start failure"));
        when(mediaNode.stopSendRtp(any(VideoMediaServer.class), any(SendRtpInfo.class))).thenReturn(true);

        assertEquals(OutboundRtpSessionService.AckOutcome.FAILED,
                service.handleAck(request(CALL_ID, PLATFORM_ID, "remote-tag", "local-tag",
                        LOCAL_ID, "198.51.100.27")));

        verify(sessions).removeExactLease(MEDIA_ID, SSRC, CALL_ID, "lease-a");
    }

    @Test
    void stopFailureKeepsEveryLeaseAndTheTerminalSessionForRetry() {
        SendRtpInfo session = session(false, false);
        session.setStatus(SendRtpInfoManager.SessionStatus.TERMINAL_SENDING.code());
        when(sessions.claimTermination(MEDIA_ID, SSRC, CALL_ID)).thenReturn(
                new SendRtpInfoManager.TerminationClaim(
                        session, SendRtpInfoManager.SessionStatus.SENDING, true));
        lenient().when(sessions.markStopCompleted(MEDIA_ID, SSRC, CALL_ID)).thenReturn(true);
        readyMediaNode(successAtAdvertisedPort());
        when(mediaNode.stopSendRtp(any(VideoMediaServer.class), any(SendRtpInfo.class))).thenReturn(false);

        assertFalse(service.terminate(session, false));

        verifyNoInteractions(ports, ssrcPool);
        verify(sessions, never()).removeExactLease(any(), any(), any(), any());
        assertTrue(scheduled.get() != null, "a bounded cleanup retry must be scheduled");
    }

    @Test
    void successfulStopWithCheckpointFailureRecoversWhenRetryProvesSenderAbsent() {
        SendRtpInfo session = session(false, false);
        session.setStatus(SendRtpInfoManager.SessionStatus.TERMINAL_SENDING.code());
        when(sessions.claimTermination(MEDIA_ID, SSRC, CALL_ID)).thenReturn(
                new SendRtpInfoManager.TerminationClaim(
                        session, SendRtpInfoManager.SessionStatus.SENDING, true),
                new SendRtpInfoManager.TerminationClaim(
                        session, SendRtpInfoManager.SessionStatus.SENDING, false));
        when(mediaNode.stopSendRtp(any(VideoMediaServer.class), any(SendRtpInfo.class)))
                .thenReturn(true, false);
        when(mediaNode.inspectSendRtp(any(VideoMediaServer.class), any(SendRtpInfo.class)))
                .thenReturn(MediaNodeService.OutboundSenderState.ABSENT);
        when(sessions.markStopCompleted(MEDIA_ID, SSRC, CALL_ID)).thenReturn(false, true);
        when(ports.release(MEDIA_ID, 32000, session)).thenReturn(true);
        when(sessions.markPortReleasePrepared(MEDIA_ID, SSRC, CALL_ID)).thenReturn(true);
        when(ports.commitRelease(MEDIA_ID, 32000, session)).thenReturn(true);
        when(ssrcPool.releaseOutboundSsrc(MEDIA_ID, SSRC, "lease-a", CALL_ID)).thenReturn(true);
        when(sessions.markSsrcReleasePrepared(MEDIA_ID, SSRC, CALL_ID)).thenReturn(true);
        when(ssrcPool.commitOutboundSsrcRelease(MEDIA_ID, SSRC, "lease-a", CALL_ID)).thenReturn(true);
        when(sessions.removeExactLease(MEDIA_ID, SSRC, CALL_ID, "lease-a")).thenReturn(true);
        readyMediaNode(successAtAdvertisedPort());

        assertFalse(service.terminate(session, false));
        assertTrue(service.terminate(session, false));

        verify(mediaNode, times(2)).stopSendRtp(any(VideoMediaServer.class), any(SendRtpInfo.class));
        verify(mediaNode).inspectSendRtp(any(VideoMediaServer.class), any(SendRtpInfo.class));
        verify(sessions).removeExactLease(MEDIA_ID, SSRC, CALL_ID, "lease-a");
    }

    @Test
    void partialCleanupFailureCanRetryWithoutReleasingAReplacement() {
        SendRtpInfo session = session(false, false);
        session.setStatus(SendRtpInfoManager.SessionStatus.TERMINAL_SENDING.code());
        when(sessions.claimTermination(MEDIA_ID, SSRC, CALL_ID)).thenReturn(
                new SendRtpInfoManager.TerminationClaim(
                        session, SendRtpInfoManager.SessionStatus.SENDING, true),
                new SendRtpInfoManager.TerminationClaim(
                        session, SendRtpInfoManager.SessionStatus.SENDING, false));
        when(sessions.markStopCompleted(MEDIA_ID, SSRC, CALL_ID)).thenAnswer(invocation -> {
            session.setStatus(SendRtpInfoManager.SessionStatus.TERMINAL_STOPPED.code());
            return true;
        });
        when(sessions.markPortReleasePrepared(MEDIA_ID, SSRC, CALL_ID)).thenAnswer(invocation -> {
            session.setStatus(SendRtpInfoManager.SessionStatus.PORT_RELEASE_PREPARED.code());
            return true;
        });
        when(sessions.markSsrcReleasePrepared(MEDIA_ID, SSRC, CALL_ID)).thenAnswer(invocation -> {
            session.setStatus(SendRtpInfoManager.SessionStatus.SSRC_RELEASE_PREPARED.code());
            return true;
        });
        readyMediaNode(MediaApiResult.success(new JSONObject()));
        when(mediaNode.stopSendRtp(any(VideoMediaServer.class), any(SendRtpInfo.class))).thenReturn(true);
        when(ports.release(MEDIA_ID, 32000, session)).thenReturn(true, true);
        // First commit makes the tombstone claimable. Before retry a replacement may claim it;
        // checkpoint status then makes false a safe "already committed/reassigned" result.
        when(ports.commitRelease(MEDIA_ID, 32000, session)).thenReturn(true, false);
        when(ssrcPool.releaseOutboundSsrc(MEDIA_ID, SSRC, "lease-a", CALL_ID))
                .thenThrow(new IllegalStateException("redis unavailable"))
                .thenReturn(true);
        when(ssrcPool.commitOutboundSsrcRelease(MEDIA_ID, SSRC, "lease-a", CALL_ID)).thenReturn(true);
        when(sessions.removeExactLease(MEDIA_ID, SSRC, CALL_ID, "lease-a")).thenReturn(true);

        assertFalse(service.terminate(session, false));
        assertTrue(service.terminate(session, false));

        var ordered = inOrder(mediaNode, ports, ssrcPool, sessions);
        ordered.verify(mediaNode).stopSendRtp(any(VideoMediaServer.class), any(SendRtpInfo.class));
        ordered.verify(sessions).markStopCompleted(MEDIA_ID, SSRC, CALL_ID);
        ordered.verify(ports).release(MEDIA_ID, 32000, session);
        ordered.verify(sessions).markPortReleasePrepared(MEDIA_ID, SSRC, CALL_ID);
        ordered.verify(ports).commitRelease(MEDIA_ID, 32000, session);
        ordered.verify(ssrcPool).releaseOutboundSsrc(MEDIA_ID, SSRC, "lease-a", CALL_ID);
        ordered.verify(ports).commitRelease(MEDIA_ID, 32000, session);
        ordered.verify(ssrcPool).releaseOutboundSsrc(MEDIA_ID, SSRC, "lease-a", CALL_ID);
        ordered.verify(sessions).markSsrcReleasePrepared(MEDIA_ID, SSRC, CALL_ID);
        ordered.verify(ssrcPool).commitOutboundSsrcRelease(MEDIA_ID, SSRC, "lease-a", CALL_ID);
        ordered.verify(sessions).removeExactLease(MEDIA_ID, SSRC, CALL_ID, "lease-a");
    }

    @Test
    void stoppedHookUsesOnlyMediaAndSsrcThenSkipsDatabaseAndStop() {
        SendRtpInfo session = session(false, false);
        session.setStatus(SendRtpInfoManager.SessionStatus.TERMINAL_SENDING.code());
        when(sessions.getBySsrc(MEDIA_ID, SSRC)).thenReturn(session);
        when(sessions.claimTermination(MEDIA_ID, SSRC, CALL_ID)).thenReturn(
                new SendRtpInfoManager.TerminationClaim(
                        session, SendRtpInfoManager.SessionStatus.SENDING, true));
        when(sessions.markStopCompleted(MEDIA_ID, SSRC, CALL_ID)).thenReturn(true);
        when(ports.release(MEDIA_ID, 32000, session)).thenReturn(true);
        when(sessions.markPortReleasePrepared(MEDIA_ID, SSRC, CALL_ID)).thenReturn(true);
        when(ports.commitRelease(MEDIA_ID, 32000, session)).thenReturn(true);
        when(ssrcPool.releaseOutboundSsrc(MEDIA_ID, SSRC, "lease-a", CALL_ID)).thenReturn(true);
        when(sessions.markSsrcReleasePrepared(MEDIA_ID, SSRC, CALL_ID)).thenReturn(true);
        when(ssrcPool.commitOutboundSsrcRelease(MEDIA_ID, SSRC, "lease-a", CALL_ID)).thenReturn(true);
        when(sessions.removeExactLease(MEDIA_ID, SSRC, CALL_ID, "lease-a")).thenReturn(true);

        assertFalse(service.handleSendRtpStopped(MEDIA_ID, SSRC, "wrong-app", "base-stream"));
        assertTrue(service.handleSendRtpStopped(MEDIA_ID, SSRC, "rtp", "base-stream"));

        verifyNoInteractions(mediaServers, mediaFactory, mediaNode);
        verify(sessions).removeExactLease(MEDIA_ID, SSRC, CALL_ID, "lease-a");
    }

    @Test
    void stoppedHookLookupFailureSchedulesContextSafeRetryThenCleansExactOwner() {
        SendRtpInfo session = session(false, false);
        session.setStatus(SendRtpInfoManager.SessionStatus.TERMINAL_SENDING.code());
        when(sessions.getBySsrc(MEDIA_ID, SSRC))
                .thenThrow(new IllegalStateException("redis unavailable"))
                .thenReturn(session, session);
        when(sessions.claimTermination(MEDIA_ID, SSRC, CALL_ID)).thenReturn(
                new SendRtpInfoManager.TerminationClaim(
                        session, SendRtpInfoManager.SessionStatus.SENDING, true));
        when(sessions.markStopCompleted(MEDIA_ID, SSRC, CALL_ID)).thenReturn(true);
        when(ports.release(MEDIA_ID, 32000, session)).thenReturn(true);
        when(sessions.markPortReleasePrepared(MEDIA_ID, SSRC, CALL_ID)).thenReturn(true);
        when(ports.commitRelease(MEDIA_ID, 32000, session)).thenReturn(true);
        when(ssrcPool.releaseOutboundSsrc(MEDIA_ID, SSRC, "lease-a", CALL_ID)).thenReturn(true);
        when(sessions.markSsrcReleasePrepared(MEDIA_ID, SSRC, CALL_ID)).thenReturn(true);
        when(ssrcPool.commitOutboundSsrcRelease(MEDIA_ID, SSRC, "lease-a", CALL_ID)).thenReturn(true);
        when(sessions.removeExactLease(MEDIA_ID, SSRC, CALL_ID, "lease-a")).thenReturn(true);

        assertFalse(service.handleSendRtpStopped(MEDIA_ID, SSRC, "rtp", "base-stream"));
        assertEquals(1, scheduleCount.get());

        scheduled.get().run();

        verify(sessions).removeExactLease(MEDIA_ID, SSRC, CALL_ID, "lease-a");
        verifyNoInteractions(mediaServers, mediaFactory, mediaNode);
    }

    @Test
    void lateStoppedHookCannotKillAnActiveReplacementWithTheSameTupleAndStream() {
        SendRtpInfo replacement = session(false, false);
        replacement.setStatus(SendRtpInfoManager.SessionStatus.SENDING.code());
        replacement.setResourceLeaseId("lease-replacement");
        when(sessions.getBySsrc(MEDIA_ID, SSRC)).thenReturn(replacement);
        readyMediaNode(successAtAdvertisedPort());
        when(mediaNode.inspectSendRtp(any(VideoMediaServer.class), eq(replacement)))
                .thenReturn(MediaNodeService.OutboundSenderState.ACTIVE);

        assertFalse(service.handleSendRtpStopped(
                MEDIA_ID, SSRC, "rtp", "base-stream"));

        verify(mediaNode).inspectSendRtp(any(VideoMediaServer.class), eq(replacement));
        verify(sessions, never()).claimTermination(any(), any(), any());
        verifyNoInteractions(ports, ssrcPool);
    }

    @Test
    void stoppedHookCleansCurrentSendingGenerationOnlyAfterProbeProvesItAbsent() {
        SendRtpInfo current = session(false, false);
        current.setStatus(SendRtpInfoManager.SessionStatus.SENDING.code());
        current.setResourceLeaseId("lease-current");
        when(sessions.getBySsrc(MEDIA_ID, SSRC)).thenReturn(current);
        readyMediaNode(successAtAdvertisedPort());
        when(mediaNode.inspectSendRtp(any(VideoMediaServer.class), eq(current)))
                .thenReturn(MediaNodeService.OutboundSenderState.ABSENT);
        when(sessions.claimTermination(MEDIA_ID, SSRC, CALL_ID)).thenAnswer(invocation -> {
            current.setStatus(SendRtpInfoManager.SessionStatus.TERMINAL_SENDING.code());
            return new SendRtpInfoManager.TerminationClaim(
                    current, SendRtpInfoManager.SessionStatus.SENDING, true);
        });
        when(sessions.markStopCompleted(MEDIA_ID, SSRC, CALL_ID)).thenAnswer(invocation -> {
            current.setStatus(SendRtpInfoManager.SessionStatus.TERMINAL_STOPPED.code());
            return true;
        });
        when(ports.release(MEDIA_ID, 32000, current)).thenReturn(true);
        when(sessions.markPortReleasePrepared(MEDIA_ID, SSRC, CALL_ID)).thenAnswer(invocation -> {
            current.setStatus(SendRtpInfoManager.SessionStatus.PORT_RELEASE_PREPARED.code());
            return true;
        });
        when(ports.commitRelease(MEDIA_ID, 32000, current)).thenReturn(true);
        when(ssrcPool.releaseOutboundSsrc(
                MEDIA_ID, SSRC, "lease-current", CALL_ID)).thenReturn(true);
        when(sessions.markSsrcReleasePrepared(MEDIA_ID, SSRC, CALL_ID)).thenAnswer(invocation -> {
            current.setStatus(SendRtpInfoManager.SessionStatus.SSRC_RELEASE_PREPARED.code());
            return true;
        });
        when(ssrcPool.commitOutboundSsrcRelease(
                MEDIA_ID, SSRC, "lease-current", CALL_ID)).thenReturn(true);
        when(sessions.removeExactLease(
                MEDIA_ID, SSRC, CALL_ID, "lease-current")).thenReturn(true);

        assertTrue(service.handleSendRtpStopped(
                MEDIA_ID, SSRC, "rtp", "base-stream"));

        verify(mediaNode, never()).stopSendRtp(
                any(VideoMediaServer.class), any(SendRtpInfo.class));
        verify(sessions).removeExactLease(MEDIA_ID, SSRC, CALL_ID, "lease-current");
    }

    @Test
    void stoppedHookLookupRetryDoesNotKillAnActiveReplacement() {
        SendRtpInfo replacement = session(false, false);
        replacement.setStatus(SendRtpInfoManager.SessionStatus.SENDING.code());
        replacement.setResourceLeaseId("lease-replacement");
        when(sessions.getBySsrc(MEDIA_ID, SSRC))
                .thenThrow(new IllegalStateException("redis unavailable"))
                .thenReturn(replacement, replacement);
        readyMediaNode(successAtAdvertisedPort());
        when(mediaNode.inspectSendRtp(any(VideoMediaServer.class), eq(replacement)))
                .thenReturn(MediaNodeService.OutboundSenderState.ACTIVE);

        assertFalse(service.handleSendRtpStopped(
                MEDIA_ID, SSRC, "rtp", "base-stream"));
        scheduled.get().run();

        verify(mediaNode).inspectSendRtp(any(VideoMediaServer.class), eq(replacement));
        verify(sessions, never()).claimTermination(any(), any(), any());
        verifyNoInteractions(ports, ssrcPool);
    }

    @Test
    void stoppedHookLookupRetryTreatsWaitAckReplacementAsStale() {
        SendRtpInfo replacement = session(false, false);
        replacement.setStatus(SendRtpInfoManager.SessionStatus.WAIT_ACK.code());
        replacement.setResourceLeaseId("lease-replacement");
        when(sessions.getBySsrc(MEDIA_ID, SSRC))
                .thenThrow(new IllegalStateException("redis unavailable"))
                .thenReturn(replacement, replacement);

        assertFalse(service.handleSendRtpStopped(
                MEDIA_ID, SSRC, "rtp", "base-stream"));
        scheduled.get().run();

        verify(sessions, never()).claimTermination(any(), any(), any());
        verifyNoInteractions(mediaServers, mediaFactory, mediaNode, ports, ssrcPool);
    }

    @Test
    void scopedSchedulerContextRestoresThreadLocalAndMdcAcrossTenantsAndExceptions() {
        ContextUtil.remove();
        MDC.clear();
        ContextUtil.setTenantId(11L);
        ContextUtil.setCurrentCompanyId(111L);
        ContextUtil.setCurrentDeptId(111L);
        ContextUtil.setLogTraceId("trace-a");
        Map<String, String> tenantA = new HashMap<>(ContextUtil.getLocalMap());

        ContextUtil.remove();
        MDC.clear();
        ContextUtil.setTenantId(22L);
        ContextUtil.setCurrentCompanyId(222L);
        ContextUtil.setCurrentDeptId(222L);
        ContextUtil.setLogTraceId("trace-b");
        Map<String, String> tenantB = new HashMap<>(ContextUtil.getLocalMap());

        ContextUtil.remove();
        MDC.clear();
        ContextUtil.setTenantId(99L);
        ContextUtil.setCurrentCompanyId(999L);
        MDC.put("worker-only", "preserve-me");
        Map<String, String> previousContext = new HashMap<>(ContextUtil.getLocalMap());
        Map<String, String> previousMdc = new HashMap<>(MDC.getCopyOfContextMap());

        assertThrows(IllegalStateException.class, () -> service.withContext(tenantA, () -> {
            assertEquals(11L, ContextUtil.getTenantId());
            assertEquals("11", MDC.get(ContextConstants.TENANT_ID_HEADER));
            MDC.put("leak", "tenant-a");
            throw new IllegalStateException("synthetic action failure");
        }));
        assertEquals(previousContext, new HashMap<>(ContextUtil.getLocalMap()));
        assertEquals(previousMdc, MDC.getCopyOfContextMap());

        service.withContext(tenantB, () -> {
            assertEquals(22L, ContextUtil.getTenantId());
            assertEquals("22", MDC.get(ContextConstants.TENANT_ID_HEADER));
            assertEquals(null, MDC.get("leak"));
        });
        assertEquals(previousContext, new HashMap<>(ContextUtil.getLocalMap()));
        assertEquals(previousMdc, MDC.getCopyOfContextMap());
    }

    @Test
    void uncertain200FailureStopsAConcurrentAckStartedSenderBeforeLeaseRelease() {
        SendRtpInfo session = session(false, false);
        session.setStatus(SendRtpInfoManager.SessionStatus.TERMINAL_SENDING.code());
        when(sessions.claimTermination(MEDIA_ID, SSRC, CALL_ID)).thenReturn(
                new SendRtpInfoManager.TerminationClaim(
                        session, SendRtpInfoManager.SessionStatus.SENDING, true));
        when(sessions.markStopCompleted(MEDIA_ID, SSRC, CALL_ID)).thenAnswer(invocation -> {
            session.setStatus(SendRtpInfoManager.SessionStatus.TERMINAL_STOPPED.code());
            return true;
        });
        when(sessions.markPortReleasePrepared(MEDIA_ID, SSRC, CALL_ID)).thenAnswer(invocation -> {
            session.setStatus(SendRtpInfoManager.SessionStatus.PORT_RELEASE_PREPARED.code());
            return true;
        });
        when(sessions.markSsrcReleasePrepared(MEDIA_ID, SSRC, CALL_ID)).thenAnswer(invocation -> {
            session.setStatus(SendRtpInfoManager.SessionStatus.SSRC_RELEASE_PREPARED.code());
            return true;
        });
        readyMediaNode(MediaApiResult.success(new JSONObject()));
        when(mediaNode.stopSendRtp(any(VideoMediaServer.class), any(SendRtpInfo.class))).thenReturn(true);
        when(ports.release(MEDIA_ID, 32000, session)).thenReturn(true);
        when(ports.commitRelease(MEDIA_ID, 32000, session)).thenReturn(true);
        when(ssrcPool.releaseOutboundSsrc(MEDIA_ID, SSRC, "lease-a", CALL_ID)).thenReturn(true);
        when(ssrcPool.commitOutboundSsrcRelease(MEDIA_ID, SSRC, "lease-a", CALL_ID)).thenReturn(true);
        when(sessions.removeExactLease(MEDIA_ID, SSRC, CALL_ID, "lease-a")).thenReturn(true);

        assertTrue(service.terminateBeforeStart(session));

        var ordered = inOrder(mediaNode, ports, ssrcPool, sessions);
        ordered.verify(mediaNode).stopSendRtp(any(VideoMediaServer.class), any(SendRtpInfo.class));
        ordered.verify(ports).release(MEDIA_ID, 32000, session);
        ordered.verify(ssrcPool).releaseOutboundSsrc(MEDIA_ID, SSRC, "lease-a", CALL_ID);
        ordered.verify(sessions).removeExactLease(MEDIA_ID, SSRC, CALL_ID, "lease-a");
    }

    @Test
    void portPrepareOwnerCasFailureRetainsTerminalAndNeverTouchesSsrc() {
        SendRtpInfo session = session(false, false);
        session.setStatus(SendRtpInfoManager.SessionStatus.TERMINAL.code());
        when(sessions.claimTermination(MEDIA_ID, SSRC, CALL_ID)).thenReturn(
                new SendRtpInfoManager.TerminationClaim(
                        session, SendRtpInfoManager.SessionStatus.WAIT_ACK, false));
        when(ports.release(MEDIA_ID, 32000, session)).thenReturn(false);

        assertFalse(service.terminate(session, true));

        verifyNoInteractions(ssrcPool);
        verify(sessions, never()).removeExactLease(any(), any(), any(), any());
    }

    @Test
    void lateCleanupCannotClaimAReplacementWithReusedTupleAndCallIdButNewTags() {
        SendRtpInfo old = session(false, false);
        SendRtpInfo replacement = session(false, false);
        replacement.setFromTag("new-remote-tag");
        replacement.setToTag("new-local-tag");
        when(sessions.getBySsrc(MEDIA_ID, SSRC)).thenReturn(replacement);

        assertFalse(service.terminate(old, true));

        verify(sessions, never()).claimTermination(any(), any(), any());
        verifyNoInteractions(ports, ssrcPool);
    }

    @Test
    void cleanupLockFailureIsConvertedToRetryAndNeverEscapesTheCaller() {
        SendRtpInfo session = session(false, false);
        OutboundRtpSessionService lockFailing = new OutboundRtpSessionService(
                sessions, ports, ssrcPool, mediaServers, mediaFactory, platforms, registrations,
                cascadeCommander, channelAuthorization, leaseCoordinator,
                new OutboundRtpSessionService.CleanupLockRunner() {
                    @Override
                    public <T> T withLock(SendRtpInfo ignored, Supplier<T> action) {
                        throw new IllegalStateException("lock backend unavailable");
                    }
                },
                (task, delay) -> scheduleCount.incrementAndGet(), Duration.ofSeconds(20));

        assertFalse(assertDoesNotThrow(() -> lockFailing.terminate(session, true)));
        assertEquals(1, scheduleCount.get());
        verifyNoInteractions(ports, ssrcPool);
    }

    @Test
    void cleanupRetrySchedulerRejectionIsContainedAndTerminalCredentialsRemain() {
        SendRtpInfo session = session(false, false);
        OutboundRtpSessionService rejectingScheduler = new OutboundRtpSessionService(
                sessions, ports, ssrcPool, mediaServers, mediaFactory, platforms, registrations,
                cascadeCommander, channelAuthorization, leaseCoordinator,
                new OutboundRtpSessionService.CleanupLockRunner() {
                    @Override
                    public <T> T withLock(SendRtpInfo ignored, Supplier<T> action) {
                        return null;
                    }
                },
                (task, delay) -> { throw new IllegalStateException("scheduler stopped"); },
                Duration.ofSeconds(20));

        assertFalse(assertDoesNotThrow(() -> rejectingScheduler.terminate(session, true)));
        verify(sessions, never()).removeExactLease(any(), any(), any(), any());
    }

    @Test
    void byeCannotTerminateBetweenAckTransitionAndTypedStartThenAllowALateStart() throws Exception {
        SendRtpInfo session = session(false, false);
        ReentrantLock operationLock = new ReentrantLock();
        AtomicInteger lockCalls = new AtomicInteger();
        CountDownLatch byeWaitingForLock = new CountDownLatch(1);
        CountDownLatch startEntered = new CountDownLatch(1);
        CountDownLatch allowStartReturn = new CountDownLatch(1);
        OutboundRtpSessionService serialized = new OutboundRtpSessionService(
                sessions, ports, ssrcPool, mediaServers, mediaFactory, platforms, registrations,
                cascadeCommander, channelAuthorization, leaseCoordinator,
                new OutboundRtpSessionService.CleanupLockRunner() {
                    @Override
                    public <T> T withLock(SendRtpInfo ignored, Supplier<T> action) {
                        if (lockCalls.incrementAndGet() > 1) {
                            byeWaitingForLock.countDown();
                        }
                        operationLock.lock();
                        try {
                            return action.get();
                        } finally {
                            operationLock.unlock();
                        }
                    }
                },
                (task, delay) -> scheduled.set(task), Duration.ofSeconds(20));
        when(sessions.getByCallId(CALL_ID)).thenReturn(session);
        when(sessions.claimTermination(MEDIA_ID, SSRC, CALL_ID)).thenAnswer(invocation -> {
            session.setStatus(SendRtpInfoManager.SessionStatus.TERMINAL_SENDING.code());
            return new SendRtpInfoManager.TerminationClaim(
                    session, SendRtpInfoManager.SessionStatus.SENDING, true);
        });
        when(sessions.markStopCompleted(MEDIA_ID, SSRC, CALL_ID)).thenAnswer(invocation -> {
            session.setStatus(SendRtpInfoManager.SessionStatus.TERMINAL_STOPPED.code());
            return true;
        });
        when(sessions.markPortReleasePrepared(MEDIA_ID, SSRC, CALL_ID)).thenAnswer(invocation -> {
            session.setStatus(SendRtpInfoManager.SessionStatus.PORT_RELEASE_PREPARED.code());
            return true;
        });
        when(sessions.markSsrcReleasePrepared(MEDIA_ID, SSRC, CALL_ID)).thenAnswer(invocation -> {
            session.setStatus(SendRtpInfoManager.SessionStatus.SSRC_RELEASE_PREPARED.code());
            return true;
        });
        when(sessions.removeExactLease(MEDIA_ID, SSRC, CALL_ID, "lease-a")).thenReturn(true);
        when(ports.release(MEDIA_ID, 32000, session)).thenReturn(true);
        when(ports.commitRelease(MEDIA_ID, 32000, session)).thenReturn(true);
        when(ssrcPool.releaseOutboundSsrc(MEDIA_ID, SSRC, "lease-a", CALL_ID)).thenReturn(true);
        when(ssrcPool.commitOutboundSsrcRelease(MEDIA_ID, SSRC, "lease-a", CALL_ID)).thenReturn(true);
        registeredPlatform();
        readyMediaNode(MediaApiResult.success(new JSONObject()));
        when(mediaNode.startSendRtp(any(VideoMediaServer.class), any(SendRtpInfo.class)))
                .thenAnswer(invocation -> {
                    startEntered.countDown();
                    assertTrue(allowStartReturn.await(2, TimeUnit.SECONDS));
                    return successAtAdvertisedPort();
                });
        when(mediaNode.stopSendRtp(any(VideoMediaServer.class), any(SendRtpInfo.class))).thenReturn(true);
        SIPRequest ack = request(CALL_ID, PLATFORM_ID, "remote-tag", "local-tag", LOCAL_ID,
                "198.51.100.27");
        SIPRequest bye = request(CALL_ID, PLATFORM_ID, "remote-tag", "local-tag", LOCAL_ID,
                "198.51.100.27", Request.BYE, 2L);
        when(sessions.advanceRemoteDialogCseq(MEDIA_ID, SSRC, CALL_ID, 2L)).thenReturn(true);

        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<OutboundRtpSessionService.AckOutcome> ackFuture = executor.submit(() ->
                    withRequestContext(() -> serialized.handleAck(ack)));
            assertTrue(startEntered.await(2, TimeUnit.SECONDS));
            Future<OutboundRtpSessionService.ByeOutcome> byeFuture = executor.submit(() ->
                    withRequestContext(() -> serialized.handleRemoteBye(bye)));
            assertTrue(byeWaitingForLock.await(2, TimeUnit.SECONDS));
            verify(sessions, never()).claimTermination(MEDIA_ID, SSRC, CALL_ID);

            allowStartReturn.countDown();

            assertEquals(OutboundRtpSessionService.AckOutcome.STARTED, ackFuture.get(2, TimeUnit.SECONDS));
            assertEquals(OutboundRtpSessionService.ByeOutcome.HANDLED, byeFuture.get(2, TimeUnit.SECONDS));
            var ordered = inOrder(sessions, mediaNode);
            ordered.verify(sessions).claimStarting(eq(MEDIA_ID), eq(SSRC), eq(CALL_ID),
                    org.mockito.ArgumentMatchers.anyString(),
                    org.mockito.ArgumentMatchers.anyLong());
            ordered.verify(mediaNode).startSendRtp(any(VideoMediaServer.class), any(SendRtpInfo.class));
            ordered.verify(sessions).markSending(eq(MEDIA_ID), eq(SSRC), eq(CALL_ID),
                    org.mockito.ArgumentMatchers.anyString());
            ordered.verify(sessions).claimTermination(MEDIA_ID, SSRC, CALL_ID);
            ordered.verify(mediaNode).stopSendRtp(any(VideoMediaServer.class), any(SendRtpInfo.class));
        } finally {
            allowStartReturn.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void retransmitResponseAndTerminationShareTheSameTupleOperationLock() throws Exception {
        SendRtpInfo session = session(false, false);
        ReentrantLock operationLock = new ReentrantLock();
        CountDownLatch responseEntered = new CountDownLatch(1);
        CountDownLatch allowResponse = new CountDownLatch(1);
        CountDownLatch cleanupWaiting = new CountDownLatch(1);
        AtomicInteger lockCalls = new AtomicInteger();
        OutboundRtpSessionService serialized = new OutboundRtpSessionService(
                sessions, ports, ssrcPool, mediaServers, mediaFactory, platforms, registrations,
                cascadeCommander, channelAuthorization, leaseCoordinator,
                new OutboundRtpSessionService.CleanupLockRunner() {
                    @Override
                    public <T> T withLock(SendRtpInfo ignored, Supplier<T> action) {
                        if (lockCalls.incrementAndGet() > 1) {
                            cleanupWaiting.countDown();
                        }
                        operationLock.lock();
                        try {
                            return action.get();
                        } finally {
                            operationLock.unlock();
                        }
                    }
                },
                (task, delay) -> scheduled.set(task), Duration.ofSeconds(20));
        when(sessions.getBySsrc(MEDIA_ID, SSRC)).thenReturn(session);
        when(sessions.claimTermination(MEDIA_ID, SSRC, CALL_ID)).thenAnswer(invocation -> {
            session.setStatus(SendRtpInfoManager.SessionStatus.TERMINAL.code());
            return new SendRtpInfoManager.TerminationClaim(
                    session, SendRtpInfoManager.SessionStatus.WAIT_ACK, true);
        });
        when(ports.release(MEDIA_ID, 32000, session)).thenReturn(true);
        when(sessions.markPortReleasePrepared(MEDIA_ID, SSRC, CALL_ID)).thenAnswer(invocation -> {
            session.setStatus(SendRtpInfoManager.SessionStatus.PORT_RELEASE_PREPARED.code());
            return true;
        });
        when(ports.commitRelease(MEDIA_ID, 32000, session)).thenReturn(true);
        when(ssrcPool.releaseOutboundSsrc(MEDIA_ID, SSRC, "lease-a", CALL_ID)).thenReturn(true);
        when(sessions.markSsrcReleasePrepared(MEDIA_ID, SSRC, CALL_ID)).thenAnswer(invocation -> {
            session.setStatus(SendRtpInfoManager.SessionStatus.SSRC_RELEASE_PREPARED.code());
            return true;
        });
        when(ssrcPool.commitOutboundSsrcRelease(MEDIA_ID, SSRC, "lease-a", CALL_ID)).thenReturn(true);
        when(sessions.removeExactLease(MEDIA_ID, SSRC, CALL_ID, "lease-a")).thenReturn(true);

        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<Boolean> response = executor.submit(() -> withRequestContext(() -> {
                try {
                    return serialized.withLiveSession(session, live -> {
                        responseEntered.countDown();
                        assertTrue(allowResponse.await(2, TimeUnit.SECONDS));
                    });
                } catch (Exception failure) {
                    throw new IllegalStateException(failure);
                }
            }));
            assertTrue(responseEntered.await(2, TimeUnit.SECONDS));
            Future<Boolean> cleanup = executor.submit(() ->
                    withRequestContext(() -> serialized.terminate(session, true)));
            assertTrue(cleanupWaiting.await(2, TimeUnit.SECONDS));
            verify(sessions, never()).claimTermination(MEDIA_ID, SSRC, CALL_ID);

            allowResponse.countDown();
            assertTrue(response.get(2, TimeUnit.SECONDS));
            assertTrue(cleanup.get(2, TimeUnit.SECONDS));
            var ordered = inOrder(sessions);
            ordered.verify(sessions, times(2)).getBySsrc(MEDIA_ID, SSRC);
            ordered.verify(sessions).claimTermination(MEDIA_ID, SSRC, CALL_ID);
        } finally {
            allowResponse.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void waitAckTimeoutUsesTheNarrowAtomicClaimAndCannotTouchSending() {
        SendRtpInfo session = session(false, false);
        service.scheduleWaitAckTimeout(session);
        when(sessions.claimWaitAckTimeout(MEDIA_ID, SSRC, CALL_ID)).thenReturn(null);
        session.setStatus(SendRtpInfoManager.SessionStatus.SENDING.code());
        when(sessions.getBySsrc(MEDIA_ID, SSRC)).thenReturn(session);

        scheduled.get().run();

        verify(sessions).claimWaitAckTimeout(MEDIA_ID, SSRC, CALL_ID);
        verifyNoInteractions(ports, ssrcPool);
        assertEquals(1, scheduleCount.get(), "SENDING makes the timeout not applicable");
    }

    @Test
    void deadlineSchedulerOnlyDispatchesAndNeverRunsMediaCleanupOnItsOwnThread() {
        AtomicReference<Runnable> timerTask = new AtomicReference<>();
        AtomicReference<Runnable> workerTask = new AtomicReference<>();
        OutboundRtpSessionService separated = new OutboundRtpSessionService(
                sessions, ports, ssrcPool, mediaServers, mediaFactory, platforms, registrations,
                cascadeCommander, channelAuthorization, leaseCoordinator,
                new OutboundRtpSessionService.CleanupLockRunner() {
                    @Override
                    public <T> T withLock(SendRtpInfo ignored, Supplier<T> action) {
                        return action.get();
                    }
                },
                (task, delay) -> timerTask.set(task), Duration.ofSeconds(20),
                Duration.ofSeconds(90), workerTask::set);
        SendRtpInfo session = session(false, false);
        when(sessions.claimWaitAckTimeout(MEDIA_ID, SSRC, CALL_ID)).thenReturn(null);
        session.setStatus(SendRtpInfoManager.SessionStatus.SENDING.code());
        when(sessions.getBySsrc(MEDIA_ID, SSRC)).thenReturn(session);

        separated.scheduleWaitAckTimeout(session);
        timerTask.get().run();

        verify(sessions, never()).claimWaitAckTimeout(any(), any(), any());
        assertTrue(workerTask.get() != null);

        workerTask.get().run();
        verify(sessions).claimWaitAckTimeout(MEDIA_ID, SSRC, CALL_ID);
    }

    @Test
    void reconstructedServiceRecoversAnExpiredDurableWaitAckSession() {
        SendRtpInfo session = session(false, false);
        session.setAckDeadlineEpochMillis(System.currentTimeMillis() - 1L);
        when(sessions.scanCurrentTenantSessionsPage(32)).thenReturn(java.util.List.of(session));
        when(sessions.claimWaitAckTimeout(MEDIA_ID, SSRC, CALL_ID)).thenAnswer(invocation -> {
            session.setStatus(SendRtpInfoManager.SessionStatus.TERMINAL.code());
            return new SendRtpInfoManager.TerminationClaim(
                    session, SendRtpInfoManager.SessionStatus.WAIT_ACK, true);
        });
        when(ports.release(MEDIA_ID, 32000, session)).thenReturn(true);
        when(sessions.markPortReleasePrepared(MEDIA_ID, SSRC, CALL_ID)).thenAnswer(invocation -> {
            session.setStatus(SendRtpInfoManager.SessionStatus.PORT_RELEASE_PREPARED.code());
            return true;
        });
        when(ports.commitRelease(MEDIA_ID, 32000, session)).thenReturn(true);
        when(ssrcPool.releaseOutboundSsrc(MEDIA_ID, SSRC, "lease-a", CALL_ID)).thenReturn(true);
        when(sessions.markSsrcReleasePrepared(MEDIA_ID, SSRC, CALL_ID)).thenAnswer(invocation -> {
            session.setStatus(SendRtpInfoManager.SessionStatus.SSRC_RELEASE_PREPARED.code());
            return true;
        });
        when(ssrcPool.commitOutboundSsrcRelease(MEDIA_ID, SSRC, "lease-a", CALL_ID)).thenReturn(true);
        when(sessions.removeExactLease(MEDIA_ID, SSRC, CALL_ID, "lease-a")).thenReturn(true);

        assertEquals(1, service.recoverCurrentTenantSessions());

        verify(sessions).claimWaitAckTimeout(MEDIA_ID, SSRC, CALL_ID);
        verify(sessions).removeExactLease(MEDIA_ID, SSRC, CALL_ID, "lease-a");
    }

    @Test
    void sessionBatchCursorRotatesPastInvalidFrontPage() {
        List<SendRtpInfo> durable = new ArrayList<>();
        for (int index = 0; index < 40; index++) {
            // 组织标识不再参与恢复筛选，改用 null 条目构造"整个首页都不可恢复"的翻页场景。
            if (index < 39) {
                durable.add(null);
                continue;
            }
            SendRtpInfo entry = new SendRtpInfo();
            entry.setMediaIdentification(String.format("media-%02d", index));
            entry.setSsrc(String.format("%010d", index + 1));
            entry.setCallId(String.format("call-%02d", index));
            entry.setStatus(SendRtpInfoManager.SessionStatus.WAIT_ACK.code());
            entry.setAckDeadlineEpochMillis(System.currentTimeMillis() + 60_000L);
            durable.add(entry);
        }
        when(sessions.scanCurrentTenantSessionsPage(32)).thenReturn(
                durable.subList(0, 32), durable.subList(32, durable.size()));

        assertEquals(0, service.recoverCurrentTenantSessions());
        assertEquals(1, service.recoverCurrentTenantSessions());

        assertEquals(1, scheduleCount.get());
    }

    @Test
    void oneBrokenDurableSessionCannotStarveTheNextSessionInTheSameTenant() {
        AtomicInteger schedules = new AtomicInteger();
        OutboundRtpSessionService isolating = new OutboundRtpSessionService(
                sessions, ports, ssrcPool, mediaServers, mediaFactory, platforms, registrations,
                cascadeCommander, channelAuthorization, leaseCoordinator,
                new OutboundRtpSessionService.CleanupLockRunner() {
                    @Override
                    public <T> T withLock(SendRtpInfo ignored, Supplier<T> action) {
                        return action.get();
                    }
                },
                (task, delay) -> {
                    if (schedules.incrementAndGet() == 1) {
                        throw new IllegalStateException("synthetic scheduler failure");
                    }
                }, Duration.ofSeconds(20));
        SendRtpInfo broken = session(false, false);
        broken.setUpdatedAtEpochMillis(1L);
        broken.setAckDeadlineEpochMillis(System.currentTimeMillis() + 60_000L);
        SendRtpInfo healthy = session(false, false);
        healthy.setSsrc("0123400002");
        healthy.setCallId("cascade-call-2");
        healthy.setUpdatedAtEpochMillis(2L);
        healthy.setAckDeadlineEpochMillis(System.currentTimeMillis() + 60_000L);
        when(sessions.scanCurrentTenantSessionsPage(32)).thenReturn(
                java.util.List.of(broken, healthy));

        assertEquals(2, isolating.recoverCurrentTenantSessions());

        assertEquals(2, schedules.get(), "the second session must still arm its deadline");
    }

    @Test
    void reconstructedServiceProbesExpiredStartingAndCheckpointsActiveSender() {
        SendRtpInfo session = session(false, false);
        session.setStatus(SendRtpInfoManager.SessionStatus.STARTING.code());
        session.setStartAttemptId("attempt-a");
        session.setStartDeadlineEpochMillis(System.currentTimeMillis() - 1L);
        when(sessions.scanCurrentTenantSessionsPage(32)).thenReturn(java.util.List.of(session));
        readyMediaNode(successAtAdvertisedPort());
        registeredPlatform();
        when(mediaNode.inspectSendRtp(any(VideoMediaServer.class), any(SendRtpInfo.class)))
                .thenReturn(MediaNodeService.OutboundSenderState.ACTIVE);
        when(sessions.markSending(MEDIA_ID, SSRC, CALL_ID, "attempt-a")).thenReturn(true);

        assertEquals(1, service.recoverCurrentTenantSessions());

        verify(sessions).markSending(MEDIA_ID, SSRC, CALL_ID, "attempt-a");
        verify(mediaNode, never()).stopSendRtp(
                any(VideoMediaServer.class), any(SendRtpInfo.class));
        verifyNoInteractions(ports, ssrcPool);
    }

    @Test
    void reconstructedServiceClosesExpiredStartingWhenExactSenderIsAbsent() {
        SendRtpInfo session = session(false, false);
        session.setStatus(SendRtpInfoManager.SessionStatus.STARTING.code());
        session.setStartAttemptId("attempt-a");
        session.setStartDeadlineEpochMillis(System.currentTimeMillis() - 1L);
        when(sessions.scanCurrentTenantSessionsPage(32)).thenReturn(java.util.List.of(session));
        readyMediaNode(successAtAdvertisedPort());
        when(mediaNode.inspectSendRtp(any(VideoMediaServer.class), any(SendRtpInfo.class)))
                .thenReturn(MediaNodeService.OutboundSenderState.ABSENT);
        registeredPlatform();
        when(sessions.claimTermination(MEDIA_ID, SSRC, CALL_ID)).thenAnswer(invocation -> {
            session.setStatus(SendRtpInfoManager.SessionStatus.TERMINAL_SENDING.code());
            return new SendRtpInfoManager.TerminationClaim(
                    session, SendRtpInfoManager.SessionStatus.STARTING, true);
        });
        when(sessions.markStopCompleted(MEDIA_ID, SSRC, CALL_ID)).thenAnswer(invocation -> {
            session.setStatus(SendRtpInfoManager.SessionStatus.TERMINAL_STOPPED.code());
            return true;
        });
        when(ports.release(MEDIA_ID, 32000, session)).thenReturn(true);
        when(sessions.markPortReleasePrepared(MEDIA_ID, SSRC, CALL_ID)).thenAnswer(invocation -> {
            session.setStatus(SendRtpInfoManager.SessionStatus.PORT_RELEASE_PREPARED.code());
            return true;
        });
        when(ports.commitRelease(MEDIA_ID, 32000, session)).thenReturn(true);
        when(ssrcPool.releaseOutboundSsrc(MEDIA_ID, SSRC, "lease-a", CALL_ID)).thenReturn(true);
        when(sessions.markSsrcReleasePrepared(MEDIA_ID, SSRC, CALL_ID)).thenAnswer(invocation -> {
            session.setStatus(SendRtpInfoManager.SessionStatus.SSRC_RELEASE_PREPARED.code());
            return true;
        });
        when(ssrcPool.commitOutboundSsrcRelease(MEDIA_ID, SSRC, "lease-a", CALL_ID)).thenReturn(true);
        when(sessions.removeExactLease(MEDIA_ID, SSRC, CALL_ID, "lease-a")).thenReturn(true);

        assertEquals(1, service.recoverCurrentTenantSessions());

        verify(cascadeCommander).byeAcceptedInvite(any(VideoPlatform.class), eq(session));
        verify(mediaNode, never()).stopSendRtp(
                any(VideoMediaServer.class), any(SendRtpInfo.class));
        verify(sessions).removeExactLease(MEDIA_ID, SSRC, CALL_ID, "lease-a");
    }

    @Test
    void reconstructedStartingDoesNotRestoreActiveSenderAfterAssignmentWasRevoked() {
        SendRtpInfo session = session(false, false);
        session.setStatus(SendRtpInfoManager.SessionStatus.STARTING.code());
        session.setStartAttemptId("attempt-a");
        session.setStartDeadlineEpochMillis(System.currentTimeMillis() - 1L);
        when(sessions.scanCurrentTenantSessionsPage(32)).thenReturn(java.util.List.of(session));
        readyMediaNode(successAtAdvertisedPort());
        registeredPlatform();
        when(mediaNode.inspectSendRtp(any(VideoMediaServer.class), any(SendRtpInfo.class)))
                .thenReturn(MediaNodeService.OutboundSenderState.ACTIVE);
        when(channelAuthorization.requireUnique(any(), any()))
                .thenThrow(new SuperiorChannelAuthorizationService.AuthorizationException(
                        "assignment revoked"));
        stubCompleteSendingCleanup(session, SendRtpInfoManager.SessionStatus.STARTING);

        assertEquals(1, service.recoverCurrentTenantSessions());

        verify(sessions, never()).markSending(any(), any(), any(), any());
        verify(mediaNode).stopSendRtp(any(VideoMediaServer.class), eq(session));
        verify(sessions).removeExactLease(MEDIA_ID, SSRC, CALL_ID, "lease-a");
    }

    @Test
    void revokedStartingWithUncertainStopRetriesStopBeforeReleasingLeases() {
        assertRevokedRecoveryRetriesStop(true);
    }

    @Test
    void durableSendingSessionIsNeverCleanedByAnExpiredWaitAckDeadline() {
        SendRtpInfo session = session(false, false);
        session.setStatus(SendRtpInfoManager.SessionStatus.SENDING.code());
        session.setAckDeadlineEpochMillis(System.currentTimeMillis() - 60_000L);
        session.setUpdatedAtEpochMillis(System.currentTimeMillis());
        when(sessions.scanCurrentTenantSessionsPage(32)).thenReturn(java.util.List.of(session));

        assertEquals(1, service.recoverCurrentTenantSessions());

        verify(sessions, never()).claimWaitAckTimeout(any(), any(), any());
        verifyNoInteractions(ports, ssrcPool, mediaFactory);
    }

    @Test
    void staleDurableSendingSessionIsCleanedWhenExactSenderIsAbsent() {
        SendRtpInfo session = session(false, false);
        session.setStatus(SendRtpInfoManager.SessionStatus.SENDING.code());
        session.setUpdatedAtEpochMillis(System.currentTimeMillis() - 120_000L);
        when(sessions.scanCurrentTenantSessionsPage(32)).thenReturn(java.util.List.of(session));
        readyMediaNode(successAtAdvertisedPort());
        registeredPlatform();
        when(mediaNode.inspectSendRtp(any(VideoMediaServer.class), any(SendRtpInfo.class)))
                .thenReturn(MediaNodeService.OutboundSenderState.ABSENT);
        when(sessions.claimTermination(MEDIA_ID, SSRC, CALL_ID)).thenAnswer(invocation -> {
            session.setStatus(SendRtpInfoManager.SessionStatus.TERMINAL_SENDING.code());
            return new SendRtpInfoManager.TerminationClaim(
                    session, SendRtpInfoManager.SessionStatus.SENDING, true);
        });
        when(sessions.markStopCompleted(MEDIA_ID, SSRC, CALL_ID)).thenAnswer(invocation -> {
            session.setStatus(SendRtpInfoManager.SessionStatus.TERMINAL_STOPPED.code());
            return true;
        });
        when(ports.release(MEDIA_ID, 32000, session)).thenReturn(true);
        when(sessions.markPortReleasePrepared(MEDIA_ID, SSRC, CALL_ID)).thenAnswer(invocation -> {
            session.setStatus(SendRtpInfoManager.SessionStatus.PORT_RELEASE_PREPARED.code());
            return true;
        });
        when(ports.commitRelease(MEDIA_ID, 32000, session)).thenReturn(true);
        when(ssrcPool.releaseOutboundSsrc(MEDIA_ID, SSRC, "lease-a", CALL_ID)).thenReturn(true);
        when(sessions.markSsrcReleasePrepared(MEDIA_ID, SSRC, CALL_ID)).thenAnswer(invocation -> {
            session.setStatus(SendRtpInfoManager.SessionStatus.SSRC_RELEASE_PREPARED.code());
            return true;
        });
        when(ssrcPool.commitOutboundSsrcRelease(MEDIA_ID, SSRC, "lease-a", CALL_ID)).thenReturn(true);
        when(sessions.removeExactLease(MEDIA_ID, SSRC, CALL_ID, "lease-a")).thenReturn(true);

        assertEquals(1, service.recoverCurrentTenantSessions());

        verify(mediaNode).inspectSendRtp(any(VideoMediaServer.class), eq(session));
        verify(mediaNode, never()).stopSendRtp(
                any(VideoMediaServer.class), any(SendRtpInfo.class));
        verify(sessions).removeExactLease(MEDIA_ID, SSRC, CALL_ID, "lease-a");
    }

    @Test
    void staleDurableSendingSessionStopsWhenAssignmentWasRevoked() {
        SendRtpInfo session = session(false, false);
        session.setStatus(SendRtpInfoManager.SessionStatus.SENDING.code());
        session.setUpdatedAtEpochMillis(System.currentTimeMillis() - 120_000L);
        when(sessions.scanCurrentTenantSessionsPage(32)).thenReturn(java.util.List.of(session));
        readyMediaNode(successAtAdvertisedPort());
        registeredPlatform();
        when(channelAuthorization.requireUnique(any(), any()))
                .thenThrow(new SuperiorChannelAuthorizationService.AuthorizationException(
                        "assignment revoked"));
        stubCompleteSendingCleanup(session, SendRtpInfoManager.SessionStatus.SENDING);

        assertEquals(1, service.recoverCurrentTenantSessions());

        verify(mediaNode).stopSendRtp(any(VideoMediaServer.class), eq(session));
        verify(mediaNode, never()).inspectSendRtp(any(), any());
        verify(sessions).removeExactLease(MEDIA_ID, SSRC, CALL_ID, "lease-a");
    }

    @Test
    void revokedSendingWithUncertainStopRetriesStopBeforeReleasingLeases() {
        assertRevokedRecoveryRetriesStop(false);
    }

    @Test
    void timeoutClaimedTerminalSchedulesBoundedRetryAfterPrepareFailure() {
        SendRtpInfo session = session(false, false);
        session.setStatus(SendRtpInfoManager.SessionStatus.TERMINAL.code());
        service.scheduleWaitAckTimeout(session);
        when(sessions.claimWaitAckTimeout(MEDIA_ID, SSRC, CALL_ID)).thenReturn(
                new SendRtpInfoManager.TerminationClaim(
                        session, SendRtpInfoManager.SessionStatus.WAIT_ACK, true));
        when(ports.release(MEDIA_ID, 32000, session))
                .thenThrow(new IllegalStateException("redis unavailable"));
        when(sessions.getBySsrc(MEDIA_ID, SSRC)).thenReturn(session);

        scheduled.get().run();

        assertEquals(2, scheduleCount.get(), "terminal cleanup failure must schedule a retry");
    }

    @Test
    void originalWaitAckTimerCannotSkipStopForAByeClaimedSendingTerminal() {
        SendRtpInfo session = session(false, false);
        session.setStatus(SendRtpInfoManager.SessionStatus.TERMINAL_SENDING.code());
        service.scheduleWaitAckTimeout(session);
        when(sessions.claimWaitAckTimeout(MEDIA_ID, SSRC, CALL_ID)).thenReturn(null);
        when(sessions.getBySsrc(MEDIA_ID, SSRC)).thenReturn(session);

        scheduled.get().run();

        assertEquals(1, scheduleCount.get());
        verifyNoInteractions(ports, ssrcPool);
        verify(mediaNode, never()).stopSendRtp(any(VideoMediaServer.class), any(SendRtpInfo.class));
    }

    private void registeredPlatform() {
        VideoPlatform platform = VideoPlatform.builder()
                .enable(true)
                .serverGbId(PLATFORM_ID)
                .deviceGbId(LOCAL_ID)
                .createdOrgId(ORG_ID)
                .build();
        platform.setId(7L);
        when(platforms.getByServerGbId(PLATFORM_ID)).thenReturn(platform);
        lenient().when(registrations.isRegisteredPeer(7L, "198.51.100.27")).thenReturn(true);
    }

    private void readyMediaNode(MediaApiResult startResult) {
        when(mediaServers.getVideoMediaServerResultDTO(MEDIA_ID)).thenReturn(
                VideoMediaServerResultDTO.builder()
                        .mediaIdentification(MEDIA_ID)
                        .type("zlm")
                        .sendRtpPortRange("32000,32010")
                        .build());
        when(mediaFactory.getServiceByType("zlm")).thenReturn(mediaNode);
        when(mediaNode.supports(MediaServerCapabilityEnum.STOP_SEND_RTP)).thenReturn(true);
        lenient().when(mediaNode.supports(MediaServerCapabilityEnum.RTP_SEND_ACTIVE)).thenReturn(true);
        lenient().when(mediaNode.supports(MediaServerCapabilityEnum.RTP_SEND_PASSIVE)).thenReturn(true);
        lenient().when(mediaNode.startSendRtp(any(VideoMediaServer.class), any(SendRtpInfo.class)))
                .thenReturn(startResult);
    }

    private void assertStartPortMismatchFailsAndStops(boolean tcp, boolean peerTcpActive)
            throws Exception {
        SendRtpInfo session = session(tcp, peerTcpActive);
        session.setStatus(SendRtpInfoManager.SessionStatus.TERMINAL_SENDING.code());
        when(sessions.getByCallId(CALL_ID)).thenReturn(session);
        when(sessions.claimTermination(MEDIA_ID, SSRC, CALL_ID)).thenAnswer(invocation -> {
            session.setStatus(SendRtpInfoManager.SessionStatus.TERMINAL_SENDING.code());
            return new SendRtpInfoManager.TerminationClaim(
                    session, SendRtpInfoManager.SessionStatus.STARTING, true);
        });
        when(sessions.markStopCompleted(MEDIA_ID, SSRC, CALL_ID)).thenReturn(true);
        when(ports.release(MEDIA_ID, 32000, session)).thenReturn(true);
        when(sessions.markPortReleasePrepared(MEDIA_ID, SSRC, CALL_ID)).thenReturn(true);
        when(ports.commitRelease(MEDIA_ID, 32000, session)).thenReturn(true);
        when(ssrcPool.releaseOutboundSsrc(MEDIA_ID, SSRC, "lease-a", CALL_ID)).thenReturn(true);
        when(sessions.markSsrcReleasePrepared(MEDIA_ID, SSRC, CALL_ID)).thenReturn(true);
        when(ssrcPool.commitOutboundSsrcRelease(MEDIA_ID, SSRC, "lease-a", CALL_ID)).thenReturn(true);
        when(sessions.removeExactLease(MEDIA_ID, SSRC, CALL_ID, "lease-a")).thenReturn(true);
        registeredPlatform();
        JSONObject response = new JSONObject();
        response.put("local_port", 32002);
        readyMediaNode(MediaApiResult.success(response));
        when(mediaNode.stopSendRtp(any(VideoMediaServer.class), any(SendRtpInfo.class))).thenReturn(true);

        assertEquals(OutboundRtpSessionService.AckOutcome.FAILED,
                service.handleAck(request(CALL_ID, PLATFORM_ID, "remote-tag", "local-tag",
                        LOCAL_ID, "198.51.100.27")));

        verify(mediaNode).stopSendRtp(any(VideoMediaServer.class), any(SendRtpInfo.class));
        verify(cascadeCommander).byeAcceptedInvite(any(VideoPlatform.class), any(SendRtpInfo.class));
        verify(sessions).removeExactLease(MEDIA_ID, SSRC, CALL_ID, "lease-a");
    }

    private void stubCompleteSendingCleanup(
            SendRtpInfo session, SendRtpInfoManager.SessionStatus previous) {
        when(sessions.claimTermination(MEDIA_ID, SSRC, CALL_ID)).thenAnswer(invocation -> {
            session.setStatus(SendRtpInfoManager.SessionStatus.TERMINAL_SENDING.code());
            return new SendRtpInfoManager.TerminationClaim(session, previous, true);
        });
        lenient().when(mediaNode.stopSendRtp(any(VideoMediaServer.class), any(SendRtpInfo.class)))
                .thenReturn(true);
        when(sessions.markStopCompleted(MEDIA_ID, SSRC, CALL_ID)).thenAnswer(invocation -> {
            session.setStatus(SendRtpInfoManager.SessionStatus.TERMINAL_STOPPED.code());
            return true;
        });
        when(ports.release(MEDIA_ID, 32000, session)).thenReturn(true);
        when(sessions.markPortReleasePrepared(MEDIA_ID, SSRC, CALL_ID)).thenAnswer(invocation -> {
            session.setStatus(SendRtpInfoManager.SessionStatus.PORT_RELEASE_PREPARED.code());
            return true;
        });
        when(ports.commitRelease(MEDIA_ID, 32000, session)).thenReturn(true);
        when(ssrcPool.releaseOutboundSsrc(MEDIA_ID, SSRC, "lease-a", CALL_ID)).thenReturn(true);
        when(sessions.markSsrcReleasePrepared(MEDIA_ID, SSRC, CALL_ID)).thenAnswer(invocation -> {
            session.setStatus(SendRtpInfoManager.SessionStatus.SSRC_RELEASE_PREPARED.code());
            return true;
        });
        when(ssrcPool.commitOutboundSsrcRelease(MEDIA_ID, SSRC, "lease-a", CALL_ID)).thenReturn(true);
        when(sessions.removeExactLease(MEDIA_ID, SSRC, CALL_ID, "lease-a")).thenReturn(true);
    }

    private void stubCompleteWaitAckCleanup(SendRtpInfo session) {
        when(sessions.claimWaitAckTimeout(MEDIA_ID, SSRC, CALL_ID)).thenAnswer(invocation -> {
            session.setStatus(SendRtpInfoManager.SessionStatus.TERMINAL.code());
            return new SendRtpInfoManager.TerminationClaim(
                    session, SendRtpInfoManager.SessionStatus.WAIT_ACK, true);
        });
        when(ports.release(MEDIA_ID, 32000, session)).thenReturn(true);
        when(sessions.markPortReleasePrepared(MEDIA_ID, SSRC, CALL_ID)).thenAnswer(invocation -> {
            session.setStatus(SendRtpInfoManager.SessionStatus.PORT_RELEASE_PREPARED.code());
            return true;
        });
        when(ports.commitRelease(MEDIA_ID, 32000, session)).thenReturn(true);
        when(ssrcPool.releaseOutboundSsrc(MEDIA_ID, SSRC, "lease-a", CALL_ID)).thenReturn(true);
        when(sessions.markSsrcReleasePrepared(MEDIA_ID, SSRC, CALL_ID)).thenAnswer(invocation -> {
            session.setStatus(SendRtpInfoManager.SessionStatus.SSRC_RELEASE_PREPARED.code());
            return true;
        });
        when(ssrcPool.commitOutboundSsrcRelease(MEDIA_ID, SSRC, "lease-a", CALL_ID)).thenReturn(true);
        when(sessions.removeExactLease(MEDIA_ID, SSRC, CALL_ID, "lease-a")).thenReturn(true);
    }

    private void assertRevokedRecoveryRetriesStop(boolean starting) {
        SendRtpInfo session = session(false, false);
        session.setStatus(starting
                ? SendRtpInfoManager.SessionStatus.STARTING.code()
                : SendRtpInfoManager.SessionStatus.SENDING.code());
        session.setStartAttemptId(starting ? "attempt-a" : null);
        session.setStartDeadlineEpochMillis(System.currentTimeMillis() - 1L);
        session.setUpdatedAtEpochMillis(System.currentTimeMillis() - 120_000L);
        when(sessions.scanCurrentTenantSessionsPage(32)).thenReturn(java.util.List.of(session));
        readyMediaNode(successAtAdvertisedPort());
        registeredPlatform();
        when(mediaNode.inspectSendRtp(any(VideoMediaServer.class), any(SendRtpInfo.class)))
                .thenReturn(MediaNodeService.OutboundSenderState.ACTIVE);
        when(channelAuthorization.requireUnique(any(), any()))
                .thenThrow(new SuperiorChannelAuthorizationService.AuthorizationException(
                        "assignment revoked"));
        stubCompleteSendingCleanup(session, starting
                ? SendRtpInfoManager.SessionStatus.STARTING
                : SendRtpInfoManager.SessionStatus.SENDING);
        when(mediaNode.stopSendRtp(any(VideoMediaServer.class), any(SendRtpInfo.class)))
                .thenReturn(false, true);

        assertEquals(1, service.recoverCurrentTenantSessions());

        verify(mediaNode, times(1)).stopSendRtp(any(VideoMediaServer.class), eq(session));
        verifyNoInteractions(ports, ssrcPool);
        assertTrue(scheduled.get() != null);

        scheduled.get().run();

        verify(mediaNode, times(2)).stopSendRtp(any(VideoMediaServer.class), eq(session));
        verify(ports).release(MEDIA_ID, 32000, session);
        verify(sessions).removeExactLease(MEDIA_ID, SSRC, CALL_ID, "lease-a");
    }

    private static MediaApiResult successAtAdvertisedPort() {
        JSONObject response = new JSONObject();
        response.put("local_port", 32000);
        return MediaApiResult.success(response);
    }

    private SendRtpInfo session(boolean tcp, boolean peerTcpActive) {
        SendRtpInfo session = new SendRtpInfo();
        session.setMediaIdentification(MEDIA_ID);
        session.setSsrc(SSRC);
        session.setCallId(CALL_ID);
        session.setTargetId(PLATFORM_ID);
        session.setApp("rtp");
        session.setStream("base-stream");
        session.setChannelIdentification("34020000001320000001");
        session.setSourceDeviceIdentification("device-a");
        session.setSourceChannelIdentification("channel-a");
        session.setFromTag("remote-tag");
        session.setToTag("local-tag");
        session.setLocalPort(32000);
        session.setTcp(tcp);
        session.setTcpActive(peerTcpActive);
        session.setStatus(SendRtpInfoManager.SessionStatus.WAIT_ACK.code());
        session.setAckDeadlineEpochMillis(System.currentTimeMillis() + 60_000L);
        session.setCreatedOrgId(ORG_ID);
        session.setRemoteSipHost("198.51.100.27");
        session.setRemoteSipPort(5060);
        session.setRemoteSipTransport("udp");
        session.setLocalSipHost("198.51.100.8");
        session.setLocalSipPort(5070);
        session.setLocalSipDomain("3402000000");
        session.setLocalSipTransport("UDP");
        session.setLocalPlatformDeviceGbId(LOCAL_ID);
        session.setResourceLeaseId("lease-a");
        session.setOriginalInviteCseq(1L);
        session.setRemoteDialogCseq(1L);
        lenient().when(sessions.getBySsrc(MEDIA_ID, SSRC)).thenReturn(session);
        return session;
    }

    private SIPRequest request(String callId, String fromUser, String fromTag, String toTag,
                               String requestUser, String peerIp) throws Exception {
        return request(callId, fromUser, fromTag, toTag, requestUser, peerIp, Request.ACK, 1L);
    }

    private SIPRequest request(String callId, String fromUser, String fromTag, String toTag,
                               String requestUser, String peerIp, String method, long cseq)
            throws Exception {
        SIPRequest request = mock(SIPRequest.class);
        var addressFactory = SipFactory.getInstance().createAddressFactory();
        var headerFactory = SipFactory.getInstance().createHeaderFactory();
        Address fromAddress = addressFactory.createAddress(
                addressFactory.createSipURI(fromUser, "superior.example"));
        FromHeader from = headerFactory.createFromHeader(fromAddress, fromTag);
        Address toAddress = addressFactory.createAddress(
                addressFactory.createSipURI(requestUser, "lower.example"));
        ToHeader to = headerFactory.createToHeader(toAddress, toTag);
        CallIdHeader callIdHeader = headerFactory.createCallIdHeader(callId);
        var cseqHeader = headerFactory.createCSeqHeader(cseq, method);
        SipURI requestUri = addressFactory.createSipURI(requestUser, "198.51.100.8:5060");
        lenient().when(request.getHeader(FromHeader.NAME)).thenReturn(from);
        lenient().when(request.getHeader(ToHeader.NAME)).thenReturn(to);
        when(request.getCallIdHeader()).thenReturn(callIdHeader);
        lenient().when(request.getCallId()).thenReturn((gov.nist.javax.sip.header.CallID) callIdHeader);
        lenient().when(request.getCSeqHeader()).thenReturn((gov.nist.javax.sip.header.CSeq) cseqHeader);
        lenient().when(request.getMethod()).thenReturn(method);
        lenient().when(request.getRequestURI()).thenReturn(requestUri);
        lenient().when(request.getPeerPacketSourceAddress()).thenReturn(InetAddress.getByName(peerIp));
        return request;
    }

    private <T> T withRequestContext(Supplier<T> action) {
        ContextUtil.setTenantId(TENANT_ID);
        ContextUtil.setCurrentCompanyId(ORG_ID);
        ContextUtil.setCurrentDeptId(ORG_ID);
        try {
            return action.get();
        } finally {
            ContextUtil.remove();
        }
    }
}
