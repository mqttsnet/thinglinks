package com.mqttsnet.thinglinks.video.gb28181.cmd;

import com.mqttsnet.thinglinks.video.enumeration.device.DeviceControlTypeEnum;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfig;
import com.mqttsnet.thinglinks.video.gb28181.TenantSipConfigProvider;
import com.mqttsnet.thinglinks.video.gb28181.event.publisher.SipCommandEventPublisher;
import com.mqttsnet.thinglinks.video.gb28181.event.subscribe.MessageSubscribe;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolAdapter;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolVersionResolver;
import com.mqttsnet.thinglinks.video.gb28181.transmit.SIPSender;
import com.mqttsnet.thinglinks.video.service.device.DeviceControlService;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.ArgumentCaptor;

import javax.sip.header.CallIdHeader;
import javax.sip.message.Request;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DeviceControlSnProducerSharingTest {

    private static final long TENANT_ID = 42L;
    private static final String DEVICE_ID = "34020000001110000001";
    private static final String CHANNEL_ID = "34020000001320000001";

    @AfterEach
    void clearTenant() {
        ContextUtil.remove();
    }

    @Test
    void ptzAndDeviceControlConsumeTheSameGeneratorSequence() throws Exception {
        ContextUtil.setTenantId(TENANT_ID);
        DeviceControlSnGenerator sharedGenerator = new DeviceControlSnGenerator();
        SipMessageBuilder messageBuilder = mock(SipMessageBuilder.class);
        SIPSender sipSender = mock(SIPSender.class);
        TenantSipConfigProvider tenantConfigProvider = mock(TenantSipConfigProvider.class);
        TenantSipConfig tenantConfig = mock(TenantSipConfig.class);
        CallIdHeader callId = mock(CallIdHeader.class);
        Request ptzRequest = mock(Request.class);
        Request controlRequest = mock(Request.class);
        when(tenantConfigProvider.resolve()).thenReturn(tenantConfig);
        when(tenantConfig.getEffectiveHost()).thenReturn("127.0.0.1");
        when(sipSender.getNewCallIdHeader("127.0.0.1", "UDP")).thenReturn(callId);
        when(callId.getCallId()).thenReturn("call-id");

        GbProtocolVersionResolver resolver = mock(GbProtocolVersionResolver.class);
        GbProtocolAdapter adapter = mock(GbProtocolAdapter.class);

        // PTZ 的报文现在由适配器构造（编码随设备版本），所以 SN 直接从适配器入参上捕获，
        // 比从 XML 字符串里翻更贴合本用例的本意：两条链路共用一个 SN 序列。
        ArgumentCaptor<String> ptzSn = ArgumentCaptor.forClass(String.class);
        when(adapter.buildDeviceControlXml(
                ptzSn.capture(),
                org.mockito.ArgumentMatchers.eq(CHANNEL_ID),
                org.mockito.ArgumentMatchers.eq(DeviceControlTypeEnum.PTZ),
                org.mockito.ArgumentMatchers.anyString()))
                .thenReturn("<Control><SN>1</SN></Control>");
        when(adapter.getEncoding()).thenReturn("UTF-8");
        when(messageBuilder.buildMessageRequest(
                DEVICE_ID, "192.0.2.10", 5060, "UDP", "<Control><SN>1</SN></Control>",
                callId, tenantConfig, "UTF-8"))
                .thenReturn(ptzRequest);

        PTZCommander ptzCommander = new PTZCommander(
                messageBuilder, sipSender, tenantConfigProvider,
                mock(SipCommandEventPublisher.class), sharedGenerator);
        ptzCommander.directionControl(
                DEVICE_ID, CHANNEL_ID, "192.0.2.10", 5060, "UDP", 1, 0, 32, adapter);

        VideoDeviceService videoDeviceService = mock(VideoDeviceService.class);
        MessageSubscribe messageSubscribe = mock(MessageSubscribe.class);
        VideoDeviceResultVO device = VideoDeviceResultVO.builder()
                .deviceIdentification(DEVICE_ID)
                .onlineStatus(true)
                .host("192.0.2.10")
                .port(5060)
                .transport("UDP")
                .build();
        when(videoDeviceService.getByDeviceIdentification(DEVICE_ID)).thenReturn(device);
        when(resolver.resolveAdapter(device)).thenReturn(adapter);
        when(adapter.buildTeleBootXml("2", CHANNEL_ID)).thenReturn("<Control><SN>2</SN></Control>");
        when(messageSubscribe.subscribe("DeviceControl", "2", DEVICE_ID, 5_000L))
                .thenReturn(CompletableFuture.completedFuture(
                        new MessageSubscribe.MsgResult(0, "成功", "OK")));
        when(messageBuilder.buildMessageRequest(
                DEVICE_ID, "192.0.2.10", 5060, "UDP", "<Control><SN>2</SN></Control>",
                callId, tenantConfig, "UTF-8"))
                .thenReturn(controlRequest);

        DeviceControlService controlService = new DeviceControlService(
                videoDeviceService, messageBuilder, sipSender, tenantConfigProvider,
                messageSubscribe, resolver, sharedGenerator);
        controlService.teleBoot(DEVICE_ID, CHANNEL_ID);

        assertEquals("1", ptzSn.getValue(), "PTZ 应当消费到序列的第一个 SN");
        verify(adapter).buildTeleBootXml("2", CHANNEL_ID);
        verify(sipSender).transmitRequest("127.0.0.1", ptzRequest);
        verify(sipSender).transmitRequest("127.0.0.1", controlRequest);
    }
}
