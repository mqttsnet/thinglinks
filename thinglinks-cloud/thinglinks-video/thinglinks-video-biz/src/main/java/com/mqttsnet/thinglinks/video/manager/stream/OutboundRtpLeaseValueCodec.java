package com.mqttsnet.thinglinks.video.manager.stream;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Stable, fail-closed wire codec for outbound SSRC and source-port lease values. */
public final class OutboundRtpLeaseValueCodec {

    public static final long CLAIM_WINDOW_MILLIS = 120_000L;
    public static final long PERSIST_WRITE_BUDGET_MILLIS = 45_000L;
    public static final long PERSIST_OUTCOME_WINDOW_MILLIS = 90_000L;

    private static final String FREE_LITERAL = "FREE|0|0:";

    private OutboundRtpLeaseValueCodec() {
    }

    public static String free() {
        return FREE_LITERAL;
    }

    public static String encode(State state, long claimedAtEpochMillis, String owner) {
        State expectedState = Objects.requireNonNull(state, "state");
        if (expectedState == State.FREE || expectedState == State.RECONCILING) {
            throw new IllegalArgumentException("occupied base state required");
        }
        return encodeOccupied(expectedState.name(), claimedAtEpochMillis, owner);
    }

    public static String encodeReconciling(State originalState, long claimedAtEpochMillis,
                                           String owner) {
        State original = Objects.requireNonNull(originalState, "originalState");
        if (!original.reconcileEligible()) {
            throw new IllegalArgumentException("reconcile origin must be an occupied base state");
        }
        return encodeOccupied("RECONCILING_" + original.name(), claimedAtEpochMillis, owner);
    }

    private static String encodeOccupied(String wireState, long claimedAtEpochMillis,
                                         String owner) {
        if (claimedAtEpochMillis <= 0L) {
            throw new IllegalArgumentException("claimedAtEpochMillis must be positive");
        }
        String canonicalOwner = requireText(owner, "owner");
        return wireState + "|" + claimedAtEpochMillis + "|"
                + canonicalOwner.length() + ":" + canonicalOwner;
    }

    public static LeaseValue decode(String raw, long nowEpochMillis) {
        if (nowEpochMillis <= 0L) {
            throw new IllegalArgumentException("nowEpochMillis must be positive");
        }
        if (FREE_LITERAL.equals(raw)) {
            return new LeaseValue(State.FREE, null, 0L, "");
        }
        String value = requireText(raw, "raw");
        int stateEnd = value.indexOf('|');
        int timeEnd = stateEnd < 0 ? -1 : value.indexOf('|', stateEnd + 1);
        if (stateEnd <= 0 || timeEnd <= stateEnd + 1) {
            throw new IllegalArgumentException("lease value is malformed");
        }
        String stateToken = value.substring(0, stateEnd);
        long claimedAt = parseCanonicalPositiveLong(
                value.substring(stateEnd + 1, timeEnd), "claimedAtEpochMillis");
        if (claimedAt > nowEpochMillis) {
            throw new IllegalArgumentException("claimedAtEpochMillis is in the future");
        }
        String owner = parseLengthPayload(value.substring(timeEnd + 1));

        State state;
        State origin = null;
        if (stateToken.startsWith("RECONCILING_")) {
            String originName = stateToken.substring("RECONCILING_".length());
            try {
                origin = State.valueOf(originName);
            } catch (IllegalArgumentException invalidOrigin) {
                throw new IllegalArgumentException("invalid reconcile origin", invalidOrigin);
            }
            if (!origin.reconcileEligible()) {
                throw new IllegalArgumentException("invalid reconcile origin");
            }
            state = State.RECONCILING;
        } else {
            try {
                state = State.valueOf(stateToken);
            } catch (IllegalArgumentException invalidState) {
                throw new IllegalArgumentException("invalid lease state", invalidState);
            }
            if (!state.reconcileEligible()) {
                throw new IllegalArgumentException("invalid occupied lease state");
            }
        }
        return new LeaseValue(state, origin, claimedAt, owner);
    }

    public static String ssrcOwner(String resourceLeaseId, String callId) {
        return component(resourceLeaseId, "resourceLeaseId") + component(callId, "callId");
    }

    public static String portOwner(String resourceLeaseId, String ssrc, String callId) {
        return component(resourceLeaseId, "resourceLeaseId")
                + component(requireSsrc(ssrc), "ssrc")
                + component(callId, "callId");
    }

    public static SsrcOwner decodeSsrcOwner(String owner) {
        List<String> components = decodeComponents(owner, 2);
        return new SsrcOwner(components.get(0), components.get(1));
    }

    public static PortOwner decodePortOwner(String owner) {
        List<String> components = decodeComponents(owner, 3);
        return new PortOwner(components.get(0), requireSsrc(components.get(1)), components.get(2));
    }

    private static String component(String value, String name) {
        String text = requireText(value, name);
        return text.length() + ":" + text;
    }

