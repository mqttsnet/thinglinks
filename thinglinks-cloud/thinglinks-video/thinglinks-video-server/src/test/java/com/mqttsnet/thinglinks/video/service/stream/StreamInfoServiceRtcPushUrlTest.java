package com.mqttsnet.thinglinks.video.service.stream;

import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.common.exception.code.BusinessExceptionCode;
import com.mqttsnet.thinglinks.video.controller.anytenant.ZlmHookAnyTenantController;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.dto.media.stream.StreamInfo;
import com.mqttsnet.thinglinks.video.manager.stream.StreamInfoManager;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import java.lang.reflect.Field;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

@ExtendWith(MockitoExtension.class)
class StreamInfoServiceRtcPushUrlTest {

    private final StreamInfoService service = new StreamInfoService(
            mock(StreamInfoManager.class), mock(VideoMediaServerService.class));

    @Test
    void buildsAnRtcsPushUrlForTheSelectedMediaNodeAndUtf8EncodesCredentials() {
        VideoMediaServerResultDTO mediaServer = mediaServer(
                "zlm-secure@1", "media.example.invalid", 80, 443);

        String publishUrl = service.buildRtcPushUrl(
                mediaServer,
                "talk",
                "device_34020000001320000001",
                "session/?&中文",
                "token+/%?=&中文");

        assertEquals("https://media.example.invalid:443/index/api/webrtc"
                        + "?app=talk&stream=device_34020000001320000001&type=push"
                        + "&sessionId=session%2F%3F%26%E4%B8%AD%E6%96%87"
                        + "&publishToken=token%2B%2F%25%3F%3D%26%E4%B8%AD%E6%96%87",
                publishUrl);
    }

    @Test
    void prefersRtcsWhenBothSecureAndPlainRtcPortsExist() {
        String publishUrl = service.buildRtcPushUrl(
                mediaServer("zlm-secure@1", "media.example.invalid", 8080, 8443),
                "talk", "device_channel", "session-1", "token-1");

        assertTrue(publishUrl.startsWith("https://media.example.invalid:8443/"));
    }

    @Test
    void rejectsPlainRtcForANonLoopbackMediaHost() {
        BizException failure = assertThrows(BizException.class, () -> service.buildRtcPushUrl(
                mediaServer("zlm-insecure@1", "media.example.invalid", 8080, null),
                "talk", "device_channel", "session-1", "token-1"));

        assertEquals(BusinessExceptionCode.VIDEO_MEDIA_SERVER_UNAVAILABLE.getCode(), failure.getCode());
        assertEquals(BusinessExceptionCode.VIDEO_MEDIA_SERVER_UNAVAILABLE.getMsg(), failure.getMessage());
    }

    @Test
    void permitsPlainRtcForAnExactLoopbackHostWhenNoSecurePortExists() {
        String publishUrl = service.buildRtcPushUrl(
                mediaServer("zlm-local@1", "localhost", 8080, null),
                "talk", "device_channel", "session-1", "token-1");

        assertEquals("http://localhost:8080/index/api/webrtc"
                        + "?app=talk&stream=device_channel&type=push"
                        + "&sessionId=session-1&publishToken=token-1",
                publishUrl);
    }

    @Test
    void rejectsMissingOrUnsafeMediaNodeConfiguration() {
        assertMediaUnavailable(null);
        assertMediaUnavailable(mediaServer("zlm-blank@1", " ", 8080, 8443));
        assertMediaUnavailable(mediaServer("zlm-no-port@1", "localhost", null, null));
        assertMediaUnavailable(mediaServer("zlm-bad-port@1", "localhost", 65_536, null));
        assertMediaUnavailable(mediaServer("zlm-host-injection@1", "localhost/path", 8080, null));
    }

    @Test
    void rejectsEveryNonCanonicalMediaIdentityAsAnUnavailableNode() {
        assertMediaUnavailable(mediaServer(null, "localhost", 8080, null));
        assertMediaUnavailable(mediaServer("", "localhost", 8080, null));
        for (String invalidIdentity : List.of(
                " zlm@1",
                "zlm @1",
                "zlm@1 ",
                "媒体@1",
                "zlm@@1",
                "zlm@0",
                "zlm@01",
                "zlm@9223372036854775808",
                "a".repeat(254) + "@1")) {
            assertMediaUnavailable(mediaServer(invalidIdentity, "localhost", 8080, null));
        }
    }

