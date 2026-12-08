package com.mqttsnet.thinglinks.video.service.stream.talk;

import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;

import java.util.Objects;

/**
 * Description:
 * 国标对讲依赖的那一路在播实时流的快照。
 *
 * <p>事务侧与流缓存侧的投影都记下来，是为了会话占位之后能逐字段比对：
 * 只比 callId 的话，这中间流被换成同 callId 的另一路也发现不了。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-10
 */
record PlaySnapshot(String callId,
                                String mediaIdentification,
                                String transactionApp,
                                String transactionStream,
                                String cachedCallId,
                                String cachedServerId,
                                String cachedApp,
                                String cachedStream,
                                VideoMediaServerResultDTO mediaServer) {

        boolean sameIdentity(PlaySnapshot other) {
            return other != null
                    && Objects.equals(callId, other.callId)
                    && Objects.equals(mediaIdentification, other.mediaIdentification)
                    && Objects.equals(transactionApp, other.transactionApp)
                    && Objects.equals(transactionStream, other.transactionStream)
                    && Objects.equals(cachedCallId, other.cachedCallId)
                    && Objects.equals(cachedServerId, other.cachedServerId)
                    && Objects.equals(cachedApp, other.cachedApp)
                    && Objects.equals(cachedStream, other.cachedStream);
        }
    }
