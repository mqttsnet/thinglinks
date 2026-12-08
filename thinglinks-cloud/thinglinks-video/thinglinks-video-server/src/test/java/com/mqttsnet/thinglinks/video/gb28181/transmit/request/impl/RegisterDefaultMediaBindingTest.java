package com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl;

import com.mqttsnet.thinglinks.video.cache.TenantSipConfig;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfigHolder;
import com.mqttsnet.thinglinks.video.constants.VideoDeviceDefaults;
import com.mqttsnet.thinglinks.video.dto.common.RemoteAddressInfo;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import gov.nist.javax.sip.message.SIPRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import javax.sip.header.ExpiresHeader;
import javax.sip.message.MessageFactory;
import java.net.InetAddress;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 设备注册时绑定默认流媒体节点。
 *
 * <p>改动前建档一律写占位值 {@code auto}，点播时才现选节点——于是设备详情页上看不出这台设备的流
 * 走哪个节点，运维也没法按节点分流。现在建档就从默认节点里挑一台心跳最近的绑上。
 *
 * <p>绑不上必须退回 {@code auto}（还没配默认节点、默认节点全不可用、查询本身抛异常），
 * 而不是让注册失败：设备能不能注册上，和平台有没有流媒体节点是两回事。
 *
 * @author mqttsnet
 */
class RegisterDefaultMediaBindingTest {

    private static final String DEVICE_ID = "34020000001320000001";

    private VideoMediaServerService mediaServerService;
    private TestProcessor processor;

    @BeforeEach
    void setUp() {
        mediaServerService = mock(VideoMediaServerService.class);
        processor = new TestProcessor(mock(MessageFactory.class));
        ReflectionTestUtils.setField(processor, "videoMediaServerService", mediaServerService);
        // buildNewDevice 会取租户 SIP 配置里的密码写进 authSecret
        TenantSipConfigHolder.set(TenantSipConfig.builder().password("secret").build());
    }

    @AfterEach
    void tearDown() {
        TenantSipConfigHolder.remove();
    }

    @Test
    void newDeviceBindsTheDefaultMediaServer() {
        when(mediaServerService.resolveBindingMediaIdentification()).thenReturn("zlm-a@1");

        VideoDeviceResultVO device = buildNewDevice();

        assertEquals("zlm-a@1", device.getMediaIdentification(),
                "建档就该绑到默认节点上，而不是继续写占位值 auto");
        assertFalse(VideoDeviceDefaults.isAutoMediaIdentification(device.getMediaIdentification()));
    }

    @Test
    void newDeviceFallsBackToAutoWhenNoDefaultIsConfigured() {
        // 选不到默认节点时服务层已经兜成 auto
        when(mediaServerService.resolveBindingMediaIdentification())
                .thenReturn(VideoDeviceDefaults.MEDIA_IDENTIFICATION_AUTO);

        VideoDeviceResultVO device = buildNewDevice();

        assertEquals(VideoDeviceDefaults.MEDIA_IDENTIFICATION_AUTO, device.getMediaIdentification(),
                "没有可用的默认节点时保持旧行为：写 auto，点播时再现选");
    }

    @Test
    void registrationUsesWhateverTheServiceFellBackTo() {
        // 服务层保证不外抛，这里钉住注册链路拿到的就是 auto
        when(mediaServerService.resolveBindingMediaIdentification())
                .thenReturn(VideoDeviceDefaults.MEDIA_IDENTIFICATION_AUTO);

        VideoDeviceResultVO device = buildNewDevice();

        assertEquals(VideoDeviceDefaults.MEDIA_IDENTIFICATION_AUTO, device.getMediaIdentification(),
                "选节点失败是平台侧的事，不能把设备注册一起拖下水");
    }

    @Test
    void existingDeviceStillOnAutoGetsBoundOnItsNextRegister() {
        when(mediaServerService.resolveBindingMediaIdentification()).thenReturn("zlm-b@1");
        VideoDeviceResultVO legacy = VideoDeviceResultVO.builder()
                .deviceIdentification(DEVICE_ID)
                .mediaIdentification(VideoDeviceDefaults.MEDIA_IDENTIFICATION_AUTO)
                .keepaliveInterval(VideoDeviceDefaults.KEEPALIVE_INTERVAL_SECONDS)
                .keepaliveTimeoutCount(VideoDeviceDefaults.KEEPALIVE_TIMEOUT_COUNT)
                .streamMode(VideoDeviceDefaults.STREAM_MODE)
                .build();

        boolean filled = applyRuntimeDefaults(legacy);

        assertTrue(filled, "补绑了就要落库，否则下次注册还得再补一遍");
        assertEquals("zlm-b@1", legacy.getMediaIdentification());
    }

    @Test
    void aDeviceAlreadyPinnedToANodeIsNeverRebound() {
        VideoDeviceResultVO pinned = VideoDeviceResultVO.builder()
                .deviceIdentification(DEVICE_ID)
                .mediaIdentification("zlm-manual@1")
                .keepaliveInterval(VideoDeviceDefaults.KEEPALIVE_INTERVAL_SECONDS)
                .keepaliveTimeoutCount(VideoDeviceDefaults.KEEPALIVE_TIMEOUT_COUNT)
                .streamMode(VideoDeviceDefaults.STREAM_MODE)
                .build();

        boolean filled = applyRuntimeDefaults(pinned);

        assertFalse(filled);
        assertEquals("zlm-manual@1", pinned.getMediaIdentification(),
                "用户手工指定过的节点是他的意图，补默认值不能覆盖");
    }

    private VideoDeviceResultVO buildNewDevice() {
        return (VideoDeviceResultVO) ReflectionTestUtils.invokeMethod(
                processor, "buildNewDevice", sipRequest(), DEVICE_ID,
                new RemoteAddressInfo("192.0.2.10", 5060));
    }

    private boolean applyRuntimeDefaults(VideoDeviceResultVO device) {
        return Boolean.TRUE.equals(
                ReflectionTestUtils.invokeMethod(processor, "applyRuntimeDefaults", device));
    }

    private static SIPRequest sipRequest() {
        SIPRequest request = mock(SIPRequest.class);
        ExpiresHeader expires = mock(ExpiresHeader.class);
        lenient().when(expires.getExpires()).thenReturn(3600);
        lenient().when(request.getExpires()).thenReturn(expires);
        lenient().when(request.getLocalAddress()).thenReturn(InetAddress.getLoopbackAddress());
        lenient().when(request.getHeader(any(String.class))).thenReturn(null);
        return request;
    }

    private static final class TestProcessor extends RegisterRequestProcessor {
        private final MessageFactory messageFactory;

        private TestProcessor(MessageFactory messageFactory) {
            this.messageFactory = messageFactory;
        }

        @Override
        public MessageFactory getMessageFactory() {
            return messageFactory;
        }
    }
}
