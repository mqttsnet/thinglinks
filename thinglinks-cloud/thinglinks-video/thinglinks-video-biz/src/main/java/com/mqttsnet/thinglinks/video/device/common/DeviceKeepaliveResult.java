package com.mqttsnet.thinglinks.video.device.common;

/** Device-level aggregate for one keepalive-timeout scan. */
public record DeviceKeepaliveResult(int processed, int timedOut, int succeeded, int failed) {

    public DeviceKeepaliveResult {
        if (processed < 0 || timedOut < 0 || succeeded < 0 || failed < 0
                || timedOut > processed || succeeded > timedOut
                || succeeded + failed > processed) {
            throw new IllegalArgumentException("invalid device keepalive counts");
        }
    }
}
