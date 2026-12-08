package com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.mqttsnet.thinglinks.video.cache.VideoCacheDataHelper;
import com.mqttsnet.thinglinks.video.cache.VideoDeviceCacheVO;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfigHolder;
import com.mqttsnet.thinglinks.video.config.UserSetting;
import com.mqttsnet.thinglinks.video.dto.device.config.VideoDeviceProtocolConfig;
import com.mqttsnet.thinglinks.video.dto.platform.VideoPlatformInfo;
import com.mqttsnet.thinglinks.video.entity.platform.VideoPlatform;
import com.mqttsnet.thinglinks.video.gb28181.event.subscribe.SipSubscribe;
import com.mqttsnet.thinglinks.video.gb28181.platform.PlatformRegisterService;
import com.mqttsnet.thinglinks.video.gb28181.transmit.observer.SIPProcessorObserver;
import com.mqttsnet.thinglinks.video.manager.stream.SipInviteSessionManager;
import com.mqttsnet.thinglinks.video.service.platform.VideoPlatformService;
import gov.nist.javax.sip.message.SIPRequest;
import gov.nist.javax.sip.message.SIPResponse;
import org.dom4j.DocumentException;
import org.dom4j.DocumentHelper;
import org.dom4j.Element;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import org.springframework.test.util.ReflectionTestUtils;

