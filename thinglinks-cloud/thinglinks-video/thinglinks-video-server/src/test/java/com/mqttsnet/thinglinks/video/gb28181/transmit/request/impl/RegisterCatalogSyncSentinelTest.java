package com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl;

import com.mqttsnet.thinglinks.video.constants.VideoDeviceDefaults;
import com.mqttsnet.thinglinks.video.dto.device.config.VideoDeviceProtocolConfig;
import com.mqttsnet.thinglinks.video.gb28181.event.publisher.SipEventPublisher;
import com.mqttsnet.thinglinks.video.gb28181.transmit.SIPSender;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import com.mqttsnet.thinglinks.video.vo.update.device.VideoDeviceUpdateVO;
import gov.nist.javax.sip.message.SIPRequest;
import gov.nist.javax.sip.message.SIPResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import javax.sip.header.CallIdHeader;
import javax.sip.header.ViaHeader;
import javax.sip.message.MessageFactory;
import javax.sip.message.Response;
import java.net.InetAddress;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.same;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.anyLong;

@ExtendWith(MockitoExtension.class)
class RegisterCatalogSyncSentinelTest {

    private TestRegisterRequestProcessor processor;
    private VideoDeviceService deviceService;
    private SIPSender sipSender;
    private SipEventPublisher sipEventPublisher;
    private MessageFactory messageFactory;
    private SIPRequest request;
    private SIPResponse response;

    private final com.mqttsnet.thinglinks.video.gb28181.session.InviteSessionService inviteSessionService =
            org.mockito.Mockito.mock(com.mqttsnet.thinglinks.video.gb28181.session.InviteSessionService.class);

    @BeforeEach
    void setUp() throws Exception {
        deviceService = mock(VideoDeviceService.class);
        sipSender = mock(SIPSender.class);
        sipEventPublisher = mock(SipEventPublisher.class);
        messageFactory = mock(MessageFactory.class);
        request = mock(SIPRequest.class);
        response = mock(SIPResponse.class);
        processor = new TestRegisterRequestProcessor(messageFactory);
        ReflectionTestUtils.setField(processor, "videoDeviceService", deviceService);
        ReflectionTestUtils.setField(processor, "sipSender", sipSender);
        ReflectionTestUtils.setField(processor, "sipEventPublisher", sipEventPublisher);
        ReflectionTestUtils.setField(processor, "inviteSessionService", inviteSessionService);
        // applyRuntimeDefaults 会顺带补绑流媒体节点；返回 auto 表示"没有可绑的"，
        // 对本类关心的其它默认值补齐行为不产生影响。绑定本身由 RegisterDefaultMediaBindingTest 覆盖。
        com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService mediaServerService =
                mock(com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService.class);
        lenient().when(mediaServerService.resolveBindingMediaIdentification())
                .thenReturn(VideoDeviceDefaults.MEDIA_IDENTIFICATION_AUTO);
        ReflectionTestUtils.setField(processor, "videoMediaServerService", mediaServerService);

        CallIdHeader callId = mock(CallIdHeader.class);
        ViaHeader via = mock(ViaHeader.class);
        lenient().when(callId.getCallId()).thenReturn("register-sentinel-call-id");
        lenient().when(via.getBranch()).thenReturn("register-sentinel-branch");
        lenient().when(response.getCallIdHeader()).thenReturn(callId);
        lenient().when(response.getFromTag()).thenReturn("from-tag");
        lenient().when(response.getToTag()).thenReturn("to-tag");
        lenient().when(response.getTopmostViaHeader()).thenReturn(via);
        lenient().when(messageFactory.createResponse(Response.OK, request)).thenReturn(response);
        lenient().when(request.getLocalAddress()).thenReturn(InetAddress.getLoopbackAddress());
    }

