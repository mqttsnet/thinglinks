package com.mqttsnet.thinglinks.video.media.zlm;

import com.alibaba.fastjson2.JSONObject;
import com.alibaba.fastjson2.JSONArray;
import com.mqttsnet.thinglinks.video.dto.gb28181.SendRtpInfo;
import com.mqttsnet.thinglinks.video.entity.media.VideoMediaServer;
import com.mqttsnet.thinglinks.video.enumeration.media.MediaServerCapabilityEnum;
import com.mqttsnet.thinglinks.video.media.common.MediaApiResult;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.ArgumentCaptor;

import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@DisplayName("ZLM typed RTP media-node contract")
@ExtendWith(MockitoExtension.class)
class ZlmMediaNodeRtpServiceTest {

    private ZlmRestClient restClient;
    private ZlmMediaNodeServiceImpl service;
    private VideoMediaServer mediaServer;

    @BeforeEach
    void setUp() {
        restClient = mock(ZlmRestClient.class);
        service = new ZlmMediaNodeServiceImpl(restClient);
        mediaServer = new VideoMediaServer().setMediaIdentification("zlm@tenant-a");
    }

    @Test
    @DisplayName("connectRtpServer uses the candidate-verified parameter names")
    void connectRtpServer_usesVerifiedParametersAndOnlyCodeZeroSucceeds() {
        when(restClient.get(eq(mediaServer), eq("connectRtpServer"), any()))
                .thenReturn(MediaApiResult.success(new JSONObject()))
                .thenReturn(MediaApiResult.fail(-1, "connect failed"));

        assertTrue(service.connectRtpServer(mediaServer, "stream-1", "192.0.2.10", 32000));
        assertFalse(service.connectRtpServer(mediaServer, "stream-1", "192.0.2.10", 32000));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> params = ArgumentCaptor.forClass(Map.class);
        verify(restClient, org.mockito.Mockito.times(2))
                .get(eq(mediaServer), eq("connectRtpServer"), params.capture());
        assertEquals(Map.of(
                "stream_id", "stream-1",
                "dst_url", "192.0.2.10",
                "dst_port", 32000
        ), params.getValue());
    }

    @Test
    @DisplayName("UDP active send maps every typed field and exposes local_port")
    void startSendRtp_udpActive_mapsTypedFieldsAndPreservesLocalPort() {
        JSONObject response = new JSONObject();
        response.put("local_port", 31000);
        MediaApiResult success = MediaApiResult.success(response);
        when(restClient.post(eq(mediaServer), eq("startSendRtp"), any())).thenReturn(success);

        SendRtpInfo info = rtpInfo(false, false);
        info.setPt(8);
        info.setUsePs(false);
        info.setOnlyAudio(true);
        info.setRtcp(true);

        MediaApiResult result = service.startSendRtp(mediaServer, info);

        assertSame(success, result);
        assertTrue(result.isSuccess());
        assertEquals(31000, result.getData().getIntValue("local_port"));
        JSONObject params = capturePostBody("startSendRtp");
        assertCommonParameters(params, info);
        assertEquals(1, params.getIntValue("is_udp"));
        assertEquals("198.51.100.20", params.getString("dst_url"));
        assertEquals(35000, params.getIntValue("dst_port"));
        assertEquals(1, params.getIntValue("udp_rtcp_timeout"));
    }

    @Test
    @DisplayName("TCP local-active send uses is_udp zero and a destination")
    void startSendRtp_tcpLocalActive_usesActiveApiAndDestination() {
        when(restClient.post(eq(mediaServer), eq("startSendRtp"), any()))
                .thenReturn(MediaApiResult.success(new JSONObject()));
        SendRtpInfo info = rtpInfo(true, false);

        assertTrue(service.startSendRtp(mediaServer, info).isSuccess());

        JSONObject params = capturePostBody("startSendRtp");
        assertCommonParameters(params, info);
        assertEquals(0, params.getIntValue("is_udp"));
        assertEquals("198.51.100.20", params.getString("dst_url"));
        assertEquals(35000, params.getIntValue("dst_port"));
        assertFalse(params.containsKey("udp_rtcp_timeout"));
    }

    @Test
    @DisplayName("peer setup active selects TCP passive API without destination fields")
    void startSendRtp_peerSetupActive_usesTcpPassiveWithoutDestinationAndPreservesLocalPort() {
        JSONObject response = new JSONObject();
        response.put("local_port", 32002);
        when(restClient.post(eq(mediaServer), eq("startSendRtpPassive"), any()))
                .thenReturn(MediaApiResult.success(response));
        SendRtpInfo info = rtpInfo(true, true);

        MediaApiResult result = service.startSendRtp(mediaServer, info);

        assertTrue(result.isSuccess());
        assertEquals(32002, result.getData().getIntValue("local_port"));

        JSONObject params = capturePostBody("startSendRtpPassive");
        assertCommonParameters(params, info);
        assertFalse(params.containsKey("is_udp"));
        assertFalse(params.containsKey("dst_url"));
        assertFalse(params.containsKey("dst_port"));
        assertFalse(params.containsKey("udp_rtcp_timeout"));
    }

