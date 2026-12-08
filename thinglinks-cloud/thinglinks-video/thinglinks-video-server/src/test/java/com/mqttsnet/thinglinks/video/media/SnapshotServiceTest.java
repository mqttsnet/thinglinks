package com.mqttsnet.thinglinks.video.media;

import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.dto.media.stream.StreamInfo;
import com.mqttsnet.thinglinks.video.entity.media.VideoMediaServer;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeService;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeServiceFactory;
import com.mqttsnet.thinglinks.video.protocol.DeviceAccessProtocol;
import com.mqttsnet.thinglinks.video.protocol.DeviceProtocolResolver;
import com.mqttsnet.thinglinks.video.service.stream.SnapshotService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 通道截图。
 *
 * <p>截图走内联返回图片的 {@code getSnapshotImage}：ZLM 的 {@code getSnap} 返回的是 JPEG 字节，
 * 按 JSON 解析会恒返回 null。</p>
 *
 * @author mqttsnet
 */
class SnapshotServiceTest {

    private static final String DEVICE = "34020000001110000001";
    private static final String CHANNEL = "34020000001320000001";
    private static final byte[] JPEG = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0x00};

    private DeviceProtocolResolver resolver;
    private MediaNodeServiceFactory factory;
    private DeviceAccessProtocol protocol;
    private MediaNodeService nodeService;
    private SnapshotService service;

    @BeforeEach
    void setUp() {
        resolver = mock(DeviceProtocolResolver.class);
        factory = mock(MediaNodeServiceFactory.class);
        protocol = mock(DeviceAccessProtocol.class);
        nodeService = mock(MediaNodeService.class);
        service = new SnapshotService(resolver, factory);

        lenient().when(resolver.resolve(DEVICE)).thenReturn(protocol);
        lenient().when(factory.getService(any(VideoMediaServer.class))).thenReturn(nodeService);
    }

    private StreamInfo streaming() {
        VideoMediaServerResultDTO server = new VideoMediaServerResultDTO();
        server.setType("ZLM");
        server.setHost("192.0.2.20");
        server.setHttpPort(80);
        server.setRtspPort(554);
        StreamInfo info = new StreamInfo();
        info.setApp("rtp");
        info.setStream("abc123");
        info.setMediaServer(server);
        return info;
    }

    @Test
    void returnsImageBytesForStreamingChannel() {
        when(protocol.getStreamInfo(DEVICE, CHANNEL)).thenReturn(Optional.of(streaming()));
        when(nodeService.getSnapshotImage(any(), org.mockito.ArgumentMatchers.eq("rtp"),
                org.mockito.ArgumentMatchers.eq("abc123"), anyInt()))
                .thenReturn(Optional.of(JPEG));

        assertArrayEquals(JPEG, service.snapshot(DEVICE, CHANNEL));
    }

    @Test
    void streamNotRunningFailsFastWithoutStartingPlayback() {
        // 关键：流没在推时直接报错，绝不按需拉流——那会把一次截图变成一次完整点播
        when(protocol.getStreamInfo(DEVICE, CHANNEL)).thenReturn(Optional.empty());

        BizException ex = assertThrows(BizException.class, () -> service.snapshot(DEVICE, CHANNEL));

        assertTrue(ex.getMessage().contains("没有在推的流"), "实际提示: " + ex.getMessage());
        verify(protocol, never()).startRealPlay(anyString(), anyString());
        verify(nodeService, never()).getSnapshotImage(any(), anyString(), anyString(), anyInt());
    }

    @Test
    void unsupportedNodeReportsCapabilityNotFailure() {
        // ABL 节点没有内联截图形态。这是能力差异，提示要让调用方看得懂，不能变成一个裸异常。
        when(protocol.getStreamInfo(DEVICE, CHANNEL)).thenReturn(Optional.of(streaming()));
        when(nodeService.getSnapshotImage(any(), anyString(), anyString(), anyInt()))
                .thenThrow(new UnsupportedOperationException("ABL 不支持内联截图"));

        BizException ex = assertThrows(BizException.class, () -> service.snapshot(DEVICE, CHANNEL));

        assertTrue(ex.getMessage().contains("不支持截图"), "实际提示: " + ex.getMessage());
    }

    @Test
    void emptyImageIsAnErrorNotAnEmptyResponse() {
        // 不能返回 null 让调用方拿到「成功但没有图」，必须是明确失败。
        when(protocol.getStreamInfo(DEVICE, CHANNEL)).thenReturn(Optional.of(streaming()));
        when(nodeService.getSnapshotImage(any(), anyString(), anyString(), anyInt()))
                .thenReturn(Optional.empty());

        BizException ex = assertThrows(BizException.class, () -> service.snapshot(DEVICE, CHANNEL));

        assertTrue(ex.getMessage().contains("未返回图片"), "实际提示: " + ex.getMessage());
    }

    @Test
    void missingMediaServerIsRejected() {
        StreamInfo info = streaming();
        info.setMediaServer(null);
        when(protocol.getStreamInfo(DEVICE, CHANNEL)).thenReturn(Optional.of(info));

        assertThrows(BizException.class, () -> service.snapshot(DEVICE, CHANNEL));
        verify(nodeService, never()).getSnapshotImage(any(), anyString(), anyString(), anyInt());
    }

    @Test
    void blankArgumentsAreRejected() {
        assertThrows(RuntimeException.class, () -> service.snapshot("", CHANNEL));
        assertThrows(RuntimeException.class, () -> service.snapshot(DEVICE, " "));
    }
}