    @Test
    void onlineDeviceWithCompletedCatalogSnapshotSkipsOnlineFlowButStillPublishesHeartbeat() throws Exception {
        VideoDeviceResultVO device = device(0, "2026-08-29 22:00:00");

        invokeExistingDeviceLogin(device);

        verify(deviceService, never()).updateDeviceInfo(any(VideoDeviceUpdateVO.class));
        verify(sipEventPublisher, never()).deviceInfoOnlineEventPublish(any(), any());
        verify(sipEventPublisher).deviceKeepaliveEventPublish("device", "REGISTER");
        verify(sipSender).transmitRequest(eq("127.0.0.1"), same(response));
    }

    @Test
    void onlineDeviceWithBlankCatalogSentinelRunsOnlineFlowExactlyOnceAndStillPublishesHeartbeat() throws Exception {
        VideoDeviceResultVO device = device(99, "  ");

        invokeExistingDeviceLogin(device);

        ArgumentCaptor<VideoDeviceUpdateVO> update = ArgumentCaptor.forClass(VideoDeviceUpdateVO.class);
        verify(deviceService).updateDeviceInfo(update.capture());
        assertEquals(7L, update.getValue().getId());
        // 在线状态不再随实体更新写出:它只能经 updateDeviceLiveness 的 HLC CAS 落库,
        // 这样注册、心跳、注销才在同一条事件时间线上定序。
        assertNull(update.getValue().getOnlineStatus(), "实体更新不得携带 onlineStatus");
        verify(deviceService).updateDeviceLiveness(
                eq(device.getDeviceIdentification()), isNull(), eq(true), anyLong());
        verify(sipEventPublisher).deviceInfoOnlineEventPublish(eq(device), any());
        verify(sipEventPublisher).deviceKeepaliveEventPublish("device", "REGISTER");
        verify(sipSender).transmitRequest(eq("127.0.0.1"), same(response));
    }

    @Test
    void onlineSyncedDeviceThatMovedPersistsTheNewAddressWithoutRequeryingCatalog() throws Exception {
        // 设备在线、目录也同步过，只是换了地址（NAT 映射重建 / 网络切换）。这一次注册
        // 必须把新地址落库，否则平台继续按旧地址下发 INVITE 与查询，命令全部发不到设备。
        VideoDeviceResultVO device = VideoDeviceResultVO.builder()
                .id(7L)
                .deviceIdentification("device")
                .onlineStatus(true)
                .host("192.0.2.50")
                .port(16060)
                .protocolConfig(VideoDeviceProtocolConfig.builder()
                        .catalogSyncTime("2026-08-29 22:00:00").build())
                .build();

        invokeExistingDeviceLogin(device, true);

        ArgumentCaptor<VideoDeviceUpdateVO> update = ArgumentCaptor.forClass(VideoDeviceUpdateVO.class);
        verify(deviceService).updateDeviceInfo(update.capture());
        assertEquals("192.0.2.50", update.getValue().getHost());
        assertEquals(16060, update.getValue().getPort());
        // 目录早已同步过，仅仅换地址不该再触发一轮目录查询。
        verify(sipEventPublisher, never()).deviceInfoOnlineEventPublish(any(), any());
        verify(sipEventPublisher).deviceKeepaliveEventPublish("device", "REGISTER");
    }

    @Test
    void runtimeDefaultsFillOnlyWhatTheDeviceNeverReports() {
        // 心跳节奏与收流方式不会出现在 REGISTER 报文里；留空的话用户得逐台手填，
        // 心跳超时判定也只能落到服务端硬编码兜底。
        VideoDeviceResultVO device = VideoDeviceResultVO.builder()
                .deviceIdentification("device")
                .build();

        assertTrue(applyRuntimeDefaults(device), "空缺时应当补齐并要求落库");

        assertEquals(VideoDeviceDefaults.KEEPALIVE_INTERVAL_SECONDS, device.getKeepaliveInterval());
        assertEquals(VideoDeviceDefaults.KEEPALIVE_TIMEOUT_COUNT, device.getKeepaliveTimeoutCount());
        assertEquals(VideoDeviceDefaults.STREAM_MODE, device.getStreamMode());
    }