    @Test
    @DisplayName("typed passive entry rejects an unsupported UDP-passive contract")
    void startSendRtpPassive_udp_throwsInsteadOfInventingContract() {
        SendRtpInfo info = rtpInfo(false, true);

        assertThrows(IllegalArgumentException.class,
                () -> service.startSendRtpPassive(mediaServer, info));
    }

    @Test
    @DisplayName("negative passive-send code remains a failure")
    void startSendRtpPassive_negativeCode_isNotReportedAsSuccess() {
        MediaApiResult failure = MediaApiResult.fail(-301, "passive send rejected");
        when(restClient.post(eq(mediaServer), eq("startSendRtpPassive"), any())).thenReturn(failure);
        SendRtpInfo info = rtpInfo(true, true);

        MediaApiResult result = service.startSendRtpPassive(mediaServer, info);

        assertSame(failure, result);
        assertFalse(result.isSuccess());
    }

    @Test
    @DisplayName("negative ZLM code is returned as a failure")
    void startSendRtp_negativeCode_isNotReportedAsSuccess() {
        MediaApiResult failure = MediaApiResult.fail(-300, "send rejected");
        when(restClient.post(eq(mediaServer), eq("startSendRtp"), any())).thenReturn(failure);

        MediaApiResult result = service.startSendRtp(mediaServer, rtpInfo(false, false));

        assertSame(failure, result);
        assertFalse(result.isSuccess());
    }

    @Test
    @DisplayName("stop uses the typed stream identity and only code zero succeeds")
    void stopSendRtp_usesTypedIdentityAndOnlyCodeZeroSucceeds() {
        when(restClient.post(eq(mediaServer), eq("stopSendRtp"), any()))
                .thenReturn(MediaApiResult.success(new JSONObject()))
                .thenReturn(MediaApiResult.fail(-1, "stop failed"));
        SendRtpInfo info = rtpInfo(false, false);

        assertTrue(service.stopSendRtp(mediaServer, info));
        assertFalse(service.stopSendRtp(mediaServer, info));

        ArgumentCaptor<JSONObject> params = ArgumentCaptor.forClass(JSONObject.class);
        verify(restClient, org.mockito.Mockito.times(2))
                .post(eq(mediaServer), eq("stopSendRtp"), params.capture());
        assertEquals(Map.of(
                "vhost", "__defaultVhost__",
                "app", "rtp",
                "stream", "stream-1",
                "ssrc", "0100000001"
        ), params.getValue());
    }

    @Test
    @DisplayName("stop rejects a blank SSRC instead of stopping every sender on the stream")
    void stopSendRtp_blankSsrc_failsBeforeRemoteCall() {
        SendRtpInfo info = rtpInfo(false, false);
        info.setSsrc("  ");

        assertThrows(IllegalArgumentException.class, () -> service.stopSendRtp(mediaServer, info));
        verifyNoInteractions(restClient);
    }

    @Test
    @DisplayName("listRtpSender distinguishes exact active, absent and unknown outcomes")
    void inspectSendRtp_isStrictAndNeverTreatsApiFailureAsAbsent() {
        JSONObject activeBody = new JSONObject();
        activeBody.put("data", new JSONArray(java.util.List.of("0100000001")));
        JSONObject otherBody = new JSONObject();
        otherBody.put("data", new JSONArray(java.util.List.of("0100000002")));
        when(restClient.get(eq(mediaServer), eq("listRtpSender"), any()))
                .thenReturn(MediaApiResult.success(activeBody))
                .thenReturn(MediaApiResult.success(otherBody))
                .thenReturn(MediaApiResult.success(new JSONObject()))
                .thenReturn(MediaApiResult.fail(-500, "not found"))
                .thenReturn(MediaApiResult.timeout("unavailable"));
        SendRtpInfo info = rtpInfo(false, false);

        assertEquals(MediaNodeService.OutboundSenderState.ACTIVE,
                service.inspectSendRtp(mediaServer, info));
        assertEquals(MediaNodeService.OutboundSenderState.ABSENT,
                service.inspectSendRtp(mediaServer, info));
        assertEquals(MediaNodeService.OutboundSenderState.ABSENT,
                service.inspectSendRtp(mediaServer, info));
        assertEquals(MediaNodeService.OutboundSenderState.ABSENT,
                service.inspectSendRtp(mediaServer, info));
        assertEquals(MediaNodeService.OutboundSenderState.UNKNOWN,
                service.inspectSendRtp(mediaServer, info));
    }

