package com.mqttsnet.thinglinks.video.service.device;

import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfig;
import com.mqttsnet.thinglinks.video.config.gb28181.SipConfig;
import com.mqttsnet.thinglinks.video.gb28181.SipLayer;
import com.mqttsnet.thinglinks.video.gb28181.TenantSipConfigProvider;
import com.mqttsnet.thinglinks.video.gb28181.cmd.DeviceControlSnGenerator;
import com.mqttsnet.thinglinks.video.gb28181.cmd.SipMessageBuilder;
import com.mqttsnet.thinglinks.video.gb28181.event.subscribe.MessageSubscribe;
import com.mqttsnet.thinglinks.video.gb28181.event.subscribe.SipSubscribe;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolAdapter;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolVersionResolver;
import com.mqttsnet.thinglinks.video.gb28181.transmit.SIPSender;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import javax.sip.header.ViaHeader;
import javax.sip.message.Request;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DeviceControlRealSipSenderFailureTest {

    private static final long TENANT_ID = 42L;
    private static final String DEVICE_ID = "34020000001110000001";
    private static final String CHANNEL_ID = "34020000001320000001";

    @AfterEach
    void clearTenant() {
        ContextUtil.remove();
    }

    @Test
    void realSenderWithoutProviderFailsImmediatelyAndCancelsInsteadOfWaitingFiveSeconds() throws Exception {
        ContextUtil.setTenantId(TENANT_ID);
        SipLayer sipLayer = mock(SipLayer.class);
        SIPSender realSender = new SIPSender(
                sipLayer, mock(SipSubscribe.class), mock(SipConfig.class));
        VideoDeviceService deviceService = mock(VideoDeviceService.class);
        SipMessageBuilder messageBuilder = mock(SipMessageBuilder.class);
        TenantSipConfigProvider configProvider = mock(TenantSipConfigProvider.class);
        MessageSubscribe messageSubscribe = mock(MessageSubscribe.class);
        GbProtocolVersionResolver resolver = mock(GbProtocolVersionResolver.class);
        GbProtocolAdapter adapter = mock(GbProtocolAdapter.class);
        DeviceControlSnGenerator snGenerator = mock(DeviceControlSnGenerator.class);
        TenantSipConfig tenantConfig = mock(TenantSipConfig.class);
        Request request = mock(Request.class);
        ViaHeader viaHeader = mock(ViaHeader.class);
        VideoDeviceResultVO device = VideoDeviceResultVO.builder()
                .deviceIdentification(DEVICE_ID)
                .onlineStatus(true)
                .host("192.0.2.10")
                .port(5060)
                .transport("UDP")
                .build();
        when(deviceService.getByDeviceIdentification(DEVICE_ID)).thenReturn(device);
        when(resolver.resolveAdapter(device)).thenReturn(adapter);
        when(adapter.getEncoding()).thenReturn("UTF-8");
        when(adapter.buildTeleBootXml("1", CHANNEL_ID)).thenReturn("<Control/>");
        when(snGenerator.next()).thenReturn(1);
        when(configProvider.resolve()).thenReturn(tenantConfig);
        when(tenantConfig.getEffectiveHost()).thenReturn("127.0.0.1");
        when(messageSubscribe.subscribe("DeviceControl", "1", DEVICE_ID, 5_000L))
                .thenReturn(new CompletableFuture<>());
        when(messageBuilder.buildMessageRequest(
                DEVICE_ID, "192.0.2.10", 5060, "UDP", "<Control/>",
                null, tenantConfig, "UTF-8"))
                .thenReturn(request);
        when(request.getHeader(ViaHeader.NAME)).thenReturn(viaHeader);
        when(viaHeader.getTransport()).thenReturn("UDP");
        when(sipLayer.getUdpSipProvider("127.0.0.1")).thenReturn(null);
        when(sipLayer.getUdpSipProvider()).thenReturn(null);
        DeviceControlService service = new DeviceControlService(
                deviceService, messageBuilder, realSender, configProvider,
                messageSubscribe, resolver, snGenerator);

        Instant started = Instant.now();
        BizException failure = assertThrows(BizException.class,
                () -> service.teleBoot(DEVICE_ID, CHANNEL_ID));

        assertEquals(109_001_003, failure.getCode());
        assertTrue(Duration.between(started, Instant.now()).toMillis() < 1_000L);
        verify(messageSubscribe).cancel(TENANT_ID, DEVICE_ID, "DeviceControl", "1");
    }
}
