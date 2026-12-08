package com.mqttsnet.thinglinks.video.gb28181;

import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfig;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfigHolder;
import com.mqttsnet.thinglinks.video.dto.gb28181.cascade.CascadeRecordQuery;
import com.mqttsnet.thinglinks.video.dto.gb28181.record.RecordInfo;
import com.mqttsnet.thinglinks.video.enumeration.gb28181.GbProtocolVersionEnum;
import com.mqttsnet.thinglinks.video.gb28181.cmd.SipMessageBuilder;
import com.mqttsnet.thinglinks.video.gb28181.protocol.Gb2022ProtocolAdapter;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolAdapterFactory;
import com.mqttsnet.thinglinks.video.gb28181.service.cascade.CascadeRecordInfoAuthorizationService;
import com.mqttsnet.thinglinks.video.gb28181.service.cascade.CascadeRecordInfoDispatchService;
import com.mqttsnet.thinglinks.video.gb28181.service.cascade.SuperiorChannelAuthorizationService;
import com.mqttsnet.thinglinks.video.gb28181.transmit.SIPSender;
import com.mqttsnet.thinglinks.video.manager.record.CascadeRecordQueryManager;
import org.dom4j.DocumentHelper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.ArgumentCaptor;
import org.slf4j.MDC;

import javax.sip.SipException;
import javax.sip.header.CallIdHeader;
import javax.sip.message.Request;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Executor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CascadeRecordInfoDispatchServiceTest {

    @AfterEach
    void clear() {
        ContextUtil.remove();
        TenantSipConfigHolder.remove();
        MDC.clear();
    }

    @Test
    void submitInstallsSnapshotRewritesEveryDeviceIdAndRestoresCallerContext() throws Exception {
        Fixture fixture = new Fixture();
        ContextUtil.setTenantId(999L);
        ContextUtil.setCurrentCompanyId(888L);
        TenantSipConfig previous = TenantSipConfig.builder().sipId("previous").build();
        TenantSipConfigHolder.set(previous);
        MDC.put("caller", "keep");
        doAnswer(invocation -> {
            assertEquals(41L, ContextUtil.getTenantId());
            assertEquals(410L, ContextUtil.getCurrentCompanyId());
            assertEquals("local-b", TenantSipConfigHolder.get().getSipId());
            return fixture.claimDecision();
        }).when(fixture.queries).claimPacket("bottom-device", "701", fixture.deliveryId);

        assertTrue(fixture.service.submit(fixture.mapping, fixture.deliveryId));

        ArgumentCaptor<String> xml = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<TenantSipConfig> local = ArgumentCaptor.forClass(TenantSipConfig.class);
        verify(fixture.messages).buildMessageRequest(eq("upper-platform"),
                eq("198.51.100.27"), eq(5090), eq("TCP"), xml.capture(),
                eq(fixture.callId), local.capture(), eq("UTF-8"));
        var root = DocumentHelper.parseText(xml.getValue()).getRootElement();
        assertEquals("exposed-channel", root.elementTextTrim("DeviceID"));
        assertEquals("upper-sn", root.elementTextTrim("SN"));
        assertEquals(List.of("exposed-channel", "exposed-channel"),
                root.element("RecordList").elements("Item").stream()
                        .map(item -> item.elementTextTrim("DeviceID")).toList());
        assertEquals("local-b", local.getValue().getSipId());
        assertEquals("198.51.100.8", local.getValue().getEffectiveHost());
        assertEquals(999L, ContextUtil.getTenantId());
        assertEquals(888L, ContextUtil.getCurrentCompanyId());
        assertSame(previous, TenantSipConfigHolder.get());
        assertEquals("keep", MDC.get("caller"));
        verify(fixture.queries).markDispatched(any());
    }

    @Test
    void definiteAuthorizationRevocationCancelsOwnerInsteadOfRetrying() throws Exception {
        Fixture fixture = new Fixture();
        when(fixture.authorization.requireCurrent(fixture.mapping))
                .thenThrow(new CascadeRecordInfoAuthorizationService.AuthorizationException("revoked"));
        when(fixture.queries.remove(fixture.mapping)).thenReturn(true);

        assertEquals(CascadeRecordInfoDispatchService.DispatchAttempt.CANCELLED,
                fixture.service.dispatch(fixture.mapping, fixture.deliveryId));
        verify(fixture.queries, never()).releasePreSend(any());
        verify(fixture.sender, never()).transmitRequest(any(), any());
    }

    @Test
    void transmitExceptionKeepsSendingAsUnknown() throws Exception {
        Fixture fixture = new Fixture();
        doThrow(new SipException("unknown")).when(fixture.sender)
                .transmitRequest("198.51.100.8", fixture.request);

        assertEquals(CascadeRecordInfoDispatchService.DispatchAttempt.UNKNOWN,
                fixture.service.dispatch(fixture.mapping, fixture.deliveryId));
        verify(fixture.queries).markOutcomeUnknown(any());
        verify(fixture.queries, never()).releasePreSend(any());
    }

    @Test
    void deterministicCharsetPoisonCancelsGenerationInsteadOfHotLoopingReady() throws Exception {
        Fixture fixture = new Fixture();
        com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolAdapter poison =
                mock(com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolAdapter.class);
        when(fixture.adapters.getAdapter(GbProtocolVersionEnum.GB2022))
                .thenReturn(Optional.of(poison));
        when(poison.buildRecordInfoResponseXml(any()))
                .thenThrow(new IllegalArgumentException("unencodable"));
        when(fixture.queries.remove(fixture.mapping)).thenReturn(true);

        assertEquals(CascadeRecordInfoDispatchService.DispatchAttempt.CANCELLED,
                fixture.service.dispatch(fixture.mapping, fixture.deliveryId));
        verify(fixture.queries, never()).releasePreSend(any());
        verify(fixture.sender, never()).transmitRequest(any(), any());
    }

    @Test
    void corruptDurablePayloadCancelsGenerationInsteadOfHotLoopingClaim() {
        Fixture fixture = new Fixture();
        when(fixture.queries.claimPacket("bottom-device", "701", fixture.deliveryId))
                .thenThrow(new CascadeRecordQueryManager.CorruptDeliveryException(
                        "corrupt", new IllegalStateException("bad json")));
        when(fixture.queries.remove(fixture.mapping)).thenReturn(true);

        assertEquals(CascadeRecordInfoDispatchService.DispatchAttempt.CANCELLED,
                fixture.service.dispatch(fixture.mapping, fixture.deliveryId));
        verify(fixture.sender, never()).getNewCallIdHeader(any(), any());
    }

    private static final class Fixture {
        private final String deliveryId = "a".repeat(64);
        private final CascadeRecordQueryManager queries = mock(CascadeRecordQueryManager.class);
        private final CascadeRecordInfoAuthorizationService authorization =
                mock(CascadeRecordInfoAuthorizationService.class);
        private final GbProtocolAdapterFactory adapters = mock(GbProtocolAdapterFactory.class);
        private final SipMessageBuilder messages = mock(SipMessageBuilder.class);
        private final SIPSender sender = mock(SIPSender.class);
        private final Executor direct = Runnable::run;
        private final CascadeRecordQuery mapping = mapping();
        private final RecordInfo payload = payload();
        private final CallIdHeader callId = mock(CallIdHeader.class);
        private final Request request = mock(Request.class);
        private final CascadeRecordInfoDispatchService service;

        private Fixture() {
            service = new CascadeRecordInfoDispatchService(
                    queries, authorization, adapters, messages, sender, direct);
            lenient().when(queries.claimPacket("bottom-device", "701", deliveryId))
                    .thenReturn(claimDecision());
            lenient().when(authorization.requireCurrent(mapping)).thenReturn(
                    new CascadeRecordInfoAuthorizationService.CurrentAuthorization(
                            mock(com.mqttsnet.thinglinks.video.entity.platform.VideoPlatform.class),
                            new SuperiorChannelAuthorizationService.AuthorizedChannel(
                                    "exposed-channel", "bottom-device", "bottom-channel", 71L, 81L)));
            lenient().when(adapters.getAdapter(GbProtocolVersionEnum.GB2022))
                    .thenReturn(Optional.of(new Gb2022ProtocolAdapter()));
            lenient().when(sender.getNewCallIdHeader("198.51.100.8", "TCP")).thenReturn(callId);
            try {
                lenient().when(messages.buildMessageRequest(eq("upper-platform"), eq("198.51.100.27"),
                        eq(5090), eq("TCP"), any(), eq(callId), any(), eq("UTF-8")))
                        .thenReturn(request);
                lenient().doNothing().when(sender).transmitRequest("198.51.100.8", request);
            } catch (Exception impossible) {
                throw new AssertionError(impossible);
            }
            lenient().when(queries.markDispatched(any())).thenReturn(
                    new CascadeRecordQueryManager.DispatchDecision(
                            CascadeRecordQueryManager.DispatchStatus.SENT, false));
        }

        private CascadeRecordQueryManager.ClaimDecision claimDecision() {
            return new CascadeRecordQueryManager.ClaimDecision(
                    CascadeRecordQueryManager.ClaimStatus.CLAIMED,
                    new CascadeRecordQueryManager.DeliveryClaim(mapping, deliveryId,
                            "claim-token", System.currentTimeMillis() + 30_000L, payload));
        }

        private static CascadeRecordQuery mapping() {
            return CascadeRecordQuery.builder().queryId("query-1").tenantId(41L)
                    .createdOrgId(410L).downstreamSn("701")
                    .upstreamPlatformId(7L).upstreamPlatformGbId("upper-platform")
                    .initialRegisteredPeerIp("198.51.100.27").upstreamSn("upper-sn")
                    .exposedChannelId("exposed-channel")
                    .downstreamDeviceId("bottom-device")
                    .downstreamChannelId("bottom-channel")
                    .relationId(71L).relationDeviceChannelId(81L)
                    .localSipId("local-b").localSipHost("198.51.100.8")
                    .localSipPort(5070).localSipDomain("3402000000")
                    .localSipTransport("TCP").upstreamGbVersion("2022")
                    .upstreamServerIp("198.51.100.27").upstreamServerPort(5090)
                    .upstreamTransport("TCP").createdAtEpochMillis(1L)
                    .expiresAtEpochMillis(Long.MAX_VALUE).build();
        }

        private static RecordInfo payload() {
            return RecordInfo.builder().deviceIdentification("bottom-device")
                    .channelIdentification("bottom-channel").sn("701").sumNum(2)
                    .recordList(List.of(item("bottom-channel"), item("spoofed-channel"))).build();
        }

        private static RecordInfo.RecordItem item(String deviceId) {
            return RecordInfo.RecordItem.builder().deviceIdentification(deviceId).name("record")
                    .startTime("2026-08-30T00:00:00").endTime("2026-08-30T00:01:00")
                    .secrecy(0).type("time").build();
        }
    }
}