    @Test
    void rejectsPathOrQueryInjectionAndUnboundedCredentials() {
        VideoMediaServerResultDTO mediaServer = mediaServer(
                "zlm-secure@1", "media.example.invalid", 80, 443);

        assertThrows(BizException.class, () -> service.buildRtcPushUrl(
                mediaServer, "talk/evil", "device_channel", "session-1", "token-1"));
        assertThrows(BizException.class, () -> service.buildRtcPushUrl(
                mediaServer, "talk", "device?channel=x", "session-1", "token-1"));
        assertThrows(BizException.class, () -> service.buildRtcPushUrl(
                mediaServer, "talk", "device_channel", "", "token-1"));
        assertThrows(BizException.class, () -> service.buildRtcPushUrl(
                mediaServer, "talk", "device_channel", "session 1", "token-1"));
        assertThrows(BizException.class, () -> service.buildRtcPushUrl(
                mediaServer, "talk", "device_channel", "session-1\r\nInjected: yes", "token-1"));
        assertThrows(BizException.class, () -> service.buildRtcPushUrl(
                mediaServer, "talk", "device_channel", "session-1", "token\nvalue"));
        assertThrows(BizException.class, () -> service.buildRtcPushUrl(
                mediaServer, "talk", "device_channel", "session-1", "token\tvalue"));
        assertThrows(BizException.class, () -> service.buildRtcPushUrl(
                mediaServer, "talk", "device_channel", "s".repeat(129), "token-1"));
        assertThrows(BizException.class, () -> service.buildRtcPushUrl(
                mediaServer, "talk", "device_channel", "session-1", "t".repeat(257)));
    }

    @Test
    void acceptsEncodedHookParamsAtTheExactParserLimit() {
        String sessionId = "中".repeat(128);
        String publishToken = "中".repeat(96) + "a".repeat(7);

        String publishUrl = service.buildRtcPushUrl(
                mediaServer("zlm-secure@1", "media.example.invalid", 80, 443),
                "talk", "device_channel", sessionId, publishToken);

        int credentialStart = publishUrl.indexOf("&sessionId=");
        assertTrue(credentialStart > 0);
        assertEquals(StreamInfoService.MAX_HOOK_PARAMS_LENGTH,
                1 + publishUrl.substring(credentialStart + 1).length());
    }

    @Test
    void rejectsEncodedHookParamsOneCharacterOverTheParserLimit() {
        String sessionId = "中".repeat(128);
        String publishToken = "中".repeat(96) + "a".repeat(8);

        assertThrows(BizException.class, () -> service.buildRtcPushUrl(
                mediaServer("zlm-secure@1", "media.example.invalid", 80, 443),
                "talk", "device_channel", sessionId, publishToken));
    }

    @Test
    void encodedParamsLimitMatchesTheHookParserContract() throws ReflectiveOperationException {
        Field hookLimit = ZlmHookAnyTenantController.class.getDeclaredField("MAX_PARAMS_LENGTH");
        hookLimit.setAccessible(true);

        assertEquals(hookLimit.getInt(null), StreamInfoService.MAX_HOOK_PARAMS_LENGTH);
    }

    @Test
    void existingStreamInfoBuilderStillBuildsRtcPlaybackUrls() {
        VideoMediaServerResultDTO mediaServer = mediaServer(
                "zlm-secure@1", "media.example.invalid", 80, 443);

        StreamInfo streamInfo = service.buildStreamInfo(
                mediaServer,
                "34020000001110000001",
                "34020000001320000001",
                "rtp",
                "0123400001",
                "call-1");

        assertNotNull(streamInfo.getRtcs());
        assertEquals("https://media.example.invalid:443/index/api/webrtc"
                        + "?app=rtp&stream=0123400001&type=play&callId=call-1",
                streamInfo.getRtcs().getUrl());
    }

    private void assertMediaUnavailable(VideoMediaServerResultDTO mediaServer) {
        BizException failure = assertThrows(BizException.class, () -> service.buildRtcPushUrl(
                mediaServer, "talk", "device_channel", "session-1", "token-1"));
        assertEquals(BusinessExceptionCode.VIDEO_MEDIA_SERVER_UNAVAILABLE.getCode(), failure.getCode());
    }

    private VideoMediaServerResultDTO mediaServer(String mediaIdentification,
                                                  String streamHost,
                                                  Integer httpPort,
                                                  Integer httpSslPort) {
        return new VideoMediaServerResultDTO()
                .setMediaIdentification(mediaIdentification)
                .setHost(streamHost)
                .setStreamHost(streamHost)
                .setHttpPort(httpPort)
                .setHttpSslPort(httpSslPort);
    }
}
