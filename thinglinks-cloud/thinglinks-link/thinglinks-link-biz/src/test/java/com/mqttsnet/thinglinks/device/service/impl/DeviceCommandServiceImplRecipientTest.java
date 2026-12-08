package com.mqttsnet.thinglinks.device.service.impl;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.protocol.factory.ProtocolMessageAdapter;
import com.mqttsnet.basic.protocol.model.EncryptionDetailsDTO;
import com.mqttsnet.basic.protocol.model.ProtocolDataMessageDTO;
import com.mqttsnet.thinglinks.broker.DeviceDownlinkFacade;
import com.mqttsnet.thinglinks.broker.MqttBrokerOpenInnerFacade;
import com.mqttsnet.thinglinks.broker.WebSocketBrokerOpenInnerFacade;
import com.mqttsnet.thinglinks.cache.helper.LinkCacheDataHelper;
import com.mqttsnet.thinglinks.cache.vo.device.DeviceCacheVO;
import com.mqttsnet.thinglinks.device.service.DeviceService;
import com.mqttsnet.thinglinks.protocol.vo.param.CommandIssueRequestParam;
import com.mqttsnet.thinglinks.vo.query.DownlinkCommand;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.lang.reflect.InvocationTargetException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** No application context, network, repository writes, or real credential material. */
class DeviceCommandServiceImplRecipientTest {
    private static final String CHILD = "test-child";
    private static final String GATEWAY = "test-gateway";
    private static final long TIMESTAMP = 1_800_000_000_000L;

