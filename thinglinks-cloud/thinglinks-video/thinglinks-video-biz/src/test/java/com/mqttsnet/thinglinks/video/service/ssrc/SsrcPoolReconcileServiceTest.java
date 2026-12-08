package com.mqttsnet.thinglinks.video.service.ssrc;

import com.mqttsnet.basic.cache.lock.DistributedLock;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.video.dto.gb28181.SendRtpInfo;
import com.mqttsnet.thinglinks.video.dto.gb28181.audio.AudioBroadcastSession;
import com.mqttsnet.thinglinks.video.manager.audio.AudioBroadcastManager;
import com.mqttsnet.thinglinks.video.manager.ssrc.SsrcPoolManager;
import com.mqttsnet.thinglinks.video.manager.ssrc.SsrcTransactionManager;
import com.mqttsnet.thinglinks.video.manager.stream.OutboundRtpLeaseValueCodec;
import com.mqttsnet.thinglinks.video.manager.stream.SendRtpInfoManager;
import com.mqttsnet.thinglinks.video.manager.stream.SendRtpPortManager;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SsrcPoolReconcileServiceTest {

    private static final long TENANT = 41L;
    private static final long NOW = 1_000_000L;
    private static final String MEDIA = "zlm-a";
    private static final String SSRC = "0340200001";

    private SsrcPoolManager ssrcs;
    private SendRtpPortManager ports;
    private SendRtpInfoManager sessions;
    private AudioBroadcastManager audio;
    private SsrcPoolReconcileService service;

    @BeforeEach
    void setUp() {
        ContextUtil.setTenantId(TENANT);
        ssrcs = mock(SsrcPoolManager.class);
        ports = mock(SendRtpPortManager.class);
        sessions = mock(SendRtpInfoManager.class);
        audio = mock(AudioBroadcastManager.class);
        lenient().when(audio.lookupSessionBySender(any(), any())).thenReturn(
                new AudioBroadcastManager.OwnerSessionLookup(
                        AudioBroadcastManager.OwnerSessionLookupStatus.ABSENT, null));
        when(ssrcs.scanOutboundLeaseCandidates(MEDIA)).thenReturn(
                new SsrcPoolManager.OutboundLeaseScan(List.of(), 0));
        when(ports.scanLeaseCandidates(MEDIA)).thenReturn(
                new SendRtpPortManager.PortLeaseScan(List.of(), 0));
        service = new SsrcPoolReconcileService(
                ssrcs, mock(SsrcTransactionManager.class),
                mock(VideoMediaServerService.class), mock(DistributedLock.class),
                ports, sessions, audio, () -> NOW);
    }

    @AfterEach
    void clearContext() {
        ContextUtil.remove();
    }

    @Test
    void orphanIsNeverMarkedBeforeClaimedAtPlus165Seconds() {
        SsrcPoolManager.OutboundLeaseCandidate candidate = ssrcCandidate(
                NOW - OutboundRtpLeaseValueCodec.CLAIM_WINDOW_MILLIS
                        + OutboundRtpLeaseValueCodec.PERSIST_WRITE_BUDGET_MILLIS
                        - OutboundRtpLeaseValueCodec.PERSIST_OUTCOME_WINDOW_MILLIS + 1L);
        when(ssrcs.scanOutboundLeaseCandidates(MEDIA)).thenReturn(
                new SsrcPoolManager.OutboundLeaseScan(List.of(candidate), 0));

        SsrcPoolReconcileService.OutboundReconcileResult result =
                service.reconcileOutbound(MEDIA);

        assertEquals(0, result.outboundSsrcReleased());
        verify(ssrcs, never()).beginOutboundReconcile(any());
    }

    @Test
    void exactOldSsrcIsReleasedOnlyWhenCascadeAndTalkRegistriesAreBothAbsent() {
        SsrcPoolManager.OutboundLeaseCandidate candidate = ssrcCandidate(NOW - 165_001L);
        SsrcPoolManager.OutboundReconcileToken token =
                new SsrcPoolManager.OutboundReconcileToken(
                        candidate.claim(), OutboundRtpLeaseValueCodec.State.CLAIMED);
        when(ssrcs.scanOutboundLeaseCandidates(MEDIA)).thenReturn(
                new SsrcPoolManager.OutboundLeaseScan(List.of(candidate), 0));
        when(ssrcs.beginOutboundReconcile(candidate)).thenReturn(marked(token));
        when(ssrcs.finishOutboundReconcile(token, true)).thenReturn(
                ssrcFinish(SsrcPoolManager.ReconcileFinishStatus.RELEASED));

        SsrcPoolReconcileService.OutboundReconcileResult result =
                service.reconcileOutbound(MEDIA);

        assertEquals(1, result.outboundSsrcReleased());
        verify(ssrcs).finishOutboundReconcile(token, true);
    }

    @Test
    void foundTalkSessionRestoresOriginalLeaseInsteadOfReleasing() {
        SsrcPoolManager.OutboundLeaseCandidate candidate = ssrcCandidate(NOW - 165_001L);
        SsrcPoolManager.OutboundReconcileToken token =
                new SsrcPoolManager.OutboundReconcileToken(
                        candidate.claim(), OutboundRtpLeaseValueCodec.State.CLAIMED);
        when(ssrcs.scanOutboundLeaseCandidates(MEDIA)).thenReturn(
                new SsrcPoolManager.OutboundLeaseScan(List.of(candidate), 0));
        when(ssrcs.beginOutboundReconcile(candidate)).thenReturn(marked(token));
        AudioBroadcastSession talk = new AudioBroadcastSession();
        talk.setSessionId("lease-a");
        talk.setInviteCallId("call-a");
        talk.setMediaIdentification(MEDIA);
        talk.setSsrc(SSRC);
        when(audio.lookupSessionBySender(MEDIA, SSRC)).thenReturn(
                new AudioBroadcastManager.OwnerSessionLookup(
                        AudioBroadcastManager.OwnerSessionLookupStatus.FOUND, talk));
        when(ssrcs.finishOutboundReconcile(token, false)).thenReturn(
                ssrcFinish(SsrcPoolManager.ReconcileFinishStatus.RESTORED));

        SsrcPoolReconcileService.OutboundReconcileResult result =
                service.reconcileOutbound(MEDIA);

        assertEquals(0, result.outboundSsrcReleased());
        verify(ssrcs).finishOutboundReconcile(token, false);
        verify(ssrcs, never()).finishOutboundReconcile(token, true);
    }

    @Test
    void reusedCallIdOnAnotherTupleDoesNotPinTheOldLease() {
        SsrcPoolManager.OutboundLeaseCandidate candidate = ssrcCandidate(NOW - 165_001L);
        SsrcPoolManager.OutboundReconcileToken token =
                new SsrcPoolManager.OutboundReconcileToken(
                        candidate.claim(), OutboundRtpLeaseValueCodec.State.CLAIMED);
        when(ssrcs.scanOutboundLeaseCandidates(MEDIA)).thenReturn(
                new SsrcPoolManager.OutboundLeaseScan(List.of(candidate), 0));
        when(ssrcs.beginOutboundReconcile(candidate)).thenReturn(marked(token));
        SendRtpInfo replacement = new SendRtpInfo();
        replacement.setCallId("call-a");
        replacement.setResourceLeaseId("lease-new");
        replacement.setMediaIdentification("zlm-b");
        replacement.setSsrc("0340200002");
        lenient().when(sessions.getByCallId("call-a")).thenReturn(replacement);
        when(sessions.getBySsrc(MEDIA, SSRC)).thenReturn(null);
        when(ssrcs.finishOutboundReconcile(token, true)).thenReturn(
                ssrcFinish(SsrcPoolManager.ReconcileFinishStatus.RELEASED));

        SsrcPoolReconcileService.OutboundReconcileResult result =
                service.reconcileOutbound(MEDIA);

        assertEquals(1, result.outboundSsrcReleased());
        assertEquals(0, result.failed());
        verify(ssrcs).finishOutboundReconcile(token, true);
    }

    @Test
    void exactOldPortIsReleasedOnlyWhenBothRegistriesAreAbsent() {
        SendRtpPortManager.PortLeaseCandidate candidate = portCandidate(NOW - 165_001L);
        SendRtpPortManager.PortReconcileToken token =
                new SendRtpPortManager.PortReconcileToken(
                        candidate.claim(), OutboundRtpLeaseValueCodec.State.CLAIMED);
        when(ports.scanLeaseCandidates(MEDIA)).thenReturn(
                new SendRtpPortManager.PortLeaseScan(List.of(candidate), 0));
        when(ports.beginReconcile(candidate)).thenReturn(portMarked(token));
        when(ports.finishReconcile(token, true)).thenReturn(
                portFinish(SendRtpPortManager.ReconcileFinishStatus.RELEASED));

        SsrcPoolReconcileService.OutboundReconcileResult result =
                service.reconcileOutbound(MEDIA);

        assertEquals(1, result.sendPortReleased());
        assertEquals(0, result.failed());
        verify(ports).finishReconcile(token, true);
    }

    @Test
    void exactCascadePortOwnerIsRestoredOnlyWhenLocalPortAlsoMatches() {
        SendRtpPortManager.PortLeaseCandidate candidate = portCandidate(NOW - 165_001L);
        SendRtpPortManager.PortReconcileToken token =
                new SendRtpPortManager.PortReconcileToken(
                        candidate.claim(), OutboundRtpLeaseValueCodec.State.ATTACHED);
        when(ports.scanLeaseCandidates(MEDIA)).thenReturn(
                new SendRtpPortManager.PortLeaseScan(List.of(candidate), 0));
        when(ports.beginReconcile(candidate)).thenReturn(portMarked(token));
        when(sessions.getBySsrc(MEDIA, SSRC)).thenReturn(cascadeSession(30000, "lease-a"));
        when(ports.finishReconcile(token, false)).thenReturn(
                portFinish(SendRtpPortManager.ReconcileFinishStatus.RESTORED));

        SsrcPoolReconcileService.OutboundReconcileResult result =
                service.reconcileOutbound(MEDIA);

        assertEquals(0, result.sendPortReleased());
        assertEquals(0, result.failed());
        verify(ports).finishReconcile(token, false);
    }

    @Test
    void differentLeaseOnTheSamePortIsRetainedAndCountedAsConflict() {
        SendRtpPortManager.PortLeaseCandidate candidate = portCandidate(NOW - 165_001L);
        SendRtpPortManager.PortReconcileToken token =
                new SendRtpPortManager.PortReconcileToken(
                        candidate.claim(), OutboundRtpLeaseValueCodec.State.CLAIMED);
        when(ports.scanLeaseCandidates(MEDIA)).thenReturn(
                new SendRtpPortManager.PortLeaseScan(List.of(candidate), 0));
        when(ports.beginReconcile(candidate)).thenReturn(portMarked(token));
        when(sessions.getBySsrc(MEDIA, SSRC)).thenReturn(cascadeSession(30000, "lease-new"));
        when(ports.finishReconcile(token, false)).thenReturn(
                portFinish(SendRtpPortManager.ReconcileFinishStatus.RESTORED));

        SsrcPoolReconcileService.OutboundReconcileResult result =
                service.reconcileOutbound(MEDIA);

        assertEquals(0, result.sendPortReleased());
        assertEquals(1, result.failed());
        verify(ports).finishReconcile(token, false);
    }

    @Test
    void sameLeaseWithDriftedPortIsRetainedAndCountedAsConflict() {
        SendRtpPortManager.PortLeaseCandidate candidate = portCandidate(NOW - 165_001L);
        SendRtpPortManager.PortReconcileToken token =
                new SendRtpPortManager.PortReconcileToken(
                        candidate.claim(), OutboundRtpLeaseValueCodec.State.CLAIMED);
        when(ports.scanLeaseCandidates(MEDIA)).thenReturn(
                new SendRtpPortManager.PortLeaseScan(List.of(candidate), 0));
        when(ports.beginReconcile(candidate)).thenReturn(portMarked(token));
        when(sessions.getBySsrc(MEDIA, SSRC)).thenReturn(cascadeSession(30002, "lease-a"));
        when(ports.finishReconcile(token, false)).thenReturn(
                portFinish(SendRtpPortManager.ReconcileFinishStatus.RESTORED));

        SsrcPoolReconcileService.OutboundReconcileResult result =
                service.reconcileOutbound(MEDIA);

        assertEquals(0, result.sendPortReleased());
        assertEquals(1, result.failed());
        verify(ports).finishReconcile(token, false);
    }

    @Test
    void sameLeaseWithDriftedCallAndPortFailsClosed() {
        SendRtpPortManager.PortLeaseCandidate candidate = portCandidate(NOW - 165_001L);
        SendRtpPortManager.PortReconcileToken token =
                new SendRtpPortManager.PortReconcileToken(
                        candidate.claim(), OutboundRtpLeaseValueCodec.State.CLAIMED);
        when(ports.scanLeaseCandidates(MEDIA)).thenReturn(
                new SendRtpPortManager.PortLeaseScan(List.of(candidate), 0));
        when(ports.beginReconcile(candidate)).thenReturn(portMarked(token));
        SendRtpInfo corrupt = cascadeSession(30002, "lease-a");
        corrupt.setCallId("call-corrupt");
        when(sessions.getBySsrc(MEDIA, SSRC)).thenReturn(corrupt);
        when(ports.finishReconcile(token, false)).thenReturn(
                portFinish(SendRtpPortManager.ReconcileFinishStatus.RESTORED));

        SsrcPoolReconcileService.OutboundReconcileResult result =
                service.reconcileOutbound(MEDIA);

        assertEquals(0, result.sendPortReleased());
        assertEquals(1, result.failed());
        verify(ports).finishReconcile(token, false);
    }

    @Test
    void reusedSsrcOnDifferentCascadePortDoesNotPinOldPort() {
        SendRtpPortManager.PortLeaseCandidate candidate = portCandidate(NOW - 165_001L);
        SendRtpPortManager.PortReconcileToken token =
                new SendRtpPortManager.PortReconcileToken(
                        candidate.claim(), OutboundRtpLeaseValueCodec.State.CLAIMED);
        when(ports.scanLeaseCandidates(MEDIA)).thenReturn(
                new SendRtpPortManager.PortLeaseScan(List.of(candidate), 0));
        when(ports.beginReconcile(candidate)).thenReturn(portMarked(token));
        when(sessions.getBySsrc(MEDIA, SSRC)).thenReturn(cascadeSession(30002, "lease-new"));
        when(ports.finishReconcile(token, true)).thenReturn(
                portFinish(SendRtpPortManager.ReconcileFinishStatus.RELEASED));

        SsrcPoolReconcileService.OutboundReconcileResult result =
                service.reconcileOutbound(MEDIA);

        assertEquals(1, result.sendPortReleased());
        assertEquals(0, result.failed());
        verify(ports).finishReconcile(token, true);
    }

    @Test
    void reusedSsrcOnDifferentTalkPortDoesNotPinOldPort() {
        SendRtpPortManager.PortLeaseCandidate candidate = portCandidate(NOW - 165_001L);
        SendRtpPortManager.PortReconcileToken token =
                new SendRtpPortManager.PortReconcileToken(
                        candidate.claim(), OutboundRtpLeaseValueCodec.State.CLAIMED);
        when(ports.scanLeaseCandidates(MEDIA)).thenReturn(
                new SendRtpPortManager.PortLeaseScan(List.of(candidate), 0));
        when(ports.beginReconcile(candidate)).thenReturn(portMarked(token));
        AudioBroadcastSession replacement = new AudioBroadcastSession();
        replacement.setSessionId("lease-new");
        replacement.setInviteCallId("call-new");
        replacement.setMediaIdentification(MEDIA);
        replacement.setSsrc(SSRC);
        replacement.setLocalRtpPort(30002);
        when(audio.lookupSessionBySender(MEDIA, SSRC)).thenReturn(
                new AudioBroadcastManager.OwnerSessionLookup(
                        AudioBroadcastManager.OwnerSessionLookupStatus.FOUND, replacement));
        when(ports.finishReconcile(token, true)).thenReturn(
                portFinish(SendRtpPortManager.ReconcileFinishStatus.RELEASED));

        SsrcPoolReconcileService.OutboundReconcileResult result =
                service.reconcileOutbound(MEDIA);

        assertEquals(1, result.sendPortReleased());
        assertEquals(0, result.failed());
        verify(ports).finishReconcile(token, true);
    }

    @Test
    void unavailableTalkRegistryRestoresMarkerAndCountsFailure() {
        SsrcPoolManager.OutboundLeaseCandidate candidate = ssrcCandidate(NOW - 165_001L);
        SsrcPoolManager.OutboundReconcileToken token =
                new SsrcPoolManager.OutboundReconcileToken(
                        candidate.claim(), OutboundRtpLeaseValueCodec.State.CLAIMED);
        when(ssrcs.scanOutboundLeaseCandidates(MEDIA)).thenReturn(
                new SsrcPoolManager.OutboundLeaseScan(List.of(candidate), 0));
        when(ssrcs.beginOutboundReconcile(candidate)).thenReturn(marked(token));
        when(audio.lookupSessionBySender(MEDIA, SSRC)).thenReturn(
                new AudioBroadcastManager.OwnerSessionLookup(
                        AudioBroadcastManager.OwnerSessionLookupStatus.UNAVAILABLE, null));
        when(ssrcs.finishOutboundReconcile(token, false)).thenReturn(
                ssrcFinish(SsrcPoolManager.ReconcileFinishStatus.RESTORED));

        SsrcPoolReconcileService.OutboundReconcileResult result =
                service.reconcileOutbound(MEDIA);

        assertEquals(0, result.outboundSsrcReleased());
        assertEquals(1, result.failed());
        verify(ssrcs).finishOutboundReconcile(token, false);
    }

    @Test
    void markerChangedDuringFinishIsCountedWithoutClaimingRelease() {
        SsrcPoolManager.OutboundLeaseCandidate candidate = ssrcCandidate(NOW - 165_001L);
        SsrcPoolManager.OutboundReconcileToken token =
                new SsrcPoolManager.OutboundReconcileToken(
                        candidate.claim(), OutboundRtpLeaseValueCodec.State.CLAIMED);
        when(ssrcs.scanOutboundLeaseCandidates(MEDIA)).thenReturn(
                new SsrcPoolManager.OutboundLeaseScan(List.of(candidate), 0));
        when(ssrcs.beginOutboundReconcile(candidate)).thenReturn(marked(token));
        when(ssrcs.finishOutboundReconcile(token, true)).thenReturn(
                ssrcFinish(SsrcPoolManager.ReconcileFinishStatus.MARKER_CHANGED));

        SsrcPoolReconcileService.OutboundReconcileResult result =
                service.reconcileOutbound(MEDIA);

        assertEquals(0, result.outboundSsrcReleased());
        assertEquals(1, result.failed());
    }

    @Test
    void persistedReconcilingMarkerContinuesEvenWhenClockMovesBeforeClaim() {
        SsrcPoolManager.OutboundLeaseClaim claim = new SsrcPoolManager.OutboundLeaseClaim(
                TENANT, MEDIA, "3402", SSRC,
                OutboundRtpLeaseValueCodec.ssrcOwner("lease-a", "call-a"), NOW + 1_000L);
        SsrcPoolManager.OutboundLeaseCandidate candidate =
                new SsrcPoolManager.OutboundLeaseCandidate(
                        claim, OutboundRtpLeaseValueCodec.State.RECONCILING,
                        OutboundRtpLeaseValueCodec.State.ATTACHED);
        SsrcPoolManager.OutboundReconcileToken token =
                new SsrcPoolManager.OutboundReconcileToken(
                        claim, OutboundRtpLeaseValueCodec.State.ATTACHED);
        when(ssrcs.scanOutboundLeaseCandidates(MEDIA)).thenReturn(
                new SsrcPoolManager.OutboundLeaseScan(List.of(candidate), 0));
        when(ssrcs.beginOutboundReconcile(candidate)).thenReturn(
                new SsrcPoolManager.OutboundReconcileBeginResult(
                        SsrcPoolManager.ReconcileBeginStatus.RESUMED, token));
        when(ssrcs.finishOutboundReconcile(token, true)).thenReturn(
                ssrcFinish(SsrcPoolManager.ReconcileFinishStatus.RELEASED));

        SsrcPoolReconcileService.OutboundReconcileResult result =
                service.reconcileOutbound(MEDIA);

        assertEquals(1, result.outboundSsrcReleased());
        verify(ssrcs).beginOutboundReconcile(candidate);
    }

    @Test
    void failedSsrcScanDoesNotStarvePortReconciliation() {
        when(ssrcs.scanOutboundLeaseCandidates(MEDIA))
                .thenThrow(new IllegalStateException("ssrc registry unavailable"));
        SendRtpPortManager.PortLeaseCandidate candidate = portCandidate(NOW - 165_001L);
        SendRtpPortManager.PortReconcileToken token =
                new SendRtpPortManager.PortReconcileToken(
                        candidate.claim(), OutboundRtpLeaseValueCodec.State.CLAIMED);
        when(ports.scanLeaseCandidates(MEDIA)).thenReturn(
                new SendRtpPortManager.PortLeaseScan(List.of(candidate), 0));
        when(ports.beginReconcile(candidate)).thenReturn(portMarked(token));
        when(ports.finishReconcile(token, true)).thenReturn(
                portFinish(SendRtpPortManager.ReconcileFinishStatus.RELEASED));

        SsrcPoolReconcileService.OutboundReconcileResult result =
                service.reconcileOutbound(MEDIA);

        assertEquals(1, result.sendPortReleased());
        assertEquals(1, result.failed());
    }

    @Test
    void corruptScanEntriesAreIncludedInFailureCount() {
        when(ssrcs.scanOutboundLeaseCandidates(MEDIA)).thenReturn(
                new SsrcPoolManager.OutboundLeaseScan(List.of(), 2));

        SsrcPoolReconcileService.OutboundReconcileResult result =
                service.reconcileOutbound(MEDIA);

        assertEquals(2, result.failed());
    }

    private static SsrcPoolManager.OutboundLeaseCandidate ssrcCandidate(long claimedAt) {
        SsrcPoolManager.OutboundLeaseClaim claim = new SsrcPoolManager.OutboundLeaseClaim(
                TENANT, MEDIA, "3402", SSRC,
                OutboundRtpLeaseValueCodec.ssrcOwner("lease-a", "call-a"), claimedAt);
        return new SsrcPoolManager.OutboundLeaseCandidate(
                claim, OutboundRtpLeaseValueCodec.State.CLAIMED, null);
    }

    private static SendRtpPortManager.PortLeaseCandidate portCandidate(long claimedAt) {
        SendRtpPortManager.PortLeaseClaim claim = new SendRtpPortManager.PortLeaseClaim(
                TENANT, MEDIA, 30000,
                OutboundRtpLeaseValueCodec.portOwner("lease-a", SSRC, "call-a"), claimedAt);
        return new SendRtpPortManager.PortLeaseCandidate(
                claim, OutboundRtpLeaseValueCodec.State.CLAIMED, null);
    }

    private static SendRtpInfo cascadeSession(int localPort, String leaseId) {
        SendRtpInfo session = new SendRtpInfo();
        session.setResourceLeaseId(leaseId);
        session.setCallId("call-a");
        session.setMediaIdentification(MEDIA);
        session.setSsrc(SSRC);
        session.setLocalPort(localPort);
        return session;
    }

    private static SsrcPoolManager.OutboundReconcileBeginResult marked(
            SsrcPoolManager.OutboundReconcileToken token) {
        return new SsrcPoolManager.OutboundReconcileBeginResult(
                SsrcPoolManager.ReconcileBeginStatus.MARKED, token);
    }

    private static SsrcPoolManager.OutboundReconcileFinishResult ssrcFinish(
            SsrcPoolManager.ReconcileFinishStatus status) {
        return new SsrcPoolManager.OutboundReconcileFinishResult(status);
    }

    private static SendRtpPortManager.PortReconcileBeginResult portMarked(
            SendRtpPortManager.PortReconcileToken token) {
        return new SendRtpPortManager.PortReconcileBeginResult(
                SendRtpPortManager.ReconcileBeginStatus.MARKED, token);
    }

    private static SendRtpPortManager.PortReconcileFinishResult portFinish(
            SendRtpPortManager.ReconcileFinishStatus status) {
        return new SendRtpPortManager.PortReconcileFinishResult(status);
    }
}