import javax.sip.RequestEvent;
import javax.sip.SipFactory;
import javax.sip.address.Address;
import javax.sip.address.AddressFactory;
import javax.sip.header.CSeqHeader;
import javax.sip.header.CallIdHeader;
import javax.sip.header.FromHeader;
import javax.sip.header.HeaderFactory;
import javax.sip.message.Response;
import java.net.InetAddress;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MessageRequestProcessorPlatformRoutingTest {

    private static final String SENDER_ID = "34020000002000000001";
    private static final long PLATFORM_ID = 9_223_372_036_854_700L;

    private VideoCacheDataHelper cacheDataHelper;
    private SipInviteSessionManager sessionManager;
    private VideoPlatformService platformService;
    private PlatformRegisterService registerService;
    private IMessageHandler messageHandler;
    private TestMessageRequestProcessor processor;

    @BeforeAll
    static void configureSipFactory() {
        SipFactory.getInstance().setPathName("gov.nist");
    }

    @BeforeEach
    void setUp() throws Exception {
        cacheDataHelper = mock(VideoCacheDataHelper.class);
        sessionManager = mock(SipInviteSessionManager.class);
        platformService = mock(VideoPlatformService.class);
        registerService = mock(PlatformRegisterService.class);
        messageHandler = mock(IMessageHandler.class);
        processor = new TestMessageRequestProcessor(
                mock(SIPProcessorObserver.class), mock(SipSubscribe.class), sessionManager, cacheDataHelper);
        ReflectionTestUtils.setField(processor, "videoPlatformService", platformService);
        ReflectionTestUtils.setField(processor, "platformRegisterService", registerService);
        ReflectionTestUtils.setField(processor, "userSetting", new UserSetting());
        processor.addHandler("Query", messageHandler);
        lenient().when(sessionManager.getSsrcTransactionByCallId(anyString(), anyString())).thenReturn(null);
        lenient().when(registerService.isRegisteredPeer(PLATFORM_ID, "198.51.100.27")).thenReturn(true);
    }

    @AfterEach
    void clearThreadContext() {
        ContextUtil.remove();
        TenantSipConfigHolder.remove();
        org.slf4j.MDC.clear();
    }

    @Test
    void knownDeviceUsesDeviceBranchWithoutLookingUpPlatform() throws Exception {
        VideoDeviceCacheVO cached = VideoDeviceCacheVO.builder()
                .id(11L)
                .deviceIdentification(SENDER_ID)
                .build();
        when(cacheDataHelper.getDeviceInfo(SENDER_ID)).thenReturn(cached);
        RequestEvent event = requestEvent(SENDER_ID);

        processor.process(event);

        ArgumentCaptor<com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO> device =
                ArgumentCaptor.forClass(com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO.class);
        verify(messageHandler).handForDevice(any(), device.capture(), any());
        assertEquals(SENDER_ID, device.getValue().getDeviceIdentification());
        verifyNoInteractions(platformService, registerService);
        assertNull(processor.lastAckStatus);
    }

    @Test
    void registeredSuperiorUsesReachablePlatformBranchWithLongIdentity() throws Exception {
        VideoPlatform platform = platform();
        when(cacheDataHelper.getDeviceInfo(SENDER_ID)).thenReturn(null);
        when(platformService.getByServerGbId(SENDER_ID)).thenReturn(platform);
        RequestEvent event = requestEvent(SENDER_ID);

        processor.process(event);

        ArgumentCaptor<VideoPlatformInfo> captured = ArgumentCaptor.forClass(VideoPlatformInfo.class);
        verify(messageHandler).handForPlatform(any(), captured.capture(), any());
        assertEquals(Long.valueOf(PLATFORM_ID), captured.getValue().getId());
        assertEquals(SENDER_ID, captured.getValue().getServerGBId());
        assertEquals("34020000002000000999", captured.getValue().getDeviceGBId());
        assertEquals("2022", captured.getValue().getGbVersion());
        assertEquals("192.0.2.10", captured.getValue().getSipIp());
        assertEquals(5060, captured.getValue().getSipPort());
        assertEquals(88L, captured.getValue().getCreatedOrgId());
        assertEquals(8, captured.getValue().getCatalogGroup());
        verify(registerService).isRegisteredPeer(PLATFORM_ID, "198.51.100.27");
        assertNull(processor.lastAckStatus);
    }

    @Test
    void knownButUnregisteredSuperiorFailsClosedBeforeMessageHandler() throws Exception {
        when(cacheDataHelper.getDeviceInfo(SENDER_ID)).thenReturn(null);
        when(platformService.getByServerGbId(SENDER_ID)).thenReturn(platform());
        when(registerService.isRegisteredPeer(PLATFORM_ID, "198.51.100.27")).thenReturn(false);

        processor.process(requestEvent(SENDER_ID));

        assertEquals(Response.FORBIDDEN, processor.lastAckStatus);
        verifyNoInteractions(messageHandler);
    }

    @Test
    void unknownSenderReturnsNotFoundWithoutCatalogLookup() throws Exception {
        when(cacheDataHelper.getDeviceInfo(SENDER_ID)).thenReturn(null);
        when(platformService.getByServerGbId(SENDER_ID)).thenReturn(null);

        processor.process(requestEvent(SENDER_ID));

        assertEquals(Response.NOT_FOUND, processor.lastAckStatus);
        verify(registerService, never()).isRegisteredPeer(any(), any());
        verifyNoInteractions(messageHandler);
    }

    @Test
    void registeredIdFromForgedOrMissingNetworkPeerFailsBeforeXmlParsing() throws Exception {
        when(cacheDataHelper.getDeviceInfo(SENDER_ID)).thenReturn(null);
        when(platformService.getByServerGbId(SENDER_ID)).thenReturn(platform());
        when(registerService.isRegisteredPeer(PLATFORM_ID, "203.0.113.99")).thenReturn(false);

        processor.process(requestEvent(SENDER_ID, "203.0.113.99"));

        assertEquals(Response.FORBIDDEN, processor.lastAckStatus);
        assertEquals(0, processor.parserCalls);
        verifyNoInteractions(messageHandler);

        processor.lastAckStatus = null;
        processor.process(requestEvent(SENDER_ID, null));

        assertEquals(Response.FORBIDDEN, processor.lastAckStatus);
        assertEquals(0, processor.parserCalls);
        verify(registerService).isRegisteredPeer(PLATFORM_ID, null);
        verifyNoInteractions(messageHandler);
    }

    @Test
    void inboundLoggingContainsOnlyTransactionMetadataAndNeverSerializesSipBodyOrHeaders() throws Exception {
        when(cacheDataHelper.getDeviceInfo(SENDER_ID)).thenReturn(null);
        when(platformService.getByServerGbId(SENDER_ID)).thenReturn(null);
        RequestEvent event = requestEvent(SENDER_ID);
        SIPRequest request = (SIPRequest) event.getRequest();
        lenient().when(request.toString()).thenReturn("Authorization: Digest response=top-secret\r\n"
                + "<Query><Password>camera-secret</Password></Query>");
        Logger logger = (Logger) LoggerFactory.getLogger(MessageRequestProcessor.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);

        try {
            processor.process(event);
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }

        String logs = appender.list.stream()
                .map(ILoggingEvent::getFormattedMessage)
                .reduce("", (left, right) -> left + "\n" + right);
        assertTrue(logs.contains("[SIP IN] method=MESSAGE"));
        assertTrue(logs.contains("from=" + SENDER_ID));
        assertTrue(logs.contains("callId=routing-test@192.0.2.20"));
        assertFalse(logs.contains("top-secret"));
        assertFalse(logs.contains("camera-secret"));
        assertFalse(logs.contains("Authorization:"));
        assertFalse(logs.contains("<Query>"));
    }

    @Test
    void missingOrganizationTenantRouteGetsFinalFailureResponseBeforeAnyBusinessLookup() throws Exception {
        processor.tenantRouteFailure = new BizException(
                "SIP tenant route cache is missing createdOrgId");

        processor.process(requestEvent(SENDER_ID));

        assertEquals(Response.SERVICE_UNAVAILABLE, processor.lastAckStatus);
        verifyNoInteractions(cacheDataHelper, sessionManager, platformService,
                registerService, messageHandler);
    }

    @Test
    void unhandledRootElementLeavesAnAuditTrailInsteadOfDisappearing() throws Exception {
        // 只注册了 Query 处理器，收到 Response 根元素就落在未命中分支。该分支原本
        // 既不记日志也不留痕，于是"设备明明回了消息、平台毫无反应"无从排查。
        processor.rootElement = DocumentHelper.parseText(
                "<Response><CmdType>Catalog</CmdType><SN>1</SN></Response>").getRootElement();
        when(cacheDataHelper.getDeviceInfo(SENDER_ID)).thenReturn(VideoDeviceCacheVO.builder()
                .id(11L)
                .deviceIdentification(SENDER_ID)
                .build());
        Logger logger = (Logger) LoggerFactory.getLogger(MessageRequestProcessor.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);

        try {
            processor.process(requestEvent(SENDER_ID));
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }

        String logs = appender.list.stream()
                .map(ILoggingEvent::getFormattedMessage)
                .reduce("", (left, right) -> left + "\n" + right);
        assertTrue(logs.contains("无对应根元素处理器"),
                "未命中的根元素必须留下日志，否则这条消息在平台侧彻底消失");
        assertTrue(logs.contains("rootElement=Response"), logs);
        assertEquals(Response.UNSUPPORTED_MEDIA_TYPE, processor.lastAckStatus);
        verifyNoInteractions(messageHandler);
    }

    private static VideoPlatform platform() {
        VideoPlatform platform = new VideoPlatform();
        platform.setId(PLATFORM_ID);
        platform.setServerGbId(SENDER_ID);
        platform.setServerGbDomain("3402000000");
        platform.setServerIp("192.0.2.20");
        platform.setServerPort(5060);
        platform.setDeviceGbId("34020000002000000999");
        platform.setTransport("UDP");
        platform.setCatalogGroup(8);
        platform.setGbVersion("2022");
        platform.setSipIp("192.0.2.10");
        platform.setSipPort(5060);
        platform.setCreatedOrgId(88L);
        return platform;
    }

    private static RequestEvent requestEvent(String senderId) throws Exception {
        return requestEvent(senderId, "198.51.100.27");
    }

    private static RequestEvent requestEvent(String senderId, String peerIp) throws Exception {
        SIPRequest request = mock(SIPRequest.class);
        HeaderFactory headers = SipFactory.getInstance().createHeaderFactory();
        AddressFactory addresses = SipFactory.getInstance().createAddressFactory();
        Address fromAddress = addresses.createAddress("sip:" + senderId + "@192.0.2.20:5060");
        FromHeader from = headers.createFromHeader(fromAddress, "from-tag");
        CallIdHeader callId = headers.createCallIdHeader("routing-test@192.0.2.20");
        CSeqHeader cseq = headers.createCSeqHeader(1L, "MESSAGE");
        lenient().when(request.getHeader(FromHeader.NAME)).thenReturn(from);
        lenient().when(request.getCallIdHeader()).thenReturn(callId);
        lenient().when(request.getCSeqHeader()).thenReturn(cseq);
        lenient().when(request.getPeerPacketSourceAddress()).thenReturn(
                peerIp == null ? null : InetAddress.getByName(peerIp));
        RequestEvent event = mock(RequestEvent.class);
        when(event.getRequest()).thenReturn(request);
        return event;
    }

    private static final class TestMessageRequestProcessor extends MessageRequestProcessor {

        private Integer lastAckStatus;
        private int parserCalls;
        private RuntimeException tenantRouteFailure;
        private Element rootElement = query();

        private TestMessageRequestProcessor(SIPProcessorObserver observer,
                                            SipSubscribe subscribe,
                                            SipInviteSessionManager sessionManager,
                                            VideoCacheDataHelper cacheDataHelper) {
            super(observer, subscribe, sessionManager, cacheDataHelper);
        }

        @Override
        public void handlerTenantId(SIPRequest sipRequest) {
            // Tenant routing is covered by SIPRequestProcessorParent tests; this suite isolates sender routing.
            if (tenantRouteFailure != null) {
                throw tenantRouteFailure;
            }
        }

        @Override
        public Element getRootElement(RequestEvent evt) throws DocumentException {
            parserCalls++;
            return rootElement;
        }

        @Override
        public Element getRootElement(RequestEvent evt, VideoDeviceProtocolConfig protocolConfig)
                throws DocumentException {
            parserCalls++;
            return rootElement;
        }

        @Override
        public SIPResponse responseAck(SIPRequest request, int statusCode, String message) {
            lastAckStatus = statusCode;
            return null;
        }

        private static Element query() {
            try {
                return DocumentHelper.parseText(
                        "<Query><CmdType>Catalog</CmdType><SN>7</SN></Query>").getRootElement();
            } catch (DocumentException impossible) {
                throw new IllegalStateException(impossible);
            }
        }
    }
}