    private static String sign(String fixtureKey) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest((TIMESTAMP + ":" + fixtureKey).getBytes(StandardCharsets.UTF_8)));
        } catch (Exception error) { throw new AssertionError(error); }
    }

    private static DeviceCacheVO device(String id, int type, String prefix, int cipherFlag) {
        return DeviceCacheVO.builder().tenantId(1L).deviceIdentification(id).nodeType(type)
                .productIdentification(prefix + "-product").boundProductVersionNo(prefix + "-version")
                .clientId(prefix + "-client").deviceSdkVersion(prefix + "-sdk")
                .signKey(prefix + "-fixture-sign").encryptKey(prefix + "-fixture-key")
                .encryptVector(prefix + "-fixture-iv").encryptMethod(cipherFlag).build();
    }

    private static final class Fixture {
        final LinkCacheDataHelper cache = mock(LinkCacheDataHelper.class);
        final DeviceDownlinkFacade downlink = mock(DeviceDownlinkFacade.class);
        final ProtocolMessageAdapter adapter = mock(ProtocolMessageAdapter.class);
        final DeviceCacheVO child = device(CHILD, 2, "child", 0).setGatewayId(GATEWAY);
        final DeviceCacheVO gateway = device(GATEWAY, 1, "gateway", 2);
        final DeviceCommandServiceImpl service = new DeviceCommandServiceImpl(cache,
                mock(MqttBrokerOpenInnerFacade.class), mock(WebSocketBrokerOpenInnerFacade.class),
                downlink, mock(DeviceService.class), adapter);

        Fixture() throws Exception {
            ContextUtil.setTenantId(1L);
            when(cache.getDeviceCacheVO(CHILD)).thenReturn(Optional.of(child));
            when(cache.getDeviceCacheVO(GATEWAY)).thenReturn(Optional.of(gateway));
            when(cache.resolveProtocolType("child-product", "child-version")).thenReturn(Optional.of("WEBSOCKET"));
            when(cache.resolveProtocolType("gateway-product", "gateway-version")).thenReturn(Optional.of("MQTT"));
            doReturn(R.success("accepted")).when(downlink).dispatch(any(DownlinkCommand.class));
            when(adapter.buildResponse(anyString(), any(EncryptionDetailsDTO.class))).thenAnswer(invocation -> {
                EncryptionDetailsDTO cipher = invocation.getArgument(1);
                return new ProtocolDataMessageDTO<JSONObject>()
                        .setHead(new ProtocolDataMessageDTO.Head(cipher.getCipherFlag(), cipher.getMId(), TIMESTAMP))
                        .setDataBody(JSON.parseObject(invocation.<String>getArgument(0)))
                        .setDataSign(sign(cipher.getSignKey()));
            });
        }
        void send() {
            ReflectionTestUtils.invokeMethod(service, "buildAndSendMessage", CHILD,
                    CommandIssueRequestParam.builder().deviceIdentification(CHILD)
                            .productIdentification("product-test").versionNo("version-test")
                            .msgType("cloudReq").serviceCode("boiler").cmd("set_temperature")
                            .params(Map.of("value", 41)).build());
        }
        DownlinkCommand sent() {
            ArgumentCaptor<DownlinkCommand> capture = ArgumentCaptor.forClass(DownlinkCommand.class);
            verify(downlink).dispatch(capture.capture()); return capture.getValue();
        }
        EncryptionDetailsDTO cipher() throws Exception {
            ArgumentCaptor<EncryptionDetailsDTO> capture = ArgumentCaptor.forClass(EncryptionDetailsDTO.class);
            verify(adapter).buildResponse(anyString(), capture.capture()); return capture.getValue();
        }
    }

    @Test
    void childBusinessIdentityUsesGatewayEnvelopeAndTransport() throws Exception {
        Fixture f = new Fixture(); f.send();
        DownlinkCommand sent = f.sent(); EncryptionDetailsDTO cipher = f.cipher();
        assertEquals(f.gateway.getSignKey(), cipher.getSignKey(), "envelope must use receiver gateway signing identity");
        assertEquals(f.gateway.getEncryptKey(), cipher.getEncryptKey());
        assertEquals(f.gateway.getEncryptVector(), cipher.getEncryptVector());
        assertEquals(f.gateway.getEncryptMethod(), cipher.getCipherFlag());
        assertEquals("/gateway-sdk/devices/" + GATEWAY + "/command", sent.getTopic());
        assertEquals(GATEWAY, sent.getDeviceIdentification());
        assertEquals("gateway-client", sent.getClientId()); assertEquals("MQTT", sent.getProtocolType());
        JSONObject envelope = JSON.parseObject(sent.getPayload());
        assertEquals(sign(f.gateway.getSignKey()), envelope.getString("dataSign"));
        assertNotEquals(sign(f.child.getSignKey()), envelope.getString("dataSign"));
        JSONObject body = envelope.getJSONObject("dataBody");
        assertEquals(CHILD, body.getString("deviceIdentification"));
        assertEquals("product-test", body.getString("productIdentification"));
        assertEquals("version-test", body.getString("versionNo"));
        assertEquals("boiler", body.getString("serviceCode")); assertEquals("set_temperature", body.getString("cmd"));
        assertEquals(41, body.getJSONObject("params").getIntValue("value"));
        verify(f.cache, never()).resolveProtocolType("child-product", "child-version");
    }

    @Test
    void ordinaryAndGatewayDevicesRetainTheirOwnTransportIdentity() throws Exception {
        for (int type : new int[]{0, 1}) {
            Fixture f = new Fixture(); f.child.setNodeType(type); f.send();
            assertEquals(f.child.getSignKey(), f.cipher().getSignKey());
            assertEquals(CHILD, f.sent().getDeviceIdentification());
            assertEquals("/child-sdk/devices/" + CHILD + "/command", f.sent().getTopic());
            assertEquals("child-client", f.sent().getClientId()); assertEquals("WEBSOCKET", f.sent().getProtocolType());
            verify(f.cache, never()).getDeviceCacheVO(GATEWAY);
        }
    }

    @Test
    void missingGatewayIsRejectedBeforeEnvelopeOrDispatch() throws Exception {
        Fixture f = new Fixture(); when(f.cache.getDeviceCacheVO(GATEWAY)).thenReturn(Optional.empty());
        assertThrows(BizException.class, f::send); verifyNoInteractions(f.adapter, f.downlink);
    }

    @Test
    void invalidGatewayReferencesAreRejectedBeforeEnvelopeOrDispatch() throws Exception {
        for (String gatewayId : new String[]{null, "", " ", CHILD}) {
            Fixture f = new Fixture(); f.child.setGatewayId(gatewayId);
            assertThrows(BizException.class, f::send); verifyNoInteractions(f.adapter, f.downlink);
        }
    }

    @Test
    void ordinaryParentAndMismatchedCacheIdentityAreRejected() throws Exception {
        Fixture f = new Fixture(); f.gateway.setNodeType(0);
        assertThrows(BizException.class, f::send); verifyNoInteractions(f.adapter, f.downlink);
        Fixture g = new Fixture(); g.gateway.setDeviceIdentification("unrelated-gateway");
        assertThrows(BizException.class, g::send); verifyNoInteractions(g.adapter, g.downlink);
    }

    @Test
    void crossTenantAndUnknownTenantParentsAreRejectedBeforeEnvelope() throws Exception {
        for (Long tenant : new Long[]{2L, null}) {
            Fixture f = new Fixture(); f.gateway.setTenantId(tenant);
            assertThrows(BizException.class, f::send); verifyNoInteractions(f.adapter, f.downlink);
        }
        Fixture f = new Fixture(); f.child.setTenantId(null);
        assertThrows(BizException.class, f::send); verifyNoInteractions(f.adapter, f.downlink);
    }

    @Test
    void nullEnvelopeAndEnvelopeFailureNeverPublishAnEmptyJsonFallback() throws Exception {
        Fixture f = new Fixture(); when(f.adapter.buildResponse(anyString(), any(EncryptionDetailsDTO.class))).thenReturn(null);
        assertThrows(BizException.class, f::send); verifyNoInteractions(f.downlink);
        Fixture g = new Fixture(); when(g.adapter.buildResponse(anyString(), any(EncryptionDetailsDTO.class)))
                .thenThrow(new IllegalArgumentException("fixture-sensitive-material"));
        BizException failure = assertThrows(BizException.class, g::send);
        assertFalse(failure.getMessage().contains("fixture-sensitive-material")); verifyNoInteractions(g.downlink);
    }

    /** Optional plain runner for the existing local compiled-module classpath. Maven runs the same @Test methods. */
    public static void main(String[] args) throws Exception {
        int passed = 0, failed = 0;
        for (var method : DeviceCommandServiceImplRecipientTest.class.getDeclaredMethods()) {
            if (!method.isAnnotationPresent(Test.class)) continue;
            try { method.invoke(new DeviceCommandServiceImplRecipientTest()); passed++; System.out.println("PASS " + method.getName()); }
            catch (InvocationTargetException error) { failed++; System.out.println("FAIL " + method.getName() + ": " + error.getCause().getMessage()); }
            finally { ContextUtil.remove(); }
        }
        System.out.println("recipient tests: passed=" + passed + " failed=" + failed);
        if (failed > 0) throw new AssertionError("recipient tests failed: " + failed);
    }
}
