package com.mqttsnet.thinglinks.video.manager.stream;

import com.mqttsnet.thinglinks.video.dto.gb28181.SendRtpInfo;
import com.mqttsnet.thinglinks.video.manager.ssrc.SsrcPoolManager;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Objects;
import java.util.function.LongSupplier;

/** Coordinates the SSRC -> source-port final persistence fence. */
@Component
public class OutboundRtpResourceLeaseCoordinator {

    private final SsrcPoolManager ssrcPoolManager;
    private final SendRtpPortManager sendRtpPortManager;
    private final LongSupplier clock;

    /**
     * 生产装配入口。
     *
     * <p><b>必须保留 {@code @Autowired}</b>：本类有两个构造方法（另一个是包级的、供单测注入替身），
     * Spring 在多构造方法且无标注时不会自行挑选，会去找无参构造，而无参构造不存在，
     * 启动期直接报 {@code No default constructor found}。</p>
     */
    @Autowired
    public OutboundRtpResourceLeaseCoordinator(SsrcPoolManager ssrcPoolManager,
                                               SendRtpPortManager sendRtpPortManager) {
        this(ssrcPoolManager, sendRtpPortManager, System::currentTimeMillis);
    }

    OutboundRtpResourceLeaseCoordinator(SsrcPoolManager ssrcPoolManager,
                                        SendRtpPortManager sendRtpPortManager,
                                        LongSupplier clock) {
        this.ssrcPoolManager = Objects.requireNonNull(ssrcPoolManager, "ssrcPoolManager");
        this.sendRtpPortManager = Objects.requireNonNull(
                sendRtpPortManager, "sendRtpPortManager");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public <T> Result<T> persist(
            SsrcPoolManager.OutboundLeaseClaim ssrcClaim,
            SendRtpPortManager.PortLeaseClaim portClaim,
            PersistCallback<T> callback) {
        Objects.requireNonNull(ssrcClaim, "ssrcClaim");
        Objects.requireNonNull(portClaim, "portClaim");
        Objects.requireNonNull(callback, "callback");
        if (!sameResourceGeneration(ssrcClaim, portClaim)) {
            return new Result<>(Outcome.OWNER_MISMATCH, null);
        }
        try {
            return ssrcPoolManager.withClaimedOutboundLease(ssrcClaim, ssrcLease ->
                    sendRtpPortManager.withClaimedLease(portClaim, portLease ->
                            persistWhileLocked(
                                    ssrcClaim, portClaim, ssrcLease, portLease, callback)));
        } catch (OutboundRtpLeaseValueCodec.LeaseGuardException guardFailure) {
            return new Result<>(map(guardFailure.failure()), null);
        } catch (RuntimeException unavailable) {
            return new Result<>(Outcome.LOCK_UNAVAILABLE, null);
        }
    }

    /** Resume an outcome-uncertain durable write and finish any partial ATTACHED transition. */
    public Outcome completePersistedFence(
            SsrcPoolManager.OutboundLeaseClaim ssrcClaim,
            SendRtpPortManager.PortLeaseClaim portClaim) {
        if (ssrcClaim == null || portClaim == null || !sameResourceGeneration(ssrcClaim, portClaim)) {
            return Outcome.OWNER_MISMATCH;
        }
        try {
            return ssrcPoolManager.withPersistingOrAttachedOutboundLease(ssrcClaim, ssrcLease ->
                    sendRtpPortManager.withPersistingOrAttachedLease(portClaim, portLease -> {
                        attachIfPersisting(ssrcLease);
                        attachIfPersisting(portLease);
                        requireState(ssrcLease.rereadExact(),
                                OutboundRtpLeaseValueCodec.State.ATTACHED);
                        requireState(portLease.rereadExact(),
                                OutboundRtpLeaseValueCodec.State.ATTACHED);
                        return Outcome.APPLIED;
                    }));
        } catch (OutboundRtpLeaseValueCodec.LeaseGuardException guardFailure) {
            return guardFailure.failure() == OutboundRtpLeaseValueCodec.GuardFailure.LOCK_UNAVAILABLE
                    || guardFailure.failure()
                    == OutboundRtpLeaseValueCodec.GuardFailure.TRANSITION_UNKNOWN
                    ? Outcome.LOCK_UNAVAILABLE : Outcome.FENCE_LOST_AFTER_WRITE;
        } catch (RuntimeException unavailable) {
            return Outcome.LOCK_UNAVAILABLE;
        }
    }

    /** Read-only exact fence used immediately before sending a success response or starting RTP. */
    public Outcome verifyAttached(
            SsrcPoolManager.OutboundLeaseClaim ssrcClaim,
            SendRtpPortManager.PortLeaseClaim portClaim) {
        if (ssrcClaim == null || portClaim == null || !sameResourceGeneration(ssrcClaim, portClaim)) {
            return Outcome.OWNER_MISMATCH;
        }
        try {
            return ssrcPoolManager.withPersistingOrAttachedOutboundLease(ssrcClaim, ssrcLease ->
                    sendRtpPortManager.withPersistingOrAttachedLease(portClaim, portLease -> {
                        requireState(ssrcLease.rereadExact(),
                                OutboundRtpLeaseValueCodec.State.ATTACHED);
                        requireState(portLease.rereadExact(),
                                OutboundRtpLeaseValueCodec.State.ATTACHED);
                        return Outcome.APPLIED;
                    }));
        } catch (OutboundRtpLeaseValueCodec.LeaseGuardException guardFailure) {
            return guardFailure.failure() == OutboundRtpLeaseValueCodec.GuardFailure.LOCK_UNAVAILABLE
                    || guardFailure.failure()
                    == OutboundRtpLeaseValueCodec.GuardFailure.TRANSITION_UNKNOWN
                    ? Outcome.LOCK_UNAVAILABLE : Outcome.FENCE_LOST_AFTER_WRITE;
        } catch (RuntimeException unavailable) {
            return Outcome.LOCK_UNAVAILABLE;
        }
    }

    /** Ensure a durable session's exact PERSISTING leases are ATTACHED, or verify idempotently. */
    public Outcome ensureAttached(SendRtpInfo session) {
        try {
            SessionClaims claims = snapshotSession(session);
            return claims == null ? Outcome.OWNER_MISMATCH
                    : completePersistedFence(claims.ssrc(), claims.port());
        } catch (OutboundRtpLeaseValueCodec.LeaseGuardException failure) {
            return failure.failure() == OutboundRtpLeaseValueCodec.GuardFailure.OWNER_MISMATCH
                    ? Outcome.OWNER_MISMATCH : Outcome.LOCK_UNAVAILABLE;
        } catch (IllegalArgumentException invalid) {
            return Outcome.OWNER_MISMATCH;
        } catch (RuntimeException unavailable) {
            return Outcome.LOCK_UNAVAILABLE;
        }
    }

    /** Read-only exact ATTACHED check for retransmit, start and recovery gates. */
    public Outcome verifyAttached(SendRtpInfo session) {
        try {
            SessionClaims claims = snapshotSession(session);
            return claims == null ? Outcome.OWNER_MISMATCH
                    : verifyAttached(claims.ssrc(), claims.port());
        } catch (OutboundRtpLeaseValueCodec.LeaseGuardException failure) {
            return failure.failure() == OutboundRtpLeaseValueCodec.GuardFailure.OWNER_MISMATCH
                    ? Outcome.OWNER_MISMATCH : Outcome.LOCK_UNAVAILABLE;
        } catch (IllegalArgumentException invalid) {
            return Outcome.OWNER_MISMATCH;
        } catch (RuntimeException unavailable) {
            return Outcome.LOCK_UNAVAILABLE;
        }
    }

    private SessionClaims snapshotSession(SendRtpInfo session) {
        Objects.requireNonNull(session, "session");
        String resourceLeaseId = requireText(
                session.getResourceLeaseId(), "session.resourceLeaseId");
        String media = requireText(session.getMediaIdentification(), "session.mediaIdentification");
        String ssrc = requireText(session.getSsrc(), "session.ssrc");
        String callId = requireText(session.getCallId(), "session.callId");
        SsrcPoolManager.OutboundLeaseClaim ssrcClaim = ssrcPoolManager.snapshotOutboundLease(
                media, ssrc, OutboundRtpLeaseValueCodec.ssrcOwner(resourceLeaseId, callId));
        if (ssrcClaim == null) return null;
        SendRtpPortManager.PortLeaseClaim portClaim = sendRtpPortManager.snapshotLease(
                media, session.getLocalPort(), session);
        return portClaim == null ? null : new SessionClaims(ssrcClaim, portClaim);
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }

    private <T> Result<T> persistWhileLocked(
            SsrcPoolManager.OutboundLeaseClaim ssrcClaim,
            SendRtpPortManager.PortLeaseClaim portClaim,
            OutboundRtpLeaseValueCodec.LockedLease ssrcLease,
            OutboundRtpLeaseValueCodec.LockedLease portLease,
            PersistCallback<T> callback) {
        OutboundRtpLeaseValueCodec.LeaseValue currentSsrc = ssrcLease.rereadExact();
        OutboundRtpLeaseValueCodec.LeaseValue currentPort = portLease.rereadExact();
        requireState(currentSsrc, OutboundRtpLeaseValueCodec.State.CLAIMED);
        requireState(currentPort, OutboundRtpLeaseValueCodec.State.CLAIMED);
        long now = clock.getAsLong();
        long latestStart = Math.min(
                currentSsrc.persistStartDeadlineEpochMillis(),
                currentPort.persistStartDeadlineEpochMillis());
        if (now <= 0L || now > latestStart) {
            throw new OutboundRtpLeaseValueCodec.LeaseGuardException(
                    OutboundRtpLeaseValueCodec.GuardFailure.LEASE_EXPIRED,
                    "combined resource persist-start deadline elapsed");
        }
        ssrcLease.transition(OutboundRtpLeaseValueCodec.State.CLAIMED,
                OutboundRtpLeaseValueCodec.State.PERSISTING);
        portLease.transition(OutboundRtpLeaseValueCodec.State.CLAIMED,
                OutboundRtpLeaseValueCodec.State.PERSISTING);

        CallbackResult<T> callbackResult;
        try {
            callbackResult = callback.execute();
        } catch (RuntimeException outcomeUnavailable) {
            return new Result<>(Outcome.OUTCOME_UNKNOWN, null);
        }
        if (callbackResult == null || callbackResult.status() == CallbackStatus.UNKNOWN) {
            return new Result<>(Outcome.OUTCOME_UNKNOWN,
                    callbackResult == null ? null : callbackResult.value());
        }
        if (callbackResult.status() == CallbackStatus.REJECTED) {
            return new Result<>(Outcome.CALLBACK_REJECTED, callbackResult.value());
        }

        try {
            requireState(ssrcLease.rereadExact(), OutboundRtpLeaseValueCodec.State.PERSISTING);
            requireState(portLease.rereadExact(), OutboundRtpLeaseValueCodec.State.PERSISTING);
            ssrcLease.transition(OutboundRtpLeaseValueCodec.State.PERSISTING,
                    OutboundRtpLeaseValueCodec.State.ATTACHED);
            portLease.transition(OutboundRtpLeaseValueCodec.State.PERSISTING,
                    OutboundRtpLeaseValueCodec.State.ATTACHED);
            requireState(ssrcLease.rereadExact(), OutboundRtpLeaseValueCodec.State.ATTACHED);
            requireState(portLease.rereadExact(), OutboundRtpLeaseValueCodec.State.ATTACHED);
            return new Result<>(Outcome.APPLIED, callbackResult.value());
        } catch (RuntimeException fenceLost) {
            return new Result<>(Outcome.FENCE_LOST_AFTER_WRITE, callbackResult.value());
        }
    }

    private static void requireState(OutboundRtpLeaseValueCodec.LeaseValue value,
                                     OutboundRtpLeaseValueCodec.State expected) {
        if (value == null || value.state() != expected) {
            if (value != null
                    && value.state() == OutboundRtpLeaseValueCodec.State.RECONCILING) {
                throw new OutboundRtpLeaseValueCodec.LeaseGuardException(
                        OutboundRtpLeaseValueCodec.GuardFailure.TRANSITION_UNKNOWN,
                        "exact resource lease is temporarily being reconciled");
            }
            throw new OutboundRtpLeaseValueCodec.LeaseGuardException(
                    OutboundRtpLeaseValueCodec.GuardFailure.OWNER_MISMATCH,
                    "resource lease state changed during final fence");
        }
    }

    private static void attachIfPersisting(OutboundRtpLeaseValueCodec.LockedLease lease) {
        OutboundRtpLeaseValueCodec.LeaseValue current = lease.rereadExact();
        if (current.state() == OutboundRtpLeaseValueCodec.State.PERSISTING) {
            lease.transition(OutboundRtpLeaseValueCodec.State.PERSISTING,
                    OutboundRtpLeaseValueCodec.State.ATTACHED);
        } else {
            requireState(current, OutboundRtpLeaseValueCodec.State.ATTACHED);
        }
    }

    private static boolean sameResourceGeneration(
            SsrcPoolManager.OutboundLeaseClaim ssrcClaim,
            SendRtpPortManager.PortLeaseClaim portClaim) {
        if (ssrcClaim.tenantId() != portClaim.tenantId()
                || !Objects.equals(ssrcClaim.mediaIdentification(),
                portClaim.mediaIdentification())) {
            return false;
        }
        try {
            OutboundRtpLeaseValueCodec.SsrcOwner ssrcOwner =
                    OutboundRtpLeaseValueCodec.decodeSsrcOwner(ssrcClaim.owner());
            OutboundRtpLeaseValueCodec.PortOwner portOwner =
                    OutboundRtpLeaseValueCodec.decodePortOwner(portClaim.owner());
            return Objects.equals(ssrcOwner.resourceLeaseId(), portOwner.resourceLeaseId())
                    && Objects.equals(ssrcOwner.callId(), portOwner.callId())
                    && Objects.equals(ssrcClaim.ssrc(), portOwner.ssrc());
        } catch (RuntimeException invalidOwner) {
            return false;
        }
    }

    private static Outcome map(OutboundRtpLeaseValueCodec.GuardFailure failure) {
        return switch (failure) {
            case OWNER_MISMATCH -> Outcome.OWNER_MISMATCH;
            case LEASE_EXPIRED -> Outcome.LEASE_EXPIRED;
            case LOCK_UNAVAILABLE -> Outcome.LOCK_UNAVAILABLE;
            case TRANSITION_UNKNOWN -> Outcome.OUTCOME_UNKNOWN;
        };
    }

    public enum Outcome {
        APPLIED,
        CALLBACK_REJECTED,
        OUTCOME_UNKNOWN,
        FENCE_LOST_AFTER_WRITE,
        LEASE_EXPIRED,
        OWNER_MISMATCH,
        LOCK_UNAVAILABLE
    }

    public enum CallbackStatus {
        APPLIED,
        REJECTED,
        UNKNOWN
    }

    public record CallbackResult<T>(CallbackStatus status, T value) {
        public CallbackResult {
            Objects.requireNonNull(status, "status");
        }
    }

    public record Result<T>(Outcome outcome, T value) {
        public Result {
            Objects.requireNonNull(outcome, "outcome");
        }
    }

    @FunctionalInterface
    public interface PersistCallback<T> {
        CallbackResult<T> execute();
    }

    private record SessionClaims(SsrcPoolManager.OutboundLeaseClaim ssrc,
                                 SendRtpPortManager.PortLeaseClaim port) {
    }
}
