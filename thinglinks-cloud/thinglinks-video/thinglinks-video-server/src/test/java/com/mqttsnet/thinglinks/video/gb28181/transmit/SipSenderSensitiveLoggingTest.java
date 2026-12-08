package com.mqttsnet.thinglinks.video.gb28181.transmit;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.mqttsnet.thinglinks.video.config.gb28181.SipConfig;
import com.mqttsnet.thinglinks.video.gb28181.SipLayer;
import com.mqttsnet.thinglinks.video.gb28181.cmd.SipMessageBuilder;
import com.mqttsnet.thinglinks.video.gb28181.event.subscribe.SipSubscribe;
import gov.nist.javax.sip.SipProviderImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;

import javax.sip.ClientTransaction;
import javax.sip.ListeningPoint;
import javax.sip.SipFactory;
import javax.sip.header.AuthorizationHeader;
import javax.sip.header.CallIdHeader;
import javax.sip.header.ProxyAuthorizationHeader;
import javax.sip.header.WWWAuthenticateHeader;
import javax.sip.message.Request;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SipSenderSensitiveLoggingTest {

    private static final String LOCAL_IP = "10.0.0.10";

    private final Logger logger = (Logger) LoggerFactory.getLogger(SIPSender.class);
    private ListAppender<ILoggingEvent> appender;
    private Level previousLevel;

    @BeforeAll
    static void configureSipFactory() {
        SipFactory.getInstance().setPathName("gov.nist");
    }

    @BeforeEach
    void captureLogs() {
        previousLevel = logger.getLevel();
        logger.setLevel(Level.INFO);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void stopCapturingLogs() {
        logger.detachAppender(appender);
        appender.stop();
        logger.setLevel(previousLevel);
    }

    @Test
    void outboundMetadataLogNeverContainsDigestAuthorizationHeaders() throws Exception {
        SipMessageBuilder builder = new SipMessageBuilder(null);
        CallIdHeader callId = SipFactory.getInstance().createHeaderFactory()
                .createCallIdHeader("safe-call-id@127.0.0.1");
        Request request = builder.buildRegisterRequest(
                "34020000002000000001", "192.0.2.10", 5060,
                "34020000002000000002", "3402000000",
                LOCAL_IP, 5060, "UDP", 3600, callId, "safe-from-tag", 2L);

        WWWAuthenticateHeader challenge = SipFactory.getInstance().createHeaderFactory()
                .createWWWAuthenticateHeader("Digest");
        challenge.setRealm("sensitive-realm-9f2a");
        challenge.setNonce("sensitive-nonce-4a1b");
        challenge.setOpaque("sensitive-opaque-7c3d");
        challenge.setAlgorithm("MD5");
        challenge.setQop("auth");
        builder.addAuthorizationHeader(request, "sensitive-user-1e8f",
                "sensitive-password-6d2c", challenge);
        AuthorizationHeader authorization =
                (AuthorizationHeader) request.getHeader(AuthorizationHeader.NAME);

        ProxyAuthorizationHeader proxyAuthorization = SipFactory.getInstance().createHeaderFactory()
                .createProxyAuthorizationHeader("Digest");
        proxyAuthorization.setUsername("proxy-user-3b7e");
        proxyAuthorization.setRealm("proxy-realm-2c6f");
        proxyAuthorization.setNonce("proxy-nonce-8a4d");
        proxyAuthorization.setCNonce("proxy-cnonce-5f1b");
        proxyAuthorization.setResponse("proxy-response-7d9a");
        proxyAuthorization.setOpaque("proxy-opaque-4e2c");
        proxyAuthorization.setAlgorithm("MD5");
        proxyAuthorization.setQop("auth");
        proxyAuthorization.setNonceCount(1);
        proxyAuthorization.setURI(request.getRequestURI());
        request.addHeader(proxyAuthorization);

        List<String> secretHeaderValues = List.of(
                authorization.getUsername(), authorization.getRealm(), authorization.getNonce(),
                authorization.getCNonce(), authorization.getResponse(), authorization.getOpaque(),
                proxyAuthorization.getUsername(), proxyAuthorization.getRealm(), proxyAuthorization.getNonce(),
                proxyAuthorization.getCNonce(), proxyAuthorization.getResponse(), proxyAuthorization.getOpaque());
        String rawRequest = request.toString();
        secretHeaderValues.forEach(value -> assertTrue(rawRequest.contains(value),
                "test fixture must contain the sensitive value in the raw SIP request"));

        SipLayer sipLayer = mock(SipLayer.class);
        SipProviderImpl provider = mock(SipProviderImpl.class);
        ListeningPoint listeningPoint = mock(ListeningPoint.class);
        ClientTransaction transaction = mock(ClientTransaction.class);
        when(sipLayer.getUdpSipProvider(LOCAL_IP)).thenReturn(provider);
        when(provider.getListeningPoint("udp")).thenReturn(listeningPoint);
        when(listeningPoint.getIPAddress()).thenReturn(LOCAL_IP);
        when(provider.getNewClientTransaction(request)).thenReturn(transaction);
        SIPSender sender = new SIPSender(sipLayer, mock(SipSubscribe.class), new SipConfig());

        sender.transmitRequest(LOCAL_IP, request);

        verify(transaction).sendRequest();
        String logs = appender.list.stream()
                .map(ILoggingEvent::getFormattedMessage)
                .reduce("", (left, right) -> left + "\n" + right);
        secretHeaderValues.forEach(value -> assertFalse(logs.contains(value),
                "Digest field leaked to log: " + value));
        assertFalse(logs.contains("Authorization:"));
        assertFalse(logs.contains("Proxy-Authorization:"));
        assertTrue(logs.contains("safe-call-id@127.0.0.1"));
        assertTrue(logs.contains("cseq=2"));
    }
}