    @Test
    @DisplayName("talk source inspection is schema-free and distinguishes ready absent unknown")
    void inspectMediaSource_isSchemaFreeAndFailClosed() {
        JSONObject ready = new JSONObject();
        ready.put("data", new JSONArray(java.util.List.of(new JSONObject(Map.of(
                "app", "talk", "stream", "talk-stream")))));
        JSONObject absent = new JSONObject();
        absent.put("data", new JSONArray());
        when(restClient.get(eq(mediaServer), eq("getMediaList"), any()))
                .thenReturn(MediaApiResult.success(ready))
                .thenReturn(MediaApiResult.success(absent))
                .thenReturn(MediaApiResult.fail(-500, "not found"))
                .thenReturn(MediaApiResult.timeout("unavailable"))
                .thenReturn(MediaApiResult.success(new JSONObject()));

        assertEquals(MediaNodeService.MediaSourceState.READY,
                service.inspectMediaSource(mediaServer, "talk", "talk-stream"));
        assertEquals(MediaNodeService.MediaSourceState.ABSENT,
                service.inspectMediaSource(mediaServer, "talk", "talk-stream"));
        assertEquals(MediaNodeService.MediaSourceState.ABSENT,
                service.inspectMediaSource(mediaServer, "talk", "talk-stream"));
        assertEquals(MediaNodeService.MediaSourceState.UNKNOWN,
                service.inspectMediaSource(mediaServer, "talk", "talk-stream"));
        assertEquals(MediaNodeService.MediaSourceState.UNKNOWN,
                service.inspectMediaSource(mediaServer, "talk", "talk-stream"));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> params = ArgumentCaptor.forClass(Map.class);
        verify(restClient, org.mockito.Mockito.times(5))
                .get(eq(mediaServer), eq("getMediaList"), params.capture());
        for (Map<String, Object> query : params.getAllValues()) {
            assertEquals(Map.of("app", "talk", "stream", "talk-stream"), query);
            assertFalse(query.containsKey("schema"));
        }
    }

    @Test
    @DisplayName("ZLM advertises only an explicit capability set")
    void capabilities_areExplicitAndContainTypedRtpOperations() {
        assertEquals(Set.of(
                MediaServerCapabilityEnum.RTP_SERVER,
                MediaServerCapabilityEnum.CLOSE_RTP_SERVER,
                MediaServerCapabilityEnum.SSRC_UPDATE,
                MediaServerCapabilityEnum.RTP_SEND_ACTIVE,
                MediaServerCapabilityEnum.RTP_SEND_TALK,
                MediaServerCapabilityEnum.RTP_SEND_PASSIVE,
                MediaServerCapabilityEnum.STOP_SEND_RTP,
                MediaServerCapabilityEnum.STREAM_PROXY,
                MediaServerCapabilityEnum.MEDIA_LIST,
                MediaServerCapabilityEnum.MEDIA_INFO,
                MediaServerCapabilityEnum.PLAYBACK_SPEED,
                MediaServerCapabilityEnum.PLAYBACK_SEEK,
                MediaServerCapabilityEnum.LOAD_MP4,
                MediaServerCapabilityEnum.RTP_CHECK_CONTROL,
                MediaServerCapabilityEnum.SERVER_CONFIG,
                MediaServerCapabilityEnum.SERVER_RESTART,
                MediaServerCapabilityEnum.CONNECT_RTP_SERVER,
                MediaServerCapabilityEnum.LIST_RTP_SERVER,
                // 录像补传成功后要删掉节点上的本地副本，这一步走 RECORD_DELETE。
                // RECORD_QUERY 不在集合里：只声明已验证可用的能力。
                MediaServerCapabilityEnum.RECORD_DELETE
        ), service.getSupportedCapabilities());
    }

    private SendRtpInfo rtpInfo(boolean tcp, boolean tcpActive) {
        SendRtpInfo info = new SendRtpInfo();
        info.setApp("rtp");
        info.setStream("stream-1");
        info.setSsrc("0100000001");
        info.setLocalPort(30000);
        info.setHost("198.51.100.20");
        info.setPort(35000);
        info.setTcp(tcp);
        info.setTcpActive(tcpActive);
        return info;
    }

    private JSONObject capturePostBody(String api) {
        ArgumentCaptor<JSONObject> params = ArgumentCaptor.forClass(JSONObject.class);
        verify(restClient).post(eq(mediaServer), eq(api), params.capture());
        return params.getValue();
    }

    private void assertCommonParameters(JSONObject params, SendRtpInfo info) {
        assertEquals("__defaultVhost__", params.getString("vhost"));
        assertEquals(info.getApp(), params.getString("app"));
        assertEquals(info.getStream(), params.getString("stream"));
        assertEquals(info.getSsrc(), params.getString("ssrc"));
        assertEquals(info.getLocalPort(), params.getIntValue("src_port"));
        assertEquals(info.getPt(), params.getIntValue("pt"));
        assertEquals(info.isUsePs() ? 1 : 0, params.getIntValue("use_ps"));
        assertEquals(info.isOnlyAudio() ? 1 : 0, params.getIntValue("only_audio"));
    }
}
