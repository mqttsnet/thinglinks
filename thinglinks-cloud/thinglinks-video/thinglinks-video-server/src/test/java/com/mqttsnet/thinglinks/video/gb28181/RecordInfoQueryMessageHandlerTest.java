package com.mqttsnet.thinglinks.video.gb28181;

import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfig;
import com.mqttsnet.thinglinks.video.dto.gb28181.cascade.CascadeRecordQuery;
import com.mqttsnet.thinglinks.video.dto.platform.VideoPlatformInfo;
import com.mqttsnet.thinglinks.video.entity.platform.VideoPlatform;
import com.mqttsnet.thinglinks.video.gb28181.cmd.QueryCommander;
import com.mqttsnet.thinglinks.video.gb28181.platform.PlatformRegisterService;
import com.mqttsnet.thinglinks.video.gb28181.protocol.Gb2016ProtocolAdapter;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolVersionResolver;
import com.mqttsnet.thinglinks.video.gb28181.service.cascade.CascadeRecordInfoAuthorizationService;
import com.mqttsnet.thinglinks.video.gb28181.service.cascade.SuperiorChannelAuthorizationService;
import com.mqttsnet.thinglinks.video.gb28181.service.cascade.SuperiorPlatformRequestAuthenticator;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.query.QueryMessageHandler;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.query.cmd.RecordInfoQueryMessageHandler;
import com.mqttsnet.thinglinks.video.manager.record.CascadeRecordQueryManager;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.service.platform.VideoPlatformService;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import gov.nist.javax.sip.message.SIPRequest;
import org.dom4j.DocumentHelper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.InOrder;

