package com.mqttsnet.thinglinks.video.record.common;

/** Plan-level aggregate and cleaned-file count for one expiry-cleanup invocation. */
public record RecordCleanupResult(int processed, int succeeded, int failed, int cleaned) {

    public RecordCleanupResult {
        if (processed < 0 || succeeded < 0 || failed < 0 || cleaned < 0
                || processed != succeeded + failed) {
            throw new IllegalArgumentException("invalid record cleanup counts");
        }
    }
}
