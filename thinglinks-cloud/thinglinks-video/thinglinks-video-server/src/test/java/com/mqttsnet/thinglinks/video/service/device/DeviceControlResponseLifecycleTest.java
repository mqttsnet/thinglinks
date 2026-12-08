package com.mqttsnet.thinglinks.video.service.device;

import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfig;
import com.mqttsnet.thinglinks.video.enumeration.device.DeviceControlTypeEnum;
import com.mqttsnet.thinglinks.video.gb28181.TenantSipConfigProvider;
import com.mqttsnet.thinglinks.video.gb28181.cmd.DeviceControlSnGenerator;
import com.mqttsnet.thinglinks.video.gb28181.cmd.SipMessageBuilder;
import com.mqttsnet.thinglinks.video.gb28181.event.subscribe.MessageSubscribe;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolAdapter;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolVersionResolver;
import com.mqttsnet.thinglinks.video.gb28181.transmit.SIPSender;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.quality.Strictness;
import org.mockito.junit.jupiter.MockitoSettings;

import javax.sip.SipException;
import javax.sip.header.CallIdHeader;
import javax.sip.message.Request;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class DeviceControlResponseLifecycleTest {

    private static final long TENANT_ID = 42L;
    private static final String DEVICE_ID = "34020000001110000001";
    private static final String CHANNEL_ID = "34020000001320000001";
    private static final String XML = "<Control><CmdType>DeviceControl</CmdType></Control>";

    @Mock
    private VideoDeviceService videoDeviceService;
    @Mock
    private SipMessageBuilder sipMessageBuilder;
    @Mock
    private SIPSender sipSender;
    @Mock
    private TenantSipConfigProvider tenantSipConfigProvider;
    @Mock
    private MessageSubscribe messageSubscribe;
    @Mock
    private GbProtocolVersionResolver protocolVersionResolver;
    @Mock
    private GbProtocolAdapter protocolAdapter;
    @Mock
    private TenantSipConfig tenantSipConfig;
    @Mock
    private CallIdHeader callIdHeader;
    @Mock
    private Request request;
    @Mock
    private DeviceControlSnGenerator snGenerator;

    @InjectMocks
    private DeviceControlService service;

    private VideoDeviceResultVO device;

    @BeforeEach
    void setUp() throws Exception {
        ContextUtil.setTenantId(TENANT_ID);
        device = VideoDeviceResultVO.builder()
                .deviceIdentification(DEVICE_ID)
                .onlineStatus(true)
                .host("192.0.2.10")
                .port(5060)
                .transport("UDP")
                .build();
        when(videoDeviceService.getByDeviceIdentification(DEVICE_ID)).thenReturn(device);
        when(protocolVersionResolver.resolveAdapter(device)).thenReturn(protocolAdapter);
        when(snGenerator.next()).thenReturn(1);
        when(protocolAdapter.getEncoding()).thenReturn("UTF-8");
        when(protocolAdapter.buildTeleBootXml("1", CHANNEL_ID)).thenReturn(XML);
        when(tenantSipConfigProvider.resolve()).thenReturn(tenantSipConfig);
        when(tenantSipConfig.getEffectiveHost()).thenReturn("127.0.0.1");
        when(sipSender.getNewCallIdHeader("127.0.0.1", "UDP")).thenReturn(callIdHeader);
        lenient().when(sipMessageBuilder.buildMessageRequest(
                        DEVICE_ID, "192.0.2.10", 5060, "UDP", XML,
                        callIdHeader, tenantSipConfig))
                .thenReturn(request);
        lenient().when(sipMessageBuilder.buildMessageRequest(
                        DEVICE_ID, "192.0.2.10", 5060, "UDP", XML,
                        callIdHeader, tenantSipConfig, "UTF-8"))
                .thenReturn(request);
        when(messageSubscribe.subscribe("DeviceControl", "1", DEVICE_ID, 5_000L))
                .thenReturn(CompletableFuture.completedFuture(
                        new MessageSubscribe.MsgResult(0, "成功", "OK")));
    }

    @AfterEach
    void clearContext() {
        ContextUtil.remove();
    }

    @Test
    void subscribesBeforeXmlBuildAndSendThenReturnsOnlyAfterOk() throws Exception {
        service.teleBoot(DEVICE_ID, CHANNEL_ID);

        InOrder order = inOrder(messageSubscribe, protocolAdapter, sipMessageBuilder, sipSender);
        order.verify(messageSubscribe).subscribe("DeviceControl", "1", DEVICE_ID, 5_000L);
        order.verify(protocolAdapter).buildTeleBootXml("1", CHANNEL_ID);
        order.verify(sipMessageBuilder).buildMessageRequest(
                DEVICE_ID, "192.0.2.10", 5060, "UDP", XML,
                callIdHeader, tenantSipConfig, "UTF-8");
        order.verify(sipSender).transmitRequest("127.0.0.1", request);
    }

    @Test
    void nonSuccessResponseUsesPreciseFailureCode() {
        when(messageSubscribe.subscribe("DeviceControl", "1", DEVICE_ID, 5_000L))
                .thenReturn(CompletableFuture.completedFuture(
                        new MessageSubscribe.MsgResult(100, "失败", "ERROR")));

        BizException failure = assertThrows(BizException.class,
                () -> service.teleBoot(DEVICE_ID, CHANNEL_ID));

        assertEquals(109_001_003, failure.getCode());
        assertEquals("设备返回控制失败", failure.getMessage());
    }

    @Test
    void timeoutOrMissingResponseUsesPreciseTimeoutCode() {
        CompletableFuture<MessageSubscribe.MsgResult> timeout = new CompletableFuture<>();
        timeout.completeExceptionally(new TimeoutException("no response"));
        when(messageSubscribe.subscribe("DeviceControl", "1", DEVICE_ID, 5_000L))
                .thenReturn(timeout);

        BizException failure = assertThrows(BizException.class,
                () -> service.teleBoot(DEVICE_ID, CHANNEL_ID));

        assertEquals(109_001_004, failure.getCode());
        assertEquals("设备未在超时内应答控制命令", failure.getMessage());
        verify(messageSubscribe).cancel(TENANT_ID, DEVICE_ID, "DeviceControl", "1");
    }

    @Test
    void sendFailureCancelsSubscriptionAndUsesFailureCode() throws Exception {
        doThrow(new SipException("authorization=Bearer should-not-leak"))
                .when(sipSender).transmitRequest(anyString(), any());

        BizException failure = assertThrows(BizException.class,
                () -> service.teleBoot(DEVICE_ID, CHANNEL_ID));

        assertEquals(109_001_003, failure.getCode());
        verify(messageSubscribe).cancel(TENANT_ID, DEVICE_ID, "DeviceControl", "1");
    }

    @Test
    void xmlBuildFailureCancelsSemanticSubscriptionAndUsesFailureCode() {
        when(protocolAdapter.buildTeleBootXml("1", CHANNEL_ID))
                .thenThrow(new IllegalArgumentException("malformed control"));

        BizException failure = assertThrows(BizException.class,
                () -> service.teleBoot(DEVICE_ID, CHANNEL_ID));

        assertEquals(109_001_003, failure.getCode());
        verify(messageSubscribe).cancel(TENANT_ID, DEVICE_ID, "DeviceControl", "1");
    }

    @Test
    void cancelledWaitCancelsSemanticSubscriptionImmediately() {
        CompletableFuture<MessageSubscribe.MsgResult> cancelled = new CompletableFuture<>();
        cancelled.cancel(false);
        when(messageSubscribe.subscribe("DeviceControl", "1", DEVICE_ID, 5_000L))
                .thenReturn(cancelled);

        BizException failure = assertThrows(BizException.class,
                () -> service.teleBoot(DEVICE_ID, CHANNEL_ID));

        assertEquals(109_001_004, failure.getCode());
        verify(messageSubscribe).cancel(TENANT_ID, DEVICE_ID, "DeviceControl", "1");
    }

    @Test
    void interruptedWaitRestoresInterruptFlagAndCancelsSemanticSubscription() {
        when(messageSubscribe.subscribe("DeviceControl", "1", DEVICE_ID, 5_000L))
                .thenReturn(new CompletableFuture<>());
        Thread.currentThread().interrupt();

        try {
            BizException failure = assertThrows(BizException.class,
                    () -> service.teleBoot(DEVICE_ID, CHANNEL_ID));

            assertEquals(109_001_004, failure.getCode());
            assertTrue(Thread.currentThread().isInterrupted());
            verify(messageSubscribe).cancel(TENANT_ID, DEVICE_ID, "DeviceControl", "1");
        } finally {
            Thread.interrupted();
        }
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "ERROR"})
    void successCodeWithoutStrictOkResultStillUsesFailureCode(String resultValue) {
        when(messageSubscribe.subscribe("DeviceControl", "1", DEVICE_ID, 5_000L))
                .thenReturn(CompletableFuture.completedFuture(
                        new MessageSubscribe.MsgResult(0, "成功", resultValue)));

        BizException failure = assertThrows(BizException.class,
                () -> service.teleBoot(DEVICE_ID, CHANNEL_ID));

        assertEquals(109_001_003, failure.getCode());
    }

    @Test
    void forceKeyFrameGoesThroughDedicatedIFrameBuilder() throws Exception {
        // 强制关键帧不再走 controlValue 为 null 的通用分支，改走专用构造，
        // 由它把取值固定成 Send（见 GbProtocolAdapter.buildIFrameXml）。
        String iFrameXml = "<Control><CmdType>DeviceControl</CmdType><IFameCmd>Send</IFameCmd></Control>";
        when(protocolAdapter.buildIFrameXml("1", CHANNEL_ID)).thenReturn(iFrameXml);
        when(sipMessageBuilder.buildMessageRequest(
                DEVICE_ID, "192.0.2.10", 5060, "UDP", iFrameXml,
                callIdHeader, tenantSipConfig, "UTF-8")).thenReturn(request);

        service.forceKeyFrame(DEVICE_ID, CHANNEL_ID);

        verify(protocolAdapter).buildIFrameXml("1", CHANNEL_ID);
        verify(protocolAdapter, never()).buildDeviceControlXml(
                anyString(), anyString(), eq(DeviceControlTypeEnum.I_FRAME), any());
        verify(sipSender).transmitRequest("127.0.0.1", request);
    }

    @Test
    void ptzCommandReturnsWithoutWaitingForResponse() throws Exception {
        // 国标的 PTZCmd 没有应用层应答。若通用入口对所有命令一律「订阅 SN 再等 Result=OK」，
        // 下发 PTZCmd 必然等满 5 秒后抛超时——即使指令已经送达、云台已经转了。
        String ptzXml = "<Control><CmdType>DeviceControl</CmdType><PTZCmd>A50F01001000BF</PTZCmd></Control>";
        when(protocolAdapter.buildDeviceControlXml(
                "1", CHANNEL_ID, DeviceControlTypeEnum.PTZ, "A50F01001000BF")).thenReturn(ptzXml);
        when(sipMessageBuilder.buildMessageRequest(
                DEVICE_ID, "192.0.2.10", 5060, "UDP", ptzXml,
                callIdHeader, tenantSipConfig, "UTF-8")).thenReturn(request);

        service.deviceControl(DEVICE_ID, CHANNEL_ID,
                DeviceControlTypeEnum.PTZ.getValue(), "A50F01001000BF");

        // 报文照发
        verify(sipSender).transmitRequest("127.0.0.1", request);
        // 但既不订阅、也不取消——压根没建过订阅
        verify(messageSubscribe, never()).subscribe(anyString(), anyString(), anyString(), anyLong());
        verify(messageSubscribe, never()).cancel(any(), anyString(), anyString(), anyString());
    }

    @Test
    void nonPtzCommandStillWaitsForResponse() throws Exception {
        // 反向钉住：改动只针对 PTZCmd，其余命令的同步闭环不能被顺手拆掉。
        service.teleBoot(DEVICE_ID, CHANNEL_ID);

        verify(messageSubscribe).subscribe("DeviceControl", "1", DEVICE_ID, 5_000L);
        verify(sipSender).transmitRequest("127.0.0.1", request);
    }

    @Test
    void ptzCommandSendFailureStillPropagates() throws Exception {
        // 不等应答不等于不管发送失败：传输层抛异常仍要变成控制失败。
        String ptzXml = "<Control><CmdType>DeviceControl</CmdType><PTZCmd>A50F01001000BF</PTZCmd></Control>";
        when(protocolAdapter.buildDeviceControlXml(
                "1", CHANNEL_ID, DeviceControlTypeEnum.PTZ, "A50F01001000BF")).thenReturn(ptzXml);
        when(sipMessageBuilder.buildMessageRequest(
                DEVICE_ID, "192.0.2.10", 5060, "UDP", ptzXml,
                callIdHeader, tenantSipConfig, "UTF-8")).thenReturn(request);
        doThrow(new SipException("boom")).when(sipSender).transmitRequest("127.0.0.1", request);

        assertThrows(BizException.class, () -> service.deviceControl(
                DEVICE_ID, CHANNEL_ID, DeviceControlTypeEnum.PTZ.getValue(), "A50F01001000BF"));
    }
}
