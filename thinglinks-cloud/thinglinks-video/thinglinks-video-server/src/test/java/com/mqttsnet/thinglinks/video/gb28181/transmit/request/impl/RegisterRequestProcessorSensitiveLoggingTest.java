package com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.mqttsnet.basic.exception.BizException;
import gov.nist.javax.sip.message.SIPRequest;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;

import javax.sip.RequestEvent;
import javax.sip.SipFactory;
import javax.sip.address.Address;
import javax.sip.address.AddressFactory;
import javax.sip.header.CSeqHeader;
import javax.sip.header.CallIdHeader;
import javax.sip.header.FromHeader;
import javax.sip.header.HeaderFactory;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RegisterRequestProcessorSensitiveLoggingTest {

    private static final String DEVICE_ID = "34020000001320000001";

    @BeforeAll
    static void configureSipFactory() {
        SipFactory.getInstance().setPathName("gov.nist");
    }

    @Test
    void inboundRegisterLogContainsOnlyTransactionMetadata() throws Exception {
        AddressFactory addressFactory = SipFactory.getInstance().createAddressFactory();
        HeaderFactory headerFactory = SipFactory.getInstance().createHeaderFactory();
        Address fromAddress = addressFactory.createAddress(
                "sip:" + DEVICE_ID + "@192.0.2.30:5060");
        FromHeader fromHeader = headerFactory.createFromHeader(fromAddress, "from-tag");

        SIPRequest request = mock(SIPRequest.class);
        CallIdHeader callId = mock(CallIdHeader.class);
        CSeqHeader cseq = mock(CSeqHeader.class);
        when(request.getHeader(FromHeader.NAME)).thenReturn(fromHeader);
        when(request.getCallIdHeader()).thenReturn(callId);
        when(request.getCSeqHeader()).thenReturn(cseq);
        when(callId.getCallId()).thenReturn("register-sensitive-test@192.0.2.30");
        when(cseq.getSeqNumber()).thenReturn(7L);
        lenient().when(request.toString()).thenReturn("Authorization: Digest response=register-top-secret\r\n"
                + "Proxy-Authorization: Digest nonce=register-private-nonce\r\n");

        RequestEvent event = mock(RequestEvent.class);
        when(event.getRequest()).thenReturn(request);

        Logger logger = (Logger) LoggerFactory.getLogger(RegisterRequestProcessor.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            assertThrows(BizException.class,
                    () -> new StopAfterMetadataProcessor().process(event));
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }

        String logs = appender.list.stream()
                .map(ILoggingEvent::getFormattedMessage)
                .reduce("", (left, right) -> left + "\n" + right);
        assertTrue(logs.contains("接收到设备[REGISTER]消息"));
        assertTrue(logs.contains("from=" + DEVICE_ID));
        assertTrue(logs.contains("callId=register-sensitive-test@192.0.2.30"));
        assertTrue(logs.contains("cseq=7"));
        assertFalse(logs.contains("register-top-secret"));
        assertFalse(logs.contains("register-private-nonce"));
        assertFalse(logs.contains("Authorization:"));
        assertFalse(logs.contains("Proxy-Authorization:"));
    }

    /** Stops immediately after the metadata log, before registration dependencies are needed. */
    private static final class StopAfterMetadataProcessor extends RegisterRequestProcessor {
        @Override
        public void handlerTenantId(SIPRequest request) {
            throw new BizException("test stop after metadata log");
        }
    }
}
