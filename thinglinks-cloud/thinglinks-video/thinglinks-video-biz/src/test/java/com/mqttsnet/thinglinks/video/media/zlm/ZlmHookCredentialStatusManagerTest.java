package com.mqttsnet.thinglinks.video.media.zlm;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.video.cache.ZlmHookCredentialCacheVO;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.dto.media.zlm.ZLMServerConfig;
import com.mqttsnet.thinglinks.video.enumeration.hook.ZlmHookCredentialStatus;
import com.mqttsnet.thinglinks.video.manager.hook.ZlmHookCredentialManager;
import com.mqttsnet.thinglinks.video.manager.media.VideoMediaServerManager;
import com.mqttsnet.thinglinks.video.media.common.MediaApiResult;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeServiceFactory;
import com.mqttsnet.thinglinks.video.media.server.event.publisher.MediaEventPublisher;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import com.mqttsnet.thinglinks.video.service.support.ZlmHookTokenService;
import com.mqttsnet.thinglinks.video.service.support.ZlmHookCredentialLifecycleService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ZlmHookCredentialStatusManagerTest {

    private static final String MEDIA = "zlm-a@41";
    private static final String SECRET = "zlm-secret-a";
    private static final long TENANT = 41L;
    private static final long ORG = 4101L;
    private static final List<String> HOOK_KEYS = List.of(
            "hook.on_play", "hook.on_publish", "hook.on_server_started",
            "hook.on_stream_changed", "hook.on_stream_none_reader",
            "hook.on_stream_not_found", "hook.on_server_keepalive",
            "hook.on_send_rtp_stopped", "hook.on_rtp_server_timeout", "hook.on_record_mp4");

    private ZlmRestClient restClient;
    private VideoMediaServerService mediaServerService;
    private VideoMediaServerManager mediaServerManager;
    private MediaEventPublisher eventPublisher;
    private MediaNodeServiceFactory mediaNodeServiceFactory;
    private ZlmHookCredentialManager credentialManager;
    private ZlmHookTokenService tokenService;
    private ZlmHookCredentialLifecycleService lifecycleService;
    private ZLMMediaServerStatusManager statusManager;

    @BeforeEach
    void setUp() {
        restClient = mock(ZlmRestClient.class);
        mediaServerService = mock(VideoMediaServerService.class);
        mediaServerManager = mock(VideoMediaServerManager.class);
        eventPublisher = mock(MediaEventPublisher.class);
        mediaNodeServiceFactory = mock(MediaNodeServiceFactory.class);
        credentialManager = mock(ZlmHookCredentialManager.class);
        lifecycleService = mock(ZlmHookCredentialLifecycleService.class);
        tokenService = new ZlmHookTokenService();
        statusManager = new ZLMMediaServerStatusManager(
                restClient, mediaServerService, mediaServerManager,
                mock(com.mqttsnet.thinglinks.video.manager.stream.RtpPortManager.class), eventPublisher,
                mediaNodeServiceFactory, credentialManager, tokenService, lifecycleService);
        lenient().when(lifecycleService.withLock(anyLong(), any(), any())).thenAnswer(invocation ->
                invocation.<Supplier<?>>getArgument(2).get());
        ReflectionTestUtils.setField(statusManager, "mediaHookDomainPrefix",
                "https://hooks.example.test/video/anyTenant/zlmHook/index/hook");
        ContextUtil.setTenantId(TENANT);
    }

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
    }

    @Test
    void setConfigWritesPendingThenAllTenSingleTokenUrlsAndActivatesOnlyAfterSuccess() {
        VideoMediaServerResultDTO server = server();
        when(mediaServerService.getVideoMediaServerResultDTO(MEDIA)).thenReturn(server);
        String token = tokenService.deriveToken(SECRET, MEDIA);
        when(restClient.postForm(any(), eq("setServerConfig"), anyMap()))
                .thenReturn(MediaApiResult.success(new JSONObject()));
        when(credentialManager.activate(MEDIA, TENANT, ORG, token)).thenReturn(true);

        statusManager.setZLMConfig(server, false);

        InOrder order = inOrder(credentialManager, restClient);
        order.verify(credentialManager).putPending(MEDIA, TENANT, ORG, token);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> params = ArgumentCaptor.forClass(Map.class);
        order.verify(restClient).postForm(any(), eq("setServerConfig"), params.capture());
        order.verify(credentialManager).activate(MEDIA, TENANT, ORG, token);
        for (String hookKey : HOOK_KEYS) {
            String url = String.valueOf(params.getValue().get(hookKey));
            assertEquals(1, occurrences(url, "hookToken="), hookKey);
            assertTrue(url.endsWith("?hookToken=" + token), hookKey + " -> " + url);
        }
    }

    @Test
    void failedConfigRemainsPendingAndNeverActivates() {
        VideoMediaServerResultDTO server = server();
        when(mediaServerService.getVideoMediaServerResultDTO(MEDIA)).thenReturn(server);
        String token = tokenService.deriveToken(SECRET, MEDIA);
        when(restClient.postForm(any(), eq("setServerConfig"), anyMap()))
                .thenReturn(MediaApiResult.fail(500, "failed"));

        statusManager.setZLMConfig(server, false);

        verify(credentialManager).putPending(MEDIA, TENANT, ORG, token);
        verify(credentialManager, never()).activate(any(), anyLong(), anyLong(), any());
    }

    @Test
    void heartbeatBootstrapsMissingOrPendingCredentialAndSkipsExactActiveCredential() {
        VideoMediaServerResultDTO server = server();
        server.setOnlineStatus(true);
        server.setAutoConfig(true);
        when(mediaServerService.getVideoMediaServerResultDTOList(any())).thenReturn(List.of(server));
        when(mediaServerService.getVideoMediaServerResultDTO(MEDIA)).thenReturn(server);
        when(restClient.get(any(), eq("getServerConfig"), eq(null)))
                .thenReturn(serverConfigResult());
        when(restClient.postForm(any(), eq("setServerConfig"), anyMap()))
                .thenReturn(MediaApiResult.success(new JSONObject()));
        String token = tokenService.deriveToken(SECRET, MEDIA);
        when(credentialManager.activate(MEDIA, TENANT, ORG, token)).thenReturn(true);
        when(credentialManager.get(MEDIA)).thenReturn(null, activeCredential(token));

        statusManager.executeForTenant(TENANT);
        statusManager.executeForTenant(TENANT);

        verify(restClient, times(1)).postForm(any(), eq("setServerConfig"), anyMap());
        verify(credentialManager, times(2)).get(MEDIA);
        assertEquals(TENANT, ContextUtil.getTenantId());
    }

    @Test
    void oneBrokenCredentialIndexDoesNotStarveLaterNodes() {
        VideoMediaServerResultDTO broken = server();
        broken.setMediaIdentification("zlm-broken@41");
        broken.setSecret("broken-secret");
        VideoMediaServerResultDTO healthy = server();
        healthy.setMediaIdentification("zlm-healthy@41");
        healthy.setSecret("healthy-secret");
        when(mediaServerService.getVideoMediaServerResultDTOList(any()))
                .thenReturn(List.of(broken, healthy));
        lenient().when(mediaServerService.getVideoMediaServerResultDTO("zlm-broken@41")).thenReturn(broken);
        when(mediaServerService.getVideoMediaServerResultDTO("zlm-healthy@41")).thenReturn(healthy);
        when(restClient.get(any(), eq("getServerConfig"), eq(null)))
                .thenReturn(serverConfigResult());
        when(credentialManager.get("zlm-broken@41"))
                .thenThrow(new IllegalStateException("corrupt index"));
        when(credentialManager.get("zlm-healthy@41")).thenReturn(null);
        String healthyToken = tokenService.deriveToken("healthy-secret", "zlm-healthy@41");
        when(restClient.postForm(any(), eq("setServerConfig"), anyMap()))
                .thenReturn(MediaApiResult.success(new JSONObject()));
        when(credentialManager.activate("zlm-healthy@41", TENANT, ORG, healthyToken))
                .thenReturn(true);

        assertThrows(IllegalStateException.class,
                () -> statusManager.executeForTenant(TENANT));

        verify(credentialManager).putPending(
                "zlm-healthy@41", TENANT, ORG, healthyToken);
        verify(restClient, times(1)).postForm(any(), eq("setServerConfig"), anyMap());
    }

    @Test
    void autoConfigFalseDoesNotActivateOrRepairCredential() {
        VideoMediaServerResultDTO server = server();
        server.setAutoConfig(false);
        when(mediaServerService.getVideoMediaServerResultDTOList(any())).thenReturn(List.of(server));
        when(restClient.get(any(), eq("getServerConfig"), eq(null)))
                .thenReturn(serverConfigResult());

        statusManager.executeForTenant(TENANT);

        verify(credentialManager, never()).get(any());
        verify(credentialManager, never()).activate(any(), anyLong(), anyLong(), any());
        verify(restClient, never()).postForm(any(), eq("setServerConfig"), anyMap());
    }

    @Test
    void staleHeartbeatSnapshotCannotOverwriteOrActivateRotatedSecret() {
        VideoMediaServerResultDTO stale = server();
        VideoMediaServerResultDTO current = server();
        current.setSecret("rotated-secret");
        when(mediaServerService.getVideoMediaServerResultDTO(MEDIA)).thenReturn(current);

        statusManager.setZLMConfig(stale, false);

        verify(credentialManager, never()).putPending(any(), anyLong(), anyLong(), any());
        verify(credentialManager, never()).activate(any(), anyLong(), anyLong(), any());
        verify(restClient, never()).postForm(any(), eq("setServerConfig"), anyMap());
    }

    @Test
    void hookPrefixAcceptsAnyWellFormedHttpTarget() {
        // 部署位置不受限制：容器服务名、loopback、内网 IP、公网域名都应放行
        VideoMediaServerResultDTO server = server();
        server.setHookHost(
                "http://thinglinks-gateway:18760/video/anyTenant/zlmHook/index/hook");
        when(mediaServerService.getVideoMediaServerResultDTO(MEDIA)).thenReturn(server);
        String token = tokenService.deriveToken(SECRET, MEDIA);
        when(restClient.postForm(any(), eq("setServerConfig"), anyMap()))
                .thenReturn(MediaApiResult.success(new JSONObject()));
        when(credentialManager.activate(MEDIA, TENANT, ORG, token)).thenReturn(true);

        statusManager.setZLMConfig(server, false);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> params = ArgumentCaptor.forClass(Map.class);
        verify(restClient).postForm(any(), eq("setServerConfig"), params.capture());
        assertTrue(String.valueOf(params.getValue().get("hook.on_play"))
                .startsWith("http://thinglinks-gateway:18760/"));

        VideoMediaServerResultDTO loopback = server();
        loopback.setHookHost(
                "http://127.0.0.1:18760/video/anyTenant/zlmHook/index/hook");
        when(mediaServerService.getVideoMediaServerResultDTO(MEDIA)).thenReturn(loopback);
        statusManager.setZLMConfig(loopback, false);
        verify(restClient, times(2)).postForm(any(), eq("setServerConfig"), anyMap());

        VideoMediaServerResultDTO privateAddress = server();
        privateAddress.setHookHost(
                "http://10.168.171.116:18760/video/anyTenant/zlmHook/index/hook");
        when(mediaServerService.getVideoMediaServerResultDTO(MEDIA)).thenReturn(privateAddress);
        statusManager.setZLMConfig(privateAddress, false);
        verify(restClient, times(3)).postForm(any(), eq("setServerConfig"), anyMap());

        VideoMediaServerResultDTO publicHost = server();
        publicHost.setHookHost("http://hooks.example.test/video/anyTenant/zlmHook/index/hook");
        when(mediaServerService.getVideoMediaServerResultDTO(MEDIA)).thenReturn(publicHost);
        statusManager.setZLMConfig(publicHost, false);
        verify(restClient, times(4)).postForm(any(), eq("setServerConfig"), anyMap());
    }

    @Test
    void malformedHookPrefixFailsClosedAfterPending() {
        // 拼不出合法回调地址的前缀仍然 fail-closed：hookUrl 要在后面接 ?hookToken=，
        // 前缀自带 query 会把令牌拼坏
        VideoMediaServerResultDTO server = server();
        server.setHookHost("http://hooks.example.test/video/hook?tenant=1");
        when(mediaServerService.getVideoMediaServerResultDTO(MEDIA)).thenReturn(server);
        ReflectionTestUtils.setField(statusManager, "mediaHookDomainPrefix",
                "ftp://hooks.example.test/video/hook");
        String token = tokenService.deriveToken(SECRET, MEDIA);

        assertThrows(IllegalArgumentException.class,
                () -> statusManager.setZLMConfig(server, false));

        verify(credentialManager).putPending(MEDIA, TENANT, ORG, token);
        verify(restClient, never()).postForm(any(), eq("setServerConfig"), anyMap());
        verify(credentialManager, never()).activate(any(), anyLong(), anyLong(), any());
    }

    private VideoMediaServerResultDTO server() {
        return VideoMediaServerResultDTO.builder()
                .mediaIdentification(MEDIA)
                .host("127.0.0.1")
                .hookHost("https://hooks.example.test/video/anyTenant/zlmHook/index/hook")
                .httpPort(80)
                .httpSslPort(0)
                .rtmpPort(0)
                .rtmpSslPort(0)
                .rtspPort(0)
                .rtspSslPort(0)
                .flvSslPort(0)
                .wsFlvSslPort(0)
                .rtpEnable(false)
                .rtpProxyPort(10000)
                .hookAliveInterval(10)
                .secret(SECRET)
                .type("zlm")
                .createdOrgId(ORG)
                .onlineStatus(true)
                .autoConfig(true)
                .build();
    }

    private ZlmHookCredentialCacheVO activeCredential(String token) {
        return ZlmHookCredentialCacheVO.builder()
                .mediaIdentification(MEDIA)
                .tenantId(TENANT)
                .createdOrgId(ORG)
                .hookTokenVerifier(tokenService.deriveVerifier(token))
                .status(ZlmHookCredentialStatus.ACTIVE)
                .updatedAt(1000L)
                .build();
    }

    private MediaApiResult serverConfigResult() {
        ZLMServerConfig config = new ZLMServerConfig();
        config.setHookEnable("1");
        config.setHookAliveInterval(10);
        JSONArray values = new JSONArray();
        values.add(JSON.parseObject(JSON.toJSONString(config)));
        JSONObject body = new JSONObject();
        body.put("data", values);
        return MediaApiResult.success(body);
    }

    private static int occurrences(String text, String target) {
        int count = 0;
        int index = 0;
        while ((index = text.indexOf(target, index)) >= 0) {
            count++;
            index += target.length();
        }
        return count;
    }

}
