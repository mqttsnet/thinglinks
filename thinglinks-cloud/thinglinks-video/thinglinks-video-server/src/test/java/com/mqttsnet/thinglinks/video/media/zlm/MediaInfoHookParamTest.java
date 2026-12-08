package com.mqttsnet.thinglinks.video.media.zlm;

import com.mqttsnet.thinglinks.video.dto.media.zlm.MediaInfo;
import com.mqttsnet.thinglinks.video.dto.media.zlm.hook.OnStreamChangedHookParam;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Description:
 * ZLM {@code on_stream_changed} 回调转 {@link MediaInfo}。
 *
 * <p>ZLM 只发 {@code params} 这一个查询串，从不发 {@code paramMap}。若直接对
 * {@code getParamMap()} 取值，真实回调必然 NPE，回调返回 400。
 * 国标看不出问题——它的播放地址在 INVITE 时就定好了，不等这个回调；
 * 而 JT1078 是等回调才知道流就绪，于是表现成「终端推流一切正常、点播永远超时」。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-09
 */
class MediaInfoHookParamTest {

    @Test
    void rtpPushCallbackWithoutParamMapDoesNotBlowUp() {
        OnStreamChangedHookParam param = new OnStreamChangedHookParam();
        param.setApp("rtp");
        param.setStream("0000008627");
        param.setSchema("rtsp");
        param.setOriginTypeStr("rtp_push");

        MediaInfo mediaInfo = assertDoesNotThrow(() -> MediaInfo.getInstance(param, null, "zlm-a@1"));

        assertNotNull(mediaInfo.getParamMap(), "缺 paramMap 要落到空 map，不能是 null");
        assertEquals("0000008627", mediaInfo.getStream());
        assertNull(mediaInfo.getCallId());
    }

    @Test
    void callIdIsReadFromTheParamsQueryStringZlmActuallySends() {
        OnStreamChangedHookParam param = new OnStreamChangedHookParam();
        param.setApp("rtp");
        param.setStream("0000008627");
        param.setParams("callId=abc123&sessionId=s-1");

        MediaInfo mediaInfo = MediaInfo.getInstance(param, null, "zlm-a@1");

        assertEquals("abc123", mediaInfo.getCallId());
        assertEquals("s-1", mediaInfo.getParamMap().get("sessionId"));
    }

    @Test
    void explicitParamMapStillWins() {
        OnStreamChangedHookParam param = new OnStreamChangedHookParam();
        param.setApp("rtp");
        param.setStream("0000008627");
        param.setParamMap(Map.of("callId", "from-map"));
        param.setParams("callId=from-params");

        assertEquals("from-map", MediaInfo.getInstance(param, null, "zlm-a@1").getCallId());
    }
}