    @Test
    void runtimeDefaultsNeverOverwriteWhatTheUserConfigured() {
        VideoDeviceResultVO device = VideoDeviceResultVO.builder()
                .deviceIdentification("device")
                .keepaliveInterval(15)
                .keepaliveTimeoutCount(9)
                .streamMode("TCP_PASSIVE")
                .build();

        assertFalse(applyRuntimeDefaults(device), "已配置的设备不该被判定为需要落库");

        assertEquals(15, device.getKeepaliveInterval());
        assertEquals(9, device.getKeepaliveTimeoutCount());
        assertEquals("TCP_PASSIVE", device.getStreamMode());
    }

    @Test
    void keepaliveTimeoutJudgementSharesTheSameDefaults() throws Exception {
        // 写入值与判定值必须同源，否则会出现"页面写着 60 秒、实际按别的值判超时"。
        Class<?> timeoutService = Class.forName(
                "com.mqttsnet.thinglinks.video.service.device.impl.DeviceKeepaliveTimeoutServiceImpl");
        assertEquals(VideoDeviceDefaults.KEEPALIVE_INTERVAL_SECONDS,
                readStaticInt(timeoutService, "DEFAULT_KEEPALIVE_INTERVAL"));
        assertEquals(VideoDeviceDefaults.KEEPALIVE_TIMEOUT_COUNT,
                readStaticInt(timeoutService, "DEFAULT_KEEPALIVE_TIMEOUT_COUNT"));
    }

    private static int readStaticInt(Class<?> type, String name) throws Exception {
        java.lang.reflect.Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field.getInt(null);
    }

    private boolean applyRuntimeDefaults(VideoDeviceResultVO device) {
        return Boolean.TRUE.equals(ReflectionTestUtils.invokeMethod(
                processor, "applyRuntimeDefaults", device));
    }

    @Test
    void legitimateZeroChannelSnapshotWithSyncTimeDoesNotRequery() {
        assertFalse(needFirstTimeSync(device(0, "2026-08-29 22:00:00")));
    }

    @Test
    void channelCountNeverOverridesExplicitCatalogSyncSentinel() {
        assertFalse(needFirstTimeSync(device(null, "2026-08-29 22:00:00")));
        assertFalse(needFirstTimeSync(device(99, "2026-08-29 22:00:00")));
    }

    @Test
    void missingOrBlankCatalogSyncTimeRequiresFirstSyncRegardlessOfCount() {
        assertTrue(needFirstTimeSync(VideoDeviceResultVO.builder()
                .deviceIdentification("device")
                .channelCount(99)
                .protocolConfig(null)
                .build()));
        assertTrue(needFirstTimeSync(device(99, null)));
        assertTrue(needFirstTimeSync(device(99, "  ")));
    }

    private void invokeExistingDeviceLogin(VideoDeviceResultVO device) {
        invokeExistingDeviceLogin(device, false);
    }

    private void invokeExistingDeviceLogin(VideoDeviceResultVO device, boolean contactChanged) {
        ReflectionTestUtils.invokeMethod(processor, "handleExistingDeviceLogin",
                request, response, device, contactChanged);
    }

    private boolean needFirstTimeSync(VideoDeviceResultVO device) {
        return Boolean.TRUE.equals(ReflectionTestUtils.invokeMethod(
                processor, "needFirstTimeSync", device));
    }

    private VideoDeviceResultVO device(Integer channelCount, String syncTime) {
        return VideoDeviceResultVO.builder()
                .id(7L)
                .deviceIdentification("device")
                .onlineStatus(true)
                .channelCount(channelCount)
                .protocolConfig(VideoDeviceProtocolConfig.builder().catalogSyncTime(syncTime).build())
                .build();
    }

    private static final class TestRegisterRequestProcessor extends RegisterRequestProcessor {
        private final MessageFactory messageFactory;

        private TestRegisterRequestProcessor(MessageFactory messageFactory) {
            this.messageFactory = messageFactory;
        }

        @Override
        public MessageFactory getMessageFactory() {
            return messageFactory;
        }
    }
}