    private static List<String> decodeComponents(String owner, int expectedCount) {
        String text = requireText(owner, "owner");
        List<String> components = new ArrayList<>(expectedCount);
        int offset = 0;
        for (int count = 0; count < expectedCount; count++) {
            int separator = text.indexOf(':', offset);
            if (separator <= offset) {
                throw new IllegalArgumentException("owner component length is missing");
            }
            int length = parseCanonicalPositiveInt(text.substring(offset, separator), "component length");
            int start = separator + 1;
            int end;
            try {
                end = Math.addExact(start, length);
            } catch (ArithmeticException overflow) {
                throw new IllegalArgumentException("owner component length overflows", overflow);
            }
            if (end > text.length()) {
                throw new IllegalArgumentException("owner component is truncated");
            }
            components.add(requireText(text.substring(start, end), "owner component"));
            offset = end;
        }
        if (offset != text.length()) {
            throw new IllegalArgumentException("owner contains trailing components");
        }
        return List.copyOf(components);
    }

    private static String parseLengthPayload(String value) {
        int separator = value.indexOf(':');
        if (separator <= 0) {
            throw new IllegalArgumentException("owner length is missing");
        }
        int length = parseCanonicalPositiveInt(value.substring(0, separator), "owner length");
        String owner = value.substring(separator + 1);
        if (owner.length() != length) {
            throw new IllegalArgumentException("owner length does not match payload");
        }
        return requireText(owner, "owner");
    }

    private static int parseCanonicalPositiveInt(String value, String name) {
        long parsed = parseCanonicalPositiveLong(value, name);
        if (parsed > Integer.MAX_VALUE) {
            throw new IllegalArgumentException(name + " exceeds integer range");
        }
        return (int) parsed;
    }

    private static long parseCanonicalPositiveLong(String value, String name) {
        if (value == null || value.isEmpty() || (value.length() > 1 && value.charAt(0) == '0')) {
            throw new IllegalArgumentException(name + " is not canonical");
        }
        long parsed = 0L;
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (character < '0' || character > '9') {
                throw new IllegalArgumentException(name + " must contain ASCII digits");
            }
            try {
                parsed = Math.addExact(Math.multiplyExact(parsed, 10L), character - '0');
            } catch (ArithmeticException overflow) {
                throw new IllegalArgumentException(name + " overflows", overflow);
            }
        }
        if (parsed <= 0L) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return parsed;
    }

    private static String requireSsrc(String ssrc) {
        String value = requireText(ssrc, "ssrc");
        if (value.length() != 10 || (value.charAt(0) != '0' && value.charAt(0) != '1')) {
            throw new IllegalArgumentException("ssrc must be a ten-digit GB28181 value");
        }
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (character < '0' || character > '9') {
                throw new IllegalArgumentException("ssrc must contain ASCII digits only");
            }
        }
        return value;
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank() || !value.equals(value.trim())) {
            throw new IllegalArgumentException(name + " must be non-blank without edge whitespace");
        }
        return value;
    }

    public enum State {
        FREE,
        CLAIMED,
        PERSISTING,
        ATTACHED,
        PREPARED,
        RECONCILING;

        private boolean reconcileEligible() {
            return this == CLAIMED || this == PERSISTING || this == ATTACHED || this == PREPARED;
        }
    }

    public enum GuardFailure {
        OWNER_MISMATCH,
        LEASE_EXPIRED,
        LOCK_UNAVAILABLE,
        TRANSITION_UNKNOWN
    }

    public static final class LeaseGuardException extends RuntimeException {
        private final GuardFailure failure;

        public LeaseGuardException(GuardFailure failure, String message) {
            super(message);
            this.failure = Objects.requireNonNull(failure, "failure");
        }

        public LeaseGuardException(GuardFailure failure, String message, Throwable cause) {
            super(message, cause);
            this.failure = Objects.requireNonNull(failure, "failure");
        }

        public GuardFailure failure() {
            return failure;
        }
    }

    public interface LockedLease {
        LeaseValue rereadExact();

        void transition(State expectedState, State targetState);
    }

    @FunctionalInterface
    public interface LockedLeaseAction<T> {
        T execute(LockedLease lease);
    }

    public record LeaseValue(State state, State reconcileOrigin,
                             long claimedAtEpochMillis, String owner) {
        public long claimDeadlineEpochMillis() {
            return deadline(CLAIM_WINDOW_MILLIS);
        }

        public long persistStartDeadlineEpochMillis() {
            return deadline(CLAIM_WINDOW_MILLIS - PERSIST_WRITE_BUDGET_MILLIS);
        }

        public long orphanNotBeforeEpochMillis() {
            return deadline(CLAIM_WINDOW_MILLIS - PERSIST_WRITE_BUDGET_MILLIS
                    + PERSIST_OUTCOME_WINDOW_MILLIS);
        }

        private long deadline(long delta) {
            if (state == State.FREE) {
                throw new IllegalStateException("FREE lease has no deadline");
            }
            try {
                return Math.addExact(claimedAtEpochMillis, delta);
            } catch (ArithmeticException overflow) {
                throw new IllegalArgumentException("lease deadline overflows", overflow);
            }
        }
    }

    public record SsrcOwner(String resourceLeaseId, String callId) {
    }

    public record PortOwner(String resourceLeaseId, String ssrc, String callId) {
    }
}
