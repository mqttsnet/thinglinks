package com.mqttsnet.thinglinks.video.media.common;

/** Carries completed organization counts after one or more organizations failed. */
public final class MediaHeartbeatExecutionException extends IllegalStateException {

    private final MediaHeartbeatResult result;

    public MediaHeartbeatExecutionException(String message, MediaHeartbeatResult result,
                                            Throwable cause) {
        super(message, cause);
        this.result = result;
    }

    public MediaHeartbeatResult result() {
        return result;
    }
}
