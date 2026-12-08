package com.mqttsnet.thinglinks.video.controller.anytenant;

import com.mqttsnet.thinglinks.common.config.ExceptionConfiguration;
import com.mqttsnet.thinglinks.video.gb28181.service.cascade.OutboundRtpSessionService;
import com.mqttsnet.thinglinks.video.gb28181.service.talk.AudioTalkStoppedHookService;
import com.mqttsnet.thinglinks.video.service.stream.SsrcPoolService;
import com.mqttsnet.thinglinks.video.service.stream.StreamInfoService;
import com.mqttsnet.thinglinks.video.manager.audio.AudioBroadcastManager;
import com.mqttsnet.thinglinks.video.manager.hook.ZlmHookCredentialManager;
import com.mqttsnet.thinglinks.video.service.device.VideoChannelService;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import com.mqttsnet.thinglinks.video.service.media.VideoStreamPushService;
import com.mqttsnet.thinglinks.video.service.stream.PlayService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

@ExtendWith(MockitoExtension.class)
class ZlmHookAnyTenantHttpStatusTest {

    private static final String MEDIA_ID = "zlm-main@41";
    private static final String BODY = "{\"mediaServerId\":\"" + MEDIA_ID + "\"}";
    private static final List<String> HOOK_PATHS = List.of(
            "on_server_keepalive", "on_server_started", "on_publish", "on_play",
            "on_stream_changed", "on_stream_none_reader", "on_stream_not_found",
            "on_rtp_server_timeout", "on_record_mp4", "on_send_rtp_stopped");

    private ZlmHookCredentialManager credentialManager;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        credentialManager = mock(ZlmHookCredentialManager.class);
        ZlmHookAnyTenantController controller = new ZlmHookAnyTenantController(
                mock(VideoMediaServerService.class), mock(SsrcPoolService.class),
                mock(StreamInfoService.class),
                mock(AudioBroadcastManager.class), mock(VideoStreamPushService.class),
                mock(PlayService.class), mock(VideoChannelService.class),
                mock(OutboundRtpSessionService.class),
                mock(AudioTalkStoppedHookService.class), credentialManager);
        mockMvc = standaloneSetup(controller)
                .setControllerAdvice(new ExceptionConfiguration())
                .build();
    }

    @Test
    void everyHookEntryKeepsARealHttp401WhenTheRequiredTokenIsMissing() throws Exception {
        for (String path : HOOK_PATHS) {
            mockMvc.perform(post("/anyTenant/zlmHook/index/hook/" + path)
                            .contentType("application/json")
                            .content(BODY))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value(401));
        }
    }

    @Test
    void badTokenIs401AndCredentialStoreFailureIs503EvenWithGlobalAdvice() throws Exception {
        when(credentialManager.authenticateActive(MEDIA_ID, "bad-token"))
                .thenReturn(Optional.empty());
        mockMvc.perform(post("/anyTenant/zlmHook/index/hook/on_play")
                        .queryParam("hookToken", "bad-token")
                        .contentType("application/json")
                        .content(BODY))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));

        String canonical = "a".repeat(64);
        when(credentialManager.authenticateActive(MEDIA_ID, canonical))
                .thenThrow(new IllegalStateException("redis unavailable"));
        mockMvc.perform(post("/anyTenant/zlmHook/index/hook/on_play")
                        .queryParam("hookToken", canonical)
                        .contentType("application/json")
                        .content(BODY))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value(503));
    }

    @Test
    void malformedMediaServerIdsAreRejectedBeforeCredentialRedis() throws Exception {
        for (String mediaId : List.of(
                "x".repeat(256), "zlm main@41", "节点@41", "zlm@tenant-41",
                "zlm@０１", "zlm@0", "zlm@01", "zlm@@41")) {
            mockMvc.perform(post("/anyTenant/zlmHook/index/hook/on_play")
                            .queryParam("hookToken", "a".repeat(64))
                            .contentType("application/json")
                            .content("{\"mediaServerId\":\"" + mediaId + "\"}"))
                    .andExpect(status().isUnauthorized());
        }
        verifyNoInteractions(credentialManager);
    }
}