import javax.sip.RequestEvent;
import javax.sip.address.SipURI;
import javax.sip.message.Response;
import java.net.InetAddress;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RecordInfoQueryMessageHandlerTest {

    private VideoPlatformService platforms;
    private PlatformRegisterService registrations;
    private SuperiorChannelAuthorizationService channels;
    private CascadeRecordInfoAuthorizationService mappingAuthorization;
    private VideoDeviceService devices;
    private CascadeRecordQueryManager queries;
    private QueryCommander commander;
    private TenantSipConfigProvider tenantConfigs;
    private GbProtocolVersionResolver versions;
    private RecordInfoQueryMessageHandler handler;
    private SIPRequest request;
    private RequestEvent event;

    @BeforeEach
    void setUp() throws Exception {
        ContextUtil.setTenantId(41L);
        ContextUtil.setCurrentCompanyId(410L);
        platforms = mock(VideoPlatformService.class);
        registrations = mock(PlatformRegisterService.class);
        channels = mock(SuperiorChannelAuthorizationService.class);
        mappingAuthorization = mock(CascadeRecordInfoAuthorizationService.class);
        devices = mock(VideoDeviceService.class);
        queries = mock(CascadeRecordQueryManager.class);
        commander = mock(QueryCommander.class);
        tenantConfigs = mock(TenantSipConfigProvider.class);
        versions = mock(GbProtocolVersionResolver.class);
        // 上级身份校验已抽到 SuperiorPlatformRequestAuthenticator。这里塞一个真的进去、
        // 让它裹住原来的 platforms / registrations 替身：本类既有的打桩全部照旧生效，
        // 用例仍然验的是同一套判定，等于顺带证明抽取没有改变行为。
        handler = spy(new RecordInfoQueryMessageHandler(mock(QueryMessageHandler.class),
                new SuperiorPlatformRequestAuthenticator(platforms, registrations),
                channels, mappingAuthorization, devices,
                queries, commander, tenantConfigs, versions));
        lenient().doReturn(null).when(handler).responseAck(any(), anyInt());
        lenient().doReturn(null).when(handler).responseAck(any(), anyInt(), anyString());
        request = mock(SIPRequest.class);
        SipURI uri = mock(SipURI.class);
        lenient().when(uri.getUser()).thenReturn("local-platform");
        lenient().when(request.getRequestURI()).thenReturn(uri);
        lenient().when(request.getPeerPacketSourceAddress()).thenReturn(InetAddress.getByName("198.51.100.27"));
        event = mock(RequestEvent.class);
        when(event.getRequest()).thenReturn(request);
        configureHappyPath();
    }

    @AfterEach
    void clear() {
        ContextUtil.remove();
    }

    @Test
    void unknownTransmitReturns503ButKeepsDurableMapping() throws Exception {
        when(commander.recordInfoQueryExplicit(anyString(), anyString(), anyString(), anyInt(),
                anyString(), any(), any(), anyString(), anyString(), anyString(), anyInt(), anyString()))
                .thenReturn(new QueryCommander.RecordInfoQueryTransmitResult(
                        QueryCommander.RecordInfoQueryTransmitOutcome.UNKNOWN, "call-1"));

        handler.handForPlatform(event, routed(), DocumentHelper.parseText(validXml()).getRootElement());

        verify(handler).responseAck(request, Response.SERVICE_UNAVAILABLE,
                "bottom RecordInfo query outcome unknown");
        verify(queries, never()).remove(any());
        InOrder order = inOrder(queries, commander);
        order.verify(queries).create(any());
        order.verify(commander).recordInfoQueryExplicit(anyString(), anyString(), anyString(),
                anyInt(), anyString(), any(), any(), anyString(), anyString(), anyString(),
                anyInt(), anyString());
    }

    @Test
    void sentQueryReturns200AndUsesFixedSecondsSecrecyAndType() throws Exception {
        when(commander.recordInfoQueryExplicit(anyString(), anyString(), anyString(), anyInt(),
                anyString(), any(), any(), anyString(), anyString(), anyString(), anyInt(), anyString()))
                .thenReturn(new QueryCommander.RecordInfoQueryTransmitResult(
                        QueryCommander.RecordInfoQueryTransmitOutcome.SENT, "call-1"));

        handler.handForPlatform(event, routed(), DocumentHelper.parseText(validXml()).getRootElement());

        verify(handler).responseAck(request, Response.OK);
        verify(commander).recordInfoQueryExplicit(eq("bottom-device"), eq("bottom-channel"),
                eq("192.0.2.10"), eq(5060), eq("UDP"), any(),
                argThat(config -> "9999000000".equals(config.getDomain())), eq("701"),
                eq("2026-08-30T00:00:00"), eq("2026-08-30T00:01:00"), eq(1), eq("alarm"));
    }

    @Test
    void nonCanonicalOrAmbiguousFieldsAreRejectedBeforeMapping() throws Exception {
        String[] invalid = {
                validXml().replace("<SN>9001</SN>", "<SN> 9001 </SN>"),
                validXml().replace("<Type>alarm</Type>", "<Type>ALARM</Type>"),
                validXml().replace("<Type>alarm</Type>", ""),
                validXml().replace("<Secrecy>1</Secrecy>", "<Secrecy>+1</Secrecy>"),
                validXml().replace("<Secrecy>1</Secrecy>", "<Secrecy>01</Secrecy>"),
                validXml().replace("<SN>9001</SN>", "<SN>9001</SN><SN>9002</SN>")
        };
        for (String xml : invalid) {
            handler.handForPlatform(event, routed(), DocumentHelper.parseText(xml).getRootElement());
        }
        verify(handler, org.mockito.Mockito.times(invalid.length)).responseAck(
                request, Response.BAD_REQUEST, "invalid RecordInfo query");
        verifyNoInteractions(queries);
    }

    @Test
    void requestUriMustTargetThePersistedLocalPlatformIdentity() throws Exception {
        SipURI wrong = mock(SipURI.class);
        when(wrong.getUser()).thenReturn("another-local-id");
        when(request.getRequestURI()).thenReturn(wrong);

        handler.handForPlatform(event, routed(), DocumentHelper.parseText(validXml()).getRootElement());

        verify(handler).responseAck(request, Response.FORBIDDEN,
                "RecordInfo channel authorization denied");
        verifyNoInteractions(queries);
    }

    @Test
    void ambiguousExposedIdIsForbiddenWithoutMappingOrBottomQuery() throws Exception {
        when(channels.requireUnique(any(), eq("exposed-channel"))).thenThrow(
                new SuperiorChannelAuthorizationService.AuthorizationException("ambiguous"));

        handler.handForPlatform(event, routed(), DocumentHelper.parseText(validXml()).getRootElement());

        verify(handler).responseAck(request, Response.FORBIDDEN,
                "RecordInfo channel authorization denied");
        verifyNoInteractions(queries);
        verifyNoInteractions(commander);
    }

    @Test
    void expiredRegistrationIsForbiddenWithoutMappingOrBottomQuery() throws Exception {
        when(registrations.isRegisteredPeer(7L, "198.51.100.27")).thenReturn(false);

        handler.handForPlatform(event, routed(), DocumentHelper.parseText(validXml()).getRootElement());

        verify(handler).responseAck(request, Response.FORBIDDEN,
                "RecordInfo channel authorization denied");
        verifyNoInteractions(queries);
        verifyNoInteractions(commander);
    }

    private void configureHappyPath() {
        VideoPlatform platform = VideoPlatform.builder().enable(true).serverGbId("upper-platform")
                .serverIp("198.51.100.27").serverPort(5090)
                .serverGbDomain("9999000000").deviceGbId("local-platform")
                .transport("TCP").sipIp("198.51.100.8").sipPort(5070)
                .gbVersion(null).createdOrgId(410L).deleted(0).build();
        platform.setId(7L);
        lenient().when(platforms.getByServerGbId("upper-platform")).thenReturn(platform);
        lenient().when(registrations.isRegisteredPeer(7L, "198.51.100.27")).thenReturn(true);
        lenient().when(channels.requireUnique(platform, "exposed-channel")).thenReturn(
                new SuperiorChannelAuthorizationService.AuthorizedChannel(
                        "exposed-channel", "bottom-device", "bottom-channel", 71L, 81L));
        VideoDeviceResultVO device = new VideoDeviceResultVO()
                .setDeviceIdentification("bottom-device").setHost("192.0.2.10")
                .setPort(5060).setTransport("UDP").setOnlineStatus(true);
        lenient().when(devices.getByDeviceIdentification("bottom-device")).thenReturn(device);
        lenient().when(tenantConfigs.resolve()).thenReturn(TenantSipConfig.builder()
                .sipId("default-a").domain("3402000000")
                .host("198.51.100.99").port(5060).build());
        lenient().when(versions.resolveAdapter(device)).thenReturn(new Gb2016ProtocolAdapter());
        lenient().when(queries.create(any())).thenAnswer(invocation -> {
            CascadeRecordQuery mapping = invocation.getArgument(0);
            mapping.setQueryId("query-1");
            mapping.setDownstreamSn("701");
            mapping.setCreatedAtEpochMillis(1L);
            mapping.setExpiresAtEpochMillis(Long.MAX_VALUE);
            return mapping;
        });
    }

    private VideoPlatformInfo routed() {
        VideoPlatformInfo info = new VideoPlatformInfo();
        info.setId(7L);
        info.setServerGBId("upper-platform");
        return info;
    }

    private String validXml() {
        return """
                <Query>
                  <CmdType>RecordInfo</CmdType>
                  <SN>9001</SN>
                  <DeviceID>exposed-channel</DeviceID>
                  <StartTime>2026-08-30T00:00:00</StartTime>
                  <EndTime>2026-08-30T00:01:00</EndTime>
                  <Secrecy>1</Secrecy>
                  <Type>alarm</Type>
                </Query>
                """;
    }
}
