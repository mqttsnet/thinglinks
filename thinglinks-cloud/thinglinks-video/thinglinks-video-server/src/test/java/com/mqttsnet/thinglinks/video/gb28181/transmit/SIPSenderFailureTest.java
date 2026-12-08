package com.mqttsnet.thinglinks.video.gb28181.transmit;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.mqttsnet.thinglinks.video.config.gb28181.SipConfig;
import com.mqttsnet.thinglinks.video.gb28181.SipLayer;
import com.mqttsnet.thinglinks.video.gb28181.event.subscribe.SipSubscribe;
import gov.nist.javax.sip.SipProviderImpl;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;

import javax.sip.ClientTransaction;
import javax.sip.ListeningPoint;
import javax.sip.SipException;
import javax.sip.TransactionUnavailableException;
import javax.sip.header.CSeqHeader;
import javax.sip.header.CallIdHeader;
import javax.sip.header.ViaHeader;
import javax.sip.message.Message;
import javax.sip.message.Request;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SIPSenderFailureTest {

    @Test
    void missingPrimaryProviderIsAnExplicitSendFailure() {
        SipLayer sipLayer = mock(SipLayer.class);
        SIPSender sender = new SIPSender(
                sipLayer, mock(SipSubscribe.class), mock(SipConfig.class));
        Message message = mock(Message.class);
        ViaHeader viaHeader = mock(ViaHeader.class);
        when(message.getHeader(ViaHeader.NAME)).thenReturn(viaHeader);
        when(viaHeader.getTransport()).thenReturn("UDP");
        when(sipLayer.getUdpSipProvider("127.0.0.1")).thenReturn(null);

        assertThrows(SipException.class,
                () -> sender.transmitRequest("127.0.0.1", message));
    }

    @Test
    void sendFailureRedactsCredentialAndRawUriFromLogAndTopLevelMessage() throws Exception {
        String sensitive = "Authorization: Bearer secret-token sip:user:pass@camera.example";
        SipLayer sipLayer = mock(SipLayer.class);
        SipProviderImpl provider = mock(SipProviderImpl.class);
        ListeningPoint listeningPoint = mock(ListeningPoint.class);
        Request request = mock(Request.class);
        stubMetadata(request);
        when(sipLayer.getUdpSipProvider("127.0.0.1")).thenReturn(provider);
        when(provider.getListeningPoint("udp")).thenReturn(listeningPoint);
        when(listeningPoint.getIPAddress()).thenReturn("192.0.2.20");
        when(provider.getNewClientTransaction(request))
                .thenThrow(new TransactionUnavailableException(sensitive));
        SIPSender sender = new SIPSender(
                sipLayer, mock(SipSubscribe.class), mock(SipConfig.class));

        Logger logger = (Logger) LoggerFactory.getLogger(SIPSender.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            SipException failure = assertThrows(SipException.class,
                    () -> sender.transmitRequest("127.0.0.1", request));

            String logs = appender.list.stream()
                    .map(ILoggingEvent::getFormattedMessage)
                    .collect(Collectors.joining("\n"));
            assertFalse(logs.contains("secret-token"));
            assertFalse(logs.contains("sip:user:pass@camera.example"));
            assertFalse(logs.contains("Authorization:"));
            assertFalse(failure.getMessage().contains("secret-token"));
            assertFalse(failure.getMessage().contains("sip:user:pass@camera.example"));
            assertFalse(failure.getMessage().contains("Authorization:"));
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
    }

    @Test
    void sendFailureKeepsTheStackExceptionAsCause() throws Exception {
        // 不做跨网卡回退：Via 在构造报文时已按目标地址写死，换监听点发出去，
        // 设备会把响应回到 Via 里的旧地址。主选失败就原样上抛，真因留在 cause 上，
        // 由调用方连栈打印——真机上的 BYE 失败就是这样才定位到的。
        SipLayer sipLayer = mock(SipLayer.class);
        SipProviderImpl provider = mock(SipProviderImpl.class);
        ListeningPoint listeningPoint = mock(ListeningPoint.class);
        Request request = mock(Request.class);
        stubMetadata(request);
        when(sipLayer.getUdpSipProvider("127.0.0.1")).thenReturn(provider);
        when(provider.getListeningPoint("udp")).thenReturn(listeningPoint);
        when(listeningPoint.getIPAddress()).thenReturn("192.0.2.20");

        // 真机上的 BYE 就是这样失败的：INVITE 已经在栈里建了 dialog，
        // 会话内请求必须经 Dialog.sendRequest 发，自建事务会被拒。
        SipException stackFailure = new SipException(
                "Dialog is present and AutomaticDialogSupport is enabled for the provider");
        ClientTransaction clientTransaction = mock(ClientTransaction.class);
        doThrow(stackFailure).when(clientTransaction).sendRequest();
        when(provider.getNewClientTransaction(request)).thenReturn(clientTransaction);

        SIPSender sender = new SIPSender(
                sipLayer, mock(SipSubscribe.class), mock(SipConfig.class));

        SipException thrown = assertThrows(SipException.class,
                () -> sender.transmitRequest("127.0.0.1", request));

        assertSame(stackFailure, thrown.getCause());
    }

    /**
     * 补齐 doSend 记录事务元数据时读到的头，避免与用例本身的断言混在一起。
     */
    private void stubMetadata(Request request) {
        ViaHeader via = mock(ViaHeader.class);
        CallIdHeader callId = mock(CallIdHeader.class);
        CSeqHeader cseq = mock(CSeqHeader.class);
        when(request.getHeader(ViaHeader.NAME)).thenReturn(via);
        when(request.getHeader(CallIdHeader.NAME)).thenReturn(callId);
        when(request.getHeader(CSeqHeader.NAME)).thenReturn(cseq);
        when(request.getMethod()).thenReturn(Request.INVITE);
        when(via.getTransport()).thenReturn("UDP");
        when(callId.getCallId()).thenReturn("safe-call-id");
        when(cseq.getSeqNumber()).thenReturn(1L);
    }
}
