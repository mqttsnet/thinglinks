package com.mqttsnet.thinglinks.video.service.stream;

import com.alibaba.fastjson2.JSONObject;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeService;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeServiceFactory;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 复用已有点播会话之前的流存活校验。
 *
 * <p>平台侧的 SsrcTransaction 只记录"发起过点播"，不会因为设备重启、掉线或 ZLM 重启
 * 而自动消失——这些场景往往收不到 BYE。把这样的死会话地址原样交回前端，用户看到的
 * 就是永远转圈，还必须手动停一次才能重建。因此复用前必须向媒体节点核实。
 */
class PlayServiceStreamLivenessTest {

    private static final String MEDIA_ID = "zlm-a@1";
    private static final String STREAM = "0000001014";

    private VideoMediaServerService mediaServerService;
    private MediaNodeServiceFactory nodeFactory;
    private MediaNodeService nodeService;
    private PlayService playService;

    @BeforeEach
    void setUp() {
        mediaServerService = mock(VideoMediaServerService.class);
        nodeFactory = mock(MediaNodeServiceFactory.class);
        nodeService = mock(MediaNodeService.class);
        when(nodeFactory.getServiceByType(any())).thenReturn(nodeService);
        playService = new PlayService(null, null, mediaServerService, nodeFactory,
                null, null, null, null, null, null, null, null, null, null);
    }

    private void givenNode(boolean online) {
        VideoMediaServerResultDTO dto = new VideoMediaServerResultDTO();
        dto.setMediaIdentification(MEDIA_ID);
        dto.setOnlineStatus(online);
        dto.setType("zlm");
        when(mediaServerService.getVideoMediaServerResultDTO(MEDIA_ID)).thenReturn(dto);
    }

    private boolean probe() {
        return Boolean.TRUE.equals(
                ReflectionTestUtils.invokeMethod(playService, "isStreamAlive", MEDIA_ID, STREAM));
    }

    /** 节点确实报告有这一路流才算存活。 */
    @Test
    void streamPresentOnNodeCountsAsAlive() {
        givenNode(true);
        JSONObject ok = JSONObject.parseObject(
                "{\"code\":0,\"data\":[{\"app\":\"rtp\",\"stream\":\"" + STREAM + "\"}]}");
        when(nodeService.getMediaList(any(), anyString(), anyString())).thenReturn(ok);

        assertTrue(probe(), "节点报告存在时应判为存活");
    }

    /**
     * ZLM 在流不存在时返回 code=-500 / data=null。
     * 把非零 code 当成功会让死流被判成存活，这个校验也就白做了。
     */
    @Test
    void nonZeroCodeMeansStreamIsGone() {
        givenNode(true);
        when(nodeService.getMediaList(any(), anyString(), anyString()))
                .thenReturn(JSONObject.parseObject("{\"code\":-500,\"msg\":\"can not find the stream\"}"));

        assertFalse(probe(), "非零 code 必须判为流已消失");
    }

    /** code=0 但列表为空，同样是不存在。 */
    @Test
    void emptyDataMeansStreamIsGone() {
        givenNode(true);
        when(nodeService.getMediaList(any(), anyString(), anyString()))
                .thenReturn(JSONObject.parseObject("{\"code\":0,\"data\":[]}"));

        assertFalse(probe(), "空列表必须判为流已消失");
    }

    /** 节点离线时复用给出的地址必然也是死的，直接判定为不存活。 */
    @Test
    void offlineNodeMeansStreamIsGone() {
        givenNode(false);
        assertFalse(probe(), "节点离线时不得复用旧流");
    }

    /** 节点记录都查不到，更不能复用。 */
    @Test
    void unknownNodeMeansStreamIsGone() {
        when(mediaServerService.getVideoMediaServerResultDTO(MEDIA_ID)).thenReturn(null);
        assertFalse(probe(), "节点不存在时不得复用旧流");
    }

    /**
     * 查询本身抛异常时按"不存在"处理。
     *
     * <p>宁可重建也不复用一条无法核实的流：重建路径有完整的失败处理，
     * 而复用一条状态不明的流只会让用户对着转圈的画面猜。
     */
    @Test
    void probeFailureFallsBackToRebuild() {
        givenNode(true);
        when(nodeService.getMediaList(any(), anyString(), anyString()))
                .thenThrow(new IllegalStateException("connection refused"));

        assertFalse(probe(), "查询失败必须按流已消失处理");
    }

    /** 缺少标识时无从核实，一律判为不存活。 */
    @Test
    void blankIdentifiersAreNotAlive() {
        assertFalse(Boolean.TRUE.equals(
                ReflectionTestUtils.invokeMethod(playService, "isStreamAlive", (Object) null, STREAM)));
        assertFalse(Boolean.TRUE.equals(
                ReflectionTestUtils.invokeMethod(playService, "isStreamAlive", MEDIA_ID, (Object) null)));
        assertFalse(Boolean.TRUE.equals(
                ReflectionTestUtils.invokeMethod(playService, "isStreamAlive", "  ", STREAM)));
    }
}
