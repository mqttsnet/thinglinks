package com.mqttsnet.thinglinks.video.manager.stream;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class OutboundRtpLeaseValueCodecTest {

    private static final long NOW = 1_000_000L;
    private static final long CLAIMED_AT = 900_000L;

    @Test
    void leaseStatesRoundTripThroughStableLiteralFormat() {
        String owner = OutboundRtpLeaseValueCodec.ssrcOwner("lease:1", "call|a");

        assertEquals("7:lease:16:call|a", owner);
        assertEquals("FREE|0|0:", OutboundRtpLeaseValueCodec.free());

        String claimed = OutboundRtpLeaseValueCodec.encode(
                OutboundRtpLeaseValueCodec.State.CLAIMED, CLAIMED_AT, owner);
        assertEquals("CLAIMED|900000|17:7:lease:16:call|a", claimed);

        OutboundRtpLeaseValueCodec.LeaseValue decoded =
                OutboundRtpLeaseValueCodec.decode(claimed, NOW);
        assertEquals(OutboundRtpLeaseValueCodec.State.CLAIMED, decoded.state());
        assertEquals(null, decoded.reconcileOrigin());
        assertEquals(CLAIMED_AT, decoded.claimedAtEpochMillis());
        assertEquals(owner, decoded.owner());

        for (OutboundRtpLeaseValueCodec.State state : new OutboundRtpLeaseValueCodec.State[]{
                OutboundRtpLeaseValueCodec.State.PERSISTING,
                OutboundRtpLeaseValueCodec.State.ATTACHED,
                OutboundRtpLeaseValueCodec.State.PREPARED}) {
            assertEquals(state, OutboundRtpLeaseValueCodec.decode(
                    OutboundRtpLeaseValueCodec.encode(state, CLAIMED_AT, owner), NOW).state());
        }
    }

    @Test
    void reconcilingValueRetainsOriginalStateAndCanResumeAfterRestart() {
        String owner = OutboundRtpLeaseValueCodec.ssrcOwner("lease-1", "call-1");
        String raw = OutboundRtpLeaseValueCodec.encodeReconciling(
                OutboundRtpLeaseValueCodec.State.ATTACHED, CLAIMED_AT, owner);

        assertEquals("RECONCILING_ATTACHED|900000|17:7:lease-16:call-1", raw);
        OutboundRtpLeaseValueCodec.LeaseValue decoded =
                OutboundRtpLeaseValueCodec.decode(raw, NOW);
        assertEquals(OutboundRtpLeaseValueCodec.State.RECONCILING, decoded.state());
        assertEquals(OutboundRtpLeaseValueCodec.State.ATTACHED, decoded.reconcileOrigin());
        assertEquals(owner, decoded.owner());
    }

    @Test
    void canonicalOwnersPreserveLeaseGenerationSsrcAndDelimiterRichCallId() {
        String ssrcOwner = OutboundRtpLeaseValueCodec.ssrcOwner("lease:1", "call|a");
        String portOwner = OutboundRtpLeaseValueCodec.portOwner(
                "lease:1", "0123400001", "call|a");

        assertEquals(new OutboundRtpLeaseValueCodec.SsrcOwner("lease:1", "call|a"),
                OutboundRtpLeaseValueCodec.decodeSsrcOwner(ssrcOwner));
        assertEquals(new OutboundRtpLeaseValueCodec.PortOwner(
                        "lease:1", "0123400001", "call|a"),
                OutboundRtpLeaseValueCodec.decodePortOwner(portOwner));
        assertEquals("7:lease:110:01234000016:call|a", portOwner);
    }

    @Test
    void deadlinesRetainCreationWriteAndOutcomeUncertainWindows() {
        OutboundRtpLeaseValueCodec.LeaseValue lease = OutboundRtpLeaseValueCodec.decode(
                OutboundRtpLeaseValueCodec.encode(
                        OutboundRtpLeaseValueCodec.State.CLAIMED,
                        CLAIMED_AT,
                        OutboundRtpLeaseValueCodec.ssrcOwner("lease-1", "call-1")),
                NOW);

        assertEquals(1_020_000L, lease.claimDeadlineEpochMillis());
        assertEquals(975_000L, lease.persistStartDeadlineEpochMillis());
        assertEquals(1_065_000L, lease.orphanNotBeforeEpochMillis());
    }

    @Test
    void malformedOrFutureLeaseValuesFailClosed() {
        assertThrows(IllegalArgumentException.class,
                () -> OutboundRtpLeaseValueCodec.decode("FREE", NOW));
        assertThrows(IllegalArgumentException.class,
                () -> OutboundRtpLeaseValueCodec.decode("CLAIMED|900000|99:short", NOW));
        assertThrows(IllegalArgumentException.class,
                () -> OutboundRtpLeaseValueCodec.decode("CLAIMED|1000001|1:a", NOW));
        assertThrows(IllegalArgumentException.class,
                () -> OutboundRtpLeaseValueCodec.encodeReconciling(
                        OutboundRtpLeaseValueCodec.State.RECONCILING, CLAIMED_AT, "owner"));
        assertThrows(IllegalArgumentException.class,
                () -> OutboundRtpLeaseValueCodec.decodePortOwner("7:lease-13:bad6:call-a"));
    }
}
