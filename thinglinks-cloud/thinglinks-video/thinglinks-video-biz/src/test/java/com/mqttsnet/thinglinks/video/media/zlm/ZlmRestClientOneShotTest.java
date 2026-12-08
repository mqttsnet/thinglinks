package com.mqttsnet.thinglinks.video.media.zlm;

import com.alibaba.fastjson2.JSONObject;
import com.mqttsnet.thinglinks.video.entity.media.VideoMediaServer;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeService;
import com.mqttsnet.thinglinks.video.media.common.MediaRestConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ZlmRestClientOneShotTest {

    private RestTemplate restTemplate;
    private ZlmRestClient client;
    private VideoMediaServer server;

    @BeforeEach
    void setUp() {
        MediaRestConfig config = new MediaRestConfig();
        config.setRetryMaxAttempts(9);
        client = new ZlmRestClient(config);
        restTemplate = mock(RestTemplate.class);
        ReflectionTestUtils.setField(client, "restTemplate", restTemplate);
        server = new VideoMediaServer();
        server.setHost("192.0.2.10");
        server.setHttpPort(80);
        server.setSecret("top-secret");
    }

    @Test
    void parsedNegativeBusinessResponseHasRemoteResponseProvenanceAndNoRetry() {
        when(restTemplate.postForObject(any(java.net.URI.class), eq(null), eq(String.class)))
                .thenReturn("{\"code\":-1,\"msg\":\"rejected\"}");
        JSONObject params = new JSONObject();
        params.put("stream", "talk-stream");

        MediaNodeService.OneShotRtpStartResult result =
                client.postOneShot(server, "startSendRtp", params);

        assertEquals(MediaNodeService.OneShotRtpStartProvenance.REMOTE_RESPONSE,
                result.provenance());
        assertEquals(-1, result.response().getCode());
        // URL 以 URI 传入（String 重载会被 RestTemplate 当作 URI 模板二次编码）。
        ArgumentCaptor<java.net.URI> url = ArgumentCaptor.forClass(java.net.URI.class);
        verify(restTemplate, times(1)).postForObject(url.capture(), eq(null), eq(String.class));
        assertTrue(url.getValue().toString().contains("secret=top-secret"));
        assertTrue(url.getValue().toString().contains("stream=talk-stream"));
    }

    @Test
    void transportFailureHasUnknownProvenanceAndStillMakesExactlyOneRequest() {
        when(restTemplate.postForObject(any(java.net.URI.class), eq(null), eq(String.class)))
                .thenThrow(new ResourceAccessException("timeout"));

        MediaNodeService.OneShotRtpStartResult result =
                client.postOneShot(server, "startSendRtp", new JSONObject());

        assertEquals(MediaNodeService.OneShotRtpStartProvenance.OUTCOME_UNKNOWN,
                result.provenance());
        verify(restTemplate, times(1)).postForObject(any(java.net.URI.class), eq(null), eq(String.class));
    }

    @Test
    void objectWithoutExplicitNumericCodeHasUnknownProvenanceAndNoRetry() {
        when(restTemplate.postForObject(any(java.net.URI.class), eq(null), eq(String.class)))
                .thenReturn("{}");

        MediaNodeService.OneShotRtpStartResult result =
                client.postOneShot(server, "startSendRtp", new JSONObject());

        assertEquals(MediaNodeService.OneShotRtpStartProvenance.OUTCOME_UNKNOWN,
                result.provenance());
        verify(restTemplate, times(1)).postForObject(any(java.net.URI.class), eq(null), eq(String.class));
    }
}
