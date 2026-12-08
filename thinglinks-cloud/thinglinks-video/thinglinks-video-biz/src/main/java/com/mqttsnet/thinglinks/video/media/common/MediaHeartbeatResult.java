package com.mqttsnet.thinglinks.video.media.common;

/** 一次媒体心跳的节点级聚合结果。 */
public record MediaHeartbeatResult(int processed, int succeeded, int failed) {

    public MediaHeartbeatResult {
        if (processed < 0 || succeeded < 0 || failed < 0
                || processed != succeeded + failed) {
            throw new IllegalArgumentException("invalid media heartbeat counts");
        }
    }

    public static MediaHeartbeatResult empty() {
        return new MediaHeartbeatResult(0, 0, 0);
    }

    public MediaHeartbeatResult plus(MediaHeartbeatResult other) {
        if (other == null) {
            throw new IllegalArgumentException("other result must not be null");
        }
        return new MediaHeartbeatResult(
                processed + other.processed,
                succeeded + other.succeeded,
                failed + other.failed);
    }
}
