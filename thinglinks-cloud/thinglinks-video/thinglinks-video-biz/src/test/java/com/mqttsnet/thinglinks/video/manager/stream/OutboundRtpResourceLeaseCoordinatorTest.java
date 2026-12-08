package com.mqttsnet.thinglinks.video.manager.stream;

import com.mqttsnet.thinglinks.video.manager.ssrc.SsrcPoolManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OutboundRtpResourceLeaseCoordinatorTest {

    private static final long TENANT = 41L;
    private static final String MEDIA = "zlm-a";
    private static final String SSRC = "0340200001";
    private static final int PORT = 30000;
    private static final long CLAIMED_AT = 1_000_000L;

    @Test
    void locksSsrcThenPortPersistsAndAttachesOnlyAfterPostWriteFence() {
        List<String> events = new ArrayList<>();
        AtomicBoolean callbackRan = new AtomicBoolean();
        FakeLease ssrcLease = new FakeLease("ssrc", events, callbackRan, false);
        FakeLease portLease = new FakeLease("port", events, callbackRan, false);
        Fixture fixture = fixture(ssrcLease, portLease, events);

        OutboundRtpResourceLeaseCoordinator.Result<String> result = fixture.coordinator.persist(
                fixture.ssrcClaim, fixture.portClaim, () -> {
                    events.add("callback");
                    callbackRan.set(true);
                    return new OutboundRtpResourceLeaseCoordinator.CallbackResult<>(
                            OutboundRtpResourceLeaseCoordinator.CallbackStatus.APPLIED, "winner");
                });

        assertEquals(OutboundRtpResourceLeaseCoordinator.Outcome.APPLIED, result.outcome());
        assertEquals("winner", result.value());
        assertEquals(OutboundRtpLeaseValueCodec.State.ATTACHED, ssrcLease.state);
        assertEquals(OutboundRtpLeaseValueCodec.State.ATTACHED, portLease.state);
        assertEquals(List.of(
                "lock:ssrc", "lock:port",
                "reread:ssrc", "reread:port",
                "ssrc:CLAIMED->PERSISTING", "port:CLAIMED->PERSISTING",
                "callback", "reread:ssrc", "reread:port",
                "ssrc:PERSISTING->ATTACHED", "port:PERSISTING->ATTACHED",
                "reread:ssrc", "reread:port", "unlock:port", "unlock:ssrc"), events);
    }

    @Test
    void rejectedOrUnknownCallbackLeavesBothLeasesPersisting() {
        for (OutboundRtpResourceLeaseCoordinator.CallbackStatus status : new OutboundRtpResourceLeaseCoordinator.CallbackStatus[]{
                OutboundRtpResourceLeaseCoordinator.CallbackStatus.REJECTED,
                OutboundRtpResourceLeaseCoordinator.CallbackStatus.UNKNOWN}) {
            List<String> events = new ArrayList<>();
            AtomicBoolean callbackRan = new AtomicBoolean();
            FakeLease ssrcLease = new FakeLease("ssrc", events, callbackRan, false);
            FakeLease portLease = new FakeLease("port", events, callbackRan, false);
            Fixture fixture = fixture(ssrcLease, portLease, events);

            OutboundRtpResourceLeaseCoordinator.Result<String> result = fixture.coordinator.persist(
                    fixture.ssrcClaim, fixture.portClaim, () -> {
                        callbackRan.set(true);
                        return new OutboundRtpResourceLeaseCoordinator.CallbackResult<>(status, null);
                    });

            assertEquals(status == OutboundRtpResourceLeaseCoordinator.CallbackStatus.REJECTED
                            ? OutboundRtpResourceLeaseCoordinator.Outcome.CALLBACK_REJECTED
                            : OutboundRtpResourceLeaseCoordinator.Outcome.OUTCOME_UNKNOWN,
                    result.outcome());
            assertEquals(OutboundRtpLeaseValueCodec.State.PERSISTING, ssrcLease.state);
            assertEquals(OutboundRtpLeaseValueCodec.State.PERSISTING, portLease.state);
        }
    }

    @Test
    void callbackExceptionIsOutcomeUnknownAndDoesNotAttach() {
        List<String> events = new ArrayList<>();
        AtomicBoolean callbackRan = new AtomicBoolean();
        FakeLease ssrcLease = new FakeLease("ssrc", events, callbackRan, false);
        FakeLease portLease = new FakeLease("port", events, callbackRan, false);
        Fixture fixture = fixture(ssrcLease, portLease, events);

        var result = fixture.coordinator.persist(fixture.ssrcClaim, fixture.portClaim, () -> {
            callbackRan.set(true);
            throw new IllegalStateException("write result unavailable");
        });

        assertEquals(OutboundRtpResourceLeaseCoordinator.Outcome.OUTCOME_UNKNOWN, result.outcome());
        assertEquals(OutboundRtpLeaseValueCodec.State.PERSISTING, ssrcLease.state);
        assertEquals(OutboundRtpLeaseValueCodec.State.PERSISTING, portLease.state);
    }

    @Test
    void postWriteOwnerChangeReturnsFenceLostAndNeverMarksAttached() {
        List<String> events = new ArrayList<>();
        AtomicBoolean callbackRan = new AtomicBoolean();
        FakeLease ssrcLease = new FakeLease("ssrc", events, callbackRan, false);
        FakeLease portLease = new FakeLease("port", events, callbackRan, true);
        Fixture fixture = fixture(ssrcLease, portLease, events);

        var result = fixture.coordinator.persist(fixture.ssrcClaim, fixture.portClaim, () -> {
            callbackRan.set(true);
            return new OutboundRtpResourceLeaseCoordinator.CallbackResult<>(
                    OutboundRtpResourceLeaseCoordinator.CallbackStatus.APPLIED, "winner");
        });

        assertEquals(OutboundRtpResourceLeaseCoordinator.Outcome.FENCE_LOST_AFTER_WRITE,
                result.outcome());
        assertEquals(OutboundRtpLeaseValueCodec.State.PERSISTING, ssrcLease.state);
        assertEquals(OutboundRtpLeaseValueCodec.State.PERSISTING, portLease.state);
    }

    @Test
    void mismatchedGenerationsFailBeforeEitherLockIsTouched() {
        SsrcPoolManager ssrc = mock(SsrcPoolManager.class);
        SendRtpPortManager port = mock(SendRtpPortManager.class);
        OutboundRtpResourceLeaseCoordinator coordinator =
                new OutboundRtpResourceLeaseCoordinator(ssrc, port, () -> CLAIMED_AT + 1_000L);
        SsrcPoolManager.OutboundLeaseClaim ssrcClaim = ssrcClaim("lease-a");
        SendRtpPortManager.PortLeaseClaim portClaim = portClaim("lease-b");

        var result = coordinator.persist(ssrcClaim, portClaim, () -> {
            throw new AssertionError("callback must not run");
        });

        assertEquals(OutboundRtpResourceLeaseCoordinator.Outcome.OWNER_MISMATCH,
                result.outcome());
        verify(ssrc, never()).withClaimedOutboundLease(any(), any());
        verify(port, never()).withClaimedLease(any(), any());
    }

    @Test
    void typedGuardFailuresMapToStableCoordinatorOutcomes() {
        SsrcPoolManager ssrc = mock(SsrcPoolManager.class);
        SendRtpPortManager port = mock(SendRtpPortManager.class);
        SsrcPoolManager.OutboundLeaseClaim ssrcClaim = ssrcClaim("lease-a");
        SendRtpPortManager.PortLeaseClaim portClaim = portClaim("lease-a");
        when(ssrc.withClaimedOutboundLease(eq(ssrcClaim), any())).thenThrow(
                new OutboundRtpLeaseValueCodec.LeaseGuardException(
                        OutboundRtpLeaseValueCodec.GuardFailure.LEASE_EXPIRED, "expired"));

        var result = new OutboundRtpResourceLeaseCoordinator(
                ssrc, port, () -> CLAIMED_AT + 1_000L).persist(
                ssrcClaim, portClaim, () -> {
                    throw new AssertionError("callback must not run");
                });

        assertEquals(OutboundRtpResourceLeaseCoordinator.Outcome.LEASE_EXPIRED,
                result.outcome());
    }

    @Test
    void outcomeUncertainWriteCanResumePartialAttachThenVerifyExactly() {
        List<String> events = new ArrayList<>();
        AtomicBoolean callbackRan = new AtomicBoolean(true);
        FakeLease ssrcLease = new FakeLease("ssrc", events, callbackRan, false);
        FakeLease portLease = new FakeLease("port", events, callbackRan, false);
        ssrcLease.state = OutboundRtpLeaseValueCodec.State.ATTACHED;
        portLease.state = OutboundRtpLeaseValueCodec.State.PERSISTING;
        Fixture fixture = resumeFixture(ssrcLease, portLease, events);

        assertEquals(OutboundRtpResourceLeaseCoordinator.Outcome.APPLIED,
                fixture.coordinator.completePersistedFence(
                        fixture.ssrcClaim, fixture.portClaim));
        assertEquals(OutboundRtpLeaseValueCodec.State.ATTACHED, portLease.state);
        assertEquals(OutboundRtpResourceLeaseCoordinator.Outcome.APPLIED,
                fixture.coordinator.verifyAttached(fixture.ssrcClaim, fixture.portClaim));
    }

    @Test
    void exactReconcilingMarkerIsRetryableDuringReadOnlyVerification() {
        SsrcPoolManager ssrc = mock(SsrcPoolManager.class);
        SendRtpPortManager port = mock(SendRtpPortManager.class);
        SsrcPoolManager.OutboundLeaseClaim ssrcClaim = ssrcClaim("lease-a");
        SendRtpPortManager.PortLeaseClaim portClaim = portClaim("lease-a");
        when(ssrc.withPersistingOrAttachedOutboundLease(eq(ssrcClaim), any())).thenThrow(
                new OutboundRtpLeaseValueCodec.LeaseGuardException(
                        OutboundRtpLeaseValueCodec.GuardFailure.TRANSITION_UNKNOWN,
                        "exact lease is being reconciled"));

        OutboundRtpResourceLeaseCoordinator.Outcome outcome =
                new OutboundRtpResourceLeaseCoordinator(
                        ssrc, port, () -> CLAIMED_AT + 1_000L)
                        .verifyAttached(ssrcClaim, portClaim);

        assertEquals(OutboundRtpResourceLeaseCoordinator.Outcome.LOCK_UNAVAILABLE, outcome);
        verify(port, never()).withPersistingOrAttachedLease(any(), any());
    }

    @Test
    void reconcilingMarkerObservedInsideReadOnlyFenceIsRetryable() {
        List<String> events = new ArrayList<>();
        AtomicBoolean callbackRan = new AtomicBoolean(true);
        FakeLease ssrcLease = new FakeLease("ssrc", events, callbackRan, false);
        FakeLease portLease = new FakeLease("port", events, callbackRan, false);
        ssrcLease.state = OutboundRtpLeaseValueCodec.State.RECONCILING;
        portLease.state = OutboundRtpLeaseValueCodec.State.ATTACHED;
        Fixture fixture = resumeFixture(ssrcLease, portLease, events);

        OutboundRtpResourceLeaseCoordinator.Outcome outcome =
                fixture.coordinator.verifyAttached(fixture.ssrcClaim, fixture.portClaim);

        assertEquals(OutboundRtpResourceLeaseCoordinator.Outcome.LOCK_UNAVAILABLE, outcome);
    }

    @Test
    void combinedDeadlineIsRecheckedAfterBothLocksBeforeAnyTransitionOrCallback() {
        List<String> events = new ArrayList<>();
        AtomicBoolean callbackRan = new AtomicBoolean();
        FakeLease ssrcLease = new FakeLease("ssrc", events, callbackRan, false);
        FakeLease portLease = new FakeLease("port", events, callbackRan, false);
        Fixture fixture = fixture(ssrcLease, portLease, events, () -> CLAIMED_AT + 75_001L);

        var result = fixture.coordinator.persist(fixture.ssrcClaim, fixture.portClaim, () -> {
            callbackRan.set(true);
            throw new AssertionError("expired fence must not invoke callback");
        });

        assertEquals(OutboundRtpResourceLeaseCoordinator.Outcome.LEASE_EXPIRED,
                result.outcome());
        assertEquals(OutboundRtpLeaseValueCodec.State.CLAIMED, ssrcLease.state);
        assertEquals(OutboundRtpLeaseValueCodec.State.CLAIMED, portLease.state);
        assertEquals(false, callbackRan.get());
    }

    @SuppressWarnings("unchecked")
    private static Fixture fixture(FakeLease ssrcLease, FakeLease portLease,
                                   List<String> events) {
        return fixture(ssrcLease, portLease, events, () -> CLAIMED_AT + 1_000L);
    }

    @SuppressWarnings("unchecked")
    private static Fixture fixture(FakeLease ssrcLease, FakeLease portLease,
                                   List<String> events, java.util.function.LongSupplier clock) {
        SsrcPoolManager ssrc = mock(SsrcPoolManager.class);
        SendRtpPortManager port = mock(SendRtpPortManager.class);
        SsrcPoolManager.OutboundLeaseClaim ssrcClaim = ssrcClaim("lease-a");
        SendRtpPortManager.PortLeaseClaim portClaim = portClaim("lease-a");
        when(ssrc.withClaimedOutboundLease(eq(ssrcClaim), any())).thenAnswer(invocation -> {
            events.add("lock:ssrc");
            OutboundRtpLeaseValueCodec.LockedLeaseAction<OutboundRtpResourceLeaseCoordinator.Result<String>> action =
                    invocation.getArgument(1);
            try {
                return action.execute(ssrcLease);
            } finally {
                events.add("unlock:ssrc");
            }
        });
        when(port.withClaimedLease(eq(portClaim), any())).thenAnswer(invocation -> {
            events.add("lock:port");
            OutboundRtpLeaseValueCodec.LockedLeaseAction<OutboundRtpResourceLeaseCoordinator.Result<String>> action =
                    invocation.getArgument(1);
            try {
                return action.execute(portLease);
            } finally {
                events.add("unlock:port");
            }
        });
        return new Fixture(new OutboundRtpResourceLeaseCoordinator(ssrc, port, clock),
                ssrcClaim, portClaim);
    }

    @SuppressWarnings("unchecked")
    private static Fixture resumeFixture(FakeLease ssrcLease, FakeLease portLease,
                                         List<String> events) {
        SsrcPoolManager ssrc = mock(SsrcPoolManager.class);
        SendRtpPortManager port = mock(SendRtpPortManager.class);
        SsrcPoolManager.OutboundLeaseClaim ssrcClaim = ssrcClaim("lease-a");
        SendRtpPortManager.PortLeaseClaim portClaim = portClaim("lease-a");
        when(ssrc.withPersistingOrAttachedOutboundLease(eq(ssrcClaim), any()))
                .thenAnswer(invocation -> {
                    OutboundRtpLeaseValueCodec.LockedLeaseAction<OutboundRtpResourceLeaseCoordinator.Outcome> action =
                            invocation.getArgument(1);
                    return action.execute(ssrcLease);
                });
        when(port.withPersistingOrAttachedLease(eq(portClaim), any()))
                .thenAnswer(invocation -> {
                    OutboundRtpLeaseValueCodec.LockedLeaseAction<OutboundRtpResourceLeaseCoordinator.Outcome> action =
                            invocation.getArgument(1);
                    return action.execute(portLease);
                });
        return new Fixture(new OutboundRtpResourceLeaseCoordinator(
                ssrc, port, () -> CLAIMED_AT + 1_000L),
                ssrcClaim, portClaim);
    }

    private static SsrcPoolManager.OutboundLeaseClaim ssrcClaim(String leaseId) {
        return new SsrcPoolManager.OutboundLeaseClaim(TENANT, MEDIA, "3402", SSRC,
                OutboundRtpLeaseValueCodec.ssrcOwner(leaseId, "call-a"), CLAIMED_AT);
    }

    private static SendRtpPortManager.PortLeaseClaim portClaim(String leaseId) {
        return new SendRtpPortManager.PortLeaseClaim(TENANT, MEDIA, PORT,
                OutboundRtpLeaseValueCodec.portOwner(leaseId, SSRC, "call-a"), CLAIMED_AT + 1L);
    }

    private record Fixture(OutboundRtpResourceLeaseCoordinator coordinator,
                           SsrcPoolManager.OutboundLeaseClaim ssrcClaim,
                           SendRtpPortManager.PortLeaseClaim portClaim) {
    }

    private static final class FakeLease implements OutboundRtpLeaseValueCodec.LockedLease {
        private final String name;
        private final List<String> events;
        private final AtomicBoolean callbackRan;
        private final boolean failAfterCallback;
        private OutboundRtpLeaseValueCodec.State state = OutboundRtpLeaseValueCodec.State.CLAIMED;

        private FakeLease(String name, List<String> events, AtomicBoolean callbackRan,
                          boolean failAfterCallback) {
            this.name = name;
            this.events = events;
            this.callbackRan = callbackRan;
            this.failAfterCallback = failAfterCallback;
        }

        @Override
        public OutboundRtpLeaseValueCodec.LeaseValue rereadExact() {
            events.add("reread:" + name);
            if (failAfterCallback && callbackRan.get()) {
                throw new OutboundRtpLeaseValueCodec.LeaseGuardException(
                        OutboundRtpLeaseValueCodec.GuardFailure.OWNER_MISMATCH,
                        "replacement owner");
            }
            return new OutboundRtpLeaseValueCodec.LeaseValue(
                    state, null, CLAIMED_AT, name + "-owner");
        }

        @Override
        public void transition(OutboundRtpLeaseValueCodec.State expectedState,
                               OutboundRtpLeaseValueCodec.State targetState) {
            assertEquals(expectedState, state);
            events.add(name + ":" + expectedState + "->" + targetState);
            state = targetState;
        }
    }
}
