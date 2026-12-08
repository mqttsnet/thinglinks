package com.mqttsnet.thinglinks.video.service.media.impl;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.entity.media.VideoMediaServer;
import com.mqttsnet.thinglinks.video.media.common.MediaApiResult;
import com.mqttsnet.thinglinks.video.media.zlm.ZlmRestClient;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 钉住 ZLM 代理接口返回体里 key 的取法。
 *
 * <p>ZlmRestClient.parseResponse 把<b>整个</b>响应放进 MediaApiResult.data，
 * 真正的业务载荷在响应自己的 data 字段里。少钻这一层就会在顶层找不到 key。
 *
 * <p>这个问题只在真实响应下暴露：ZLM 其实已经把代理建好并注册了六种协议的流，
 * 平台却把它当成失败中断，那路流因为没有消费者又被 ZLM 以"无人观看"回收，
 * 现象是能建流但前端永远拿不到播放地址。
 */
class MediaNodeProxyKeyExtractionTest {

    private static final String KEY = "__defaultVhost__/rtp/rtsp_39c08e4ff37e120b";

    private static VideoMediaServerResultDTO node() {
        VideoMediaServerResultDTO dto = new VideoMediaServerResultDTO();
        dto.setHost("127.0.0.1");
        dto.setHttpPort(18080);
        return dto;
    }

    private static MediaNodeServerServiceImpl serviceReturning(String rawBody) {
        ZlmRestClient client = mock(ZlmRestClient.class);
        JSONObject body = JSON.parseObject(rawBody);
        when(client.postForm(any(VideoMediaServer.class), anyString(), any(Map.class)))
                .thenReturn(MediaApiResult.builder().code(body.getIntValue("code"))
                        .msg("success").data(body).rawBody(rawBody).build());
        return new MediaNodeServerServiceImpl(client);
    }

    @Test
    @DisplayName("addStreamProxy 从响应的 data 字段里取 key，而不是顶层")
    void addStreamProxyReadsKeyFromNestedData() {
        MediaNodeServerServiceImpl service = serviceReturning(
                "{\"code\":0,\"data\":{\"key\":\"" + KEY + "\"}}");

        String key = service.addStreamProxy(node(), "rtp", "s1",
                "rtsp://127.0.0.1:10554/live/onvif1", true, false, "0");

        assertEquals(KEY, key);
    }

    @Test
    @DisplayName("addFFmpegSource 同样从 data 字段里取 key")
    void addFFmpegSourceReadsKeyFromNestedData() {
        MediaNodeServerServiceImpl service = serviceReturning(
                "{\"code\":0,\"data\":{\"key\":\"" + KEY + "\"}}");

        String key = service.addFFmpegSource(node(),
                "rtsp://src/live", "rtmp://dst/live", 15000, true, false, "cmd");

        assertEquals(KEY, key);
    }

    @Test
    @DisplayName("key 真的缺席时才报错，不能把嵌套结构误判成缺失")
    void missingKeyStillFails() {
        MediaNodeServerServiceImpl service = serviceReturning("{\"code\":0,\"data\":{}}");

        BizException failure = assertThrows(BizException.class, () ->
                service.addStreamProxy(node(), "rtp", "s1", "rtsp://x", true, false, "0"));

        assertEquals(true, failure.getMessage().contains("缺少key"));
    }
}
