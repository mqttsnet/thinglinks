package com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.mqttsnet.thinglinks.video.cache.VideoCacheDataHelper;
import com.mqttsnet.thinglinks.video.cache.VideoDeviceCacheVO;
import com.mqttsnet.thinglinks.video.config.UserSetting;
import com.mqttsnet.thinglinks.video.dto.device.config.VideoDeviceProtocolConfig;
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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import org.springframework.test.util.ReflectionTestUtils;

import javax.sip.RequestEvent;
import javax.sip.SipFactory;
import javax.sip.address.Address;
import javax.sip.address.AddressFactory;
import javax.sip.header.CSeqHeader;
import javax.sip.header.CallIdHeader;
import javax.sip.header.ContentLengthHeader;
import javax.sip.header.FromHeader;
import javax.sip.header.HeaderFactory;
import javax.sip.message.Response;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MessageRequestProcessorSizeLimitTest {

    private static final String SENDER_ID = "34020000002000000001";

    private VideoCacheDataHelper cacheDataHelper;
    private SipInviteSessionManager sessionManager;
    private VideoPlatformService platformService;
    private PlatformRegisterService registerService;
    private IMessageHandler messageHandler;
    private TestMessageRequestProcessor processor;
    private int bodyLimit;

    @BeforeAll
    static void configureSipFactory() {
        SipFactory.getInstance().setPathName("gov.nist");
    }

    @BeforeEach
    void setUp() {
        cacheDataHelper = mock(VideoCacheDataHelper.class);
        sessionManager = mock(SipInviteSessionManager.class);
        platformService = mock(VideoPlatformService.class);
        registerService = mock(PlatformRegisterService.class);
        messageHandler = mock(IMessageHandler.class);
        processor = new TestMessageRequestProcessor(
                mock(SIPProcessorObserver.class), mock(SipSubscribe.class), sessionManager, cacheDataHelper);
        UserSetting userSetting = new UserSetting();
        bodyLimit = userSetting.getSipMessageBodyMaxSizeBytes();
        ReflectionTestUtils.setField(processor, "userSetting", userSetting);
        ReflectionTestUtils.setField(processor, "videoPlatformService", platformService);
        ReflectionTestUtils.setField(processor, "platformRegisterService", registerService);
        processor.addHandler("Query", messageHandler);
    }

    @Test
    void declaredBodyOverLimitReturns413BeforeTenantRoutingBusinessLookupAndDomParsing() throws Exception {
        processor.process(requestEvent(bodyLimit + 1, new byte[0]));

        assertRejectedBeforeBusinessWork();
    }

    @Test
    void actualBodyOverLimitReturns413BeforeTenantRoutingBusinessLookupAndDomParsing() throws Exception {
        byte[] body = new byte[bodyLimit + 1];

        processor.process(requestEvent(body.length, body));

        assertRejectedBeforeBusinessWork();
    }

    @Test
    void rejectedBodyIsNeverWrittenToLogs() throws Exception {
        String secretBody = "<Query><Password>camera-secret</Password></Query>";
        Logger logger = (Logger) LoggerFactory.getLogger(MessageRequestProcessor.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);

        try {
            processor.process(requestEvent(null, secretBody.getBytes(StandardCharsets.UTF_8)));
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }

        assertRejectedBeforeBusinessWork();
        String logs = appender.list.stream()
                .map(ILoggingEvent::getFormattedMessage)
                .reduce("", (left, right) -> left + '\n' + right);
        assertFalse(logs.contains("camera-secret"));
        assertFalse(logs.contains("<Query>"));
    }

    @Test
    void missingNegativeAndMismatchedContentLengthFailClosed() throws Exception {
        processor.process(requestEvent(null, new byte[]{1}));
        assertRejectedBeforeBusinessWork();

        processor.resetObservation();
        processor.process(requestEvent(-1, new byte[0]));
        assertRejectedBeforeBusinessWork();

        processor.resetObservation();
        processor.process(requestEvent(1, new byte[0]));
        assertRejectedBeforeBusinessWork();
    }

    @Test
    void bodyExactlyAtConfiguredLimitIsAccepted() throws Exception {
        byte[] body = new byte[bodyLimit];
        when(sessionManager.getSsrcTransactionByCallId(anyString(), anyString())).thenReturn(null);
        when(cacheDataHelper.getDeviceInfo(SENDER_ID)).thenReturn(VideoDeviceCacheVO.builder()
                .id(11L)
                .deviceIdentification(SENDER_ID)
                .build());

        processor.process(requestEvent(body.length, body));

        assertEquals(1, processor.tenantRouteCalls);
        assertEquals(1, processor.parserCalls);
        assertNull(processor.lastAckStatus);
        verify(messageHandler).handForDevice(any(), any(), any());
    }

    @Test
    void emptyBodyStillReachesExisting400Handling() throws Exception {
        when(sessionManager.getSsrcTransactionByCallId(anyString(), anyString())).thenReturn(null);
        when(cacheDataHelper.getDeviceInfo(SENDER_ID)).thenReturn(VideoDeviceCacheVO.builder()
                .id(11L)
                .deviceIdentification(SENDER_ID)
                .build());
        processor.parsedRoot = null;

        processor.process(requestEvent(null, null));

        assertEquals(1, processor.tenantRouteCalls);
        assertEquals(1, processor.parserCalls);
        assertEquals(Response.BAD_REQUEST, processor.lastAckStatus);
    }

    private void assertRejectedBeforeBusinessWork() {
        assertEquals(Response.REQUEST_ENTITY_TOO_LARGE, processor.lastAckStatus);
        assertEquals(0, processor.tenantRouteCalls);
        assertEquals(0, processor.parserCalls);
        verifyNoInteractions(sessionManager, cacheDataHelper, platformService, registerService, messageHandler);
    }

    private static RequestEvent requestEvent(Integer contentLength, byte[] rawContent) throws Exception {
        SIPRequest request = mock(SIPRequest.class);
        when(request.getRawContent()).thenReturn(rawContent);
        if (contentLength != null) {
            ContentLengthHeader contentLengthHeader = mock(ContentLengthHeader.class);
            when(contentLengthHeader.getContentLength()).thenReturn(contentLength);
            when(request.getContentLengthHeader()).thenReturn(contentLengthHeader);
        }

        HeaderFactory headers = SipFactory.getInstance().createHeaderFactory();
        AddressFactory addresses = SipFactory.getInstance().createAddressFactory();
        Address fromAddress = addresses.createAddress("sip:" + SENDER_ID + "@192.0.2.20:5060");
        FromHeader from = headers.createFromHeader(fromAddress, "from-tag");
        CallIdHeader callId = headers.createCallIdHeader("size-test@192.0.2.20");
        CSeqHeader cseq = headers.createCSeqHeader(1L, "MESSAGE");
        lenient().when(request.getHeader(FromHeader.NAME)).thenReturn(from);
        lenient().when(request.getCallIdHeader()).thenReturn(callId);
        lenient().when(request.getCSeqHeader()).thenReturn(cseq);

        RequestEvent event = mock(RequestEvent.class);
        when(event.getRequest()).thenReturn(request);
        return event;
    }

    private static final class TestMessageRequestProcessor extends MessageRequestProcessor {

        private Integer lastAckStatus;
        private int tenantRouteCalls;
        private int parserCalls;
        private Element parsedRoot = query();

        private TestMessageRequestProcessor(SIPProcessorObserver observer,
                                            SipSubscribe subscribe,
                                            SipInviteSessionManager sessionManager,
                                            VideoCacheDataHelper cacheDataHelper) {
            super(observer, subscribe, sessionManager, cacheDataHelper);
        }

        @Override
        public void handlerTenantId(SIPRequest sipRequest) {
            tenantRouteCalls++;
        }

        @Override
        public Element getRootElement(RequestEvent evt) {
            parserCalls++;
            return parsedRoot;
        }

        @Override
        public Element getRootElement(RequestEvent evt, VideoDeviceProtocolConfig protocolConfig) {
            parserCalls++;
            return parsedRoot;
        }

        @Override
        public SIPResponse responseAck(SIPRequest request, int statusCode, String message) {
            lastAckStatus = statusCode;
            return null;
        }

        private void resetObservation() {
            lastAckStatus = null;
            tenantRouteCalls = 0;
            parserCalls = 0;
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
