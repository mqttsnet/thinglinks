package com.mqttsnet.thinglinks.video.gb28181.cmd;

import com.mqttsnet.thinglinks.video.cache.TenantSipConfig;
import com.mqttsnet.thinglinks.video.config.gb28181.SipConfig;
import com.mqttsnet.thinglinks.video.gb28181.SipLayer;
import com.mqttsnet.thinglinks.video.gb28181.TenantSipConfigProvider;
import com.mqttsnet.thinglinks.video.gb28181.event.publisher.SipCommandEventPublisher;
import com.mqttsnet.thinglinks.video.gb28181.event.subscribe.SipSubscribe;
import com.mqttsnet.thinglinks.video.gb28181.session.SipDialogRegistry;
import com.mqttsnet.thinglinks.video.gb28181.transmit.SIPSender;
import gov.nist.javax.sip.ListeningPointImpl;
import gov.nist.javax.sip.SipProviderImpl;
import gov.nist.javax.sip.SipStackImpl;
import gov.nist.javax.sip.message.SIPRequest;
import gov.nist.javax.sip.stack.MessageChannel;
import gov.nist.javax.sip.stack.SIPClientTransactionImpl;
import gov.nist.javax.sip.stack.SIPDialog;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import javax.sip.DialogState;
import javax.sip.SipFactory;
import javax.sip.address.Hop;
import javax.sip.header.CallIdHeader;
import javax.sip.message.Request;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Uses the real SIP dialog and transaction code while replacing network I/O. */
class PlayCommanderByeSequenceTest {

    private static final String DEVICE = "34020000001320000001";
    private static final String CHANNEL = "34020000001310000001";
    private static final String HOST = "192.0.2.10";
    private static final String DEVICE_HOST = "192.0.2.20";

    @Test
    void byeContinuesSequenceAfterPauseResumeSpeedAndSeek() throws Exception {
        Session session = new Session(1L);
        session.commander.playbackPause(DEVICE, CHANNEL, DEVICE_HOST, 5060,
                "UDP", session.callId, "platform-tag", "camera-tag", 2L);
        session.commander.playbackResume(DEVICE, CHANNEL, DEVICE_HOST, 5060,
                "UDP", session.callId, "platform-tag", "camera-tag", 3L);
        session.commander.playbackSpeed(DEVICE, CHANNEL, DEVICE_HOST, 5060,
                "UDP", session.callId, 2D, "platform-tag", "camera-tag", 4L);
        session.commander.playbackSeek(DEVICE, CHANNEL, DEVICE_HOST, 5060,
                "UDP", session.callId, 30L, "platform-tag", "camera-tag", 5L);

        session.stop(6L);

        assertEquals(List.of(2L, 3L, 4L, 5L, 6L), session.sent.stream()
                .map(request -> request.getCSeq().getSeqNumber()).toList());
        SIPRequest bye = session.sent.getLast();
        assertEquals(Request.BYE, bye.getMethod());
        assertEquals(session.callId.getCallId(), bye.getCallId().getCallId());
        assertEquals("platform-tag", bye.getFromTag());
        assertEquals("camera-tag", bye.getToTag());
        assertNull(session.registry.find(session.callId.getCallId()));
    }

    @Test
    void staleStoredSequenceDoesNotLowerTheDialogSequence() throws Exception {
        Session session = new Session(10L);

        session.stop(3L);

        assertEquals(11L, session.sent.getFirst().getCSeq().getSeqNumber());
    }

    private static class Session {
        final List<SIPRequest> sent = new ArrayList<>();
        final SipDialogRegistry registry = new SipDialogRegistry();
        final CallIdHeader callId;
        final PlayCommander commander;

        Session(long localSequence) throws Exception {
            SipFactory factory = SipFactory.getInstance();
            factory.setPathName("gov.nist");
            var headers = factory.createHeaderFactory();
            var addresses = factory.createAddressFactory();
            callId = headers.createCallIdHeader("playback-sequence@" + HOST);

            SipStackImpl stack = mock(SipStackImpl.class);
            SipProviderImpl provider = mock(SipProviderImpl.class);
            ListeningPointImpl listeningPoint = mock(ListeningPointImpl.class);
            when(provider.getSipStack()).thenReturn(stack);
            when(provider.getListeningPoint(anyString())).thenReturn(listeningPoint);
            when(listeningPoint.getIPAddress()).thenReturn(HOST);
            when(listeningPoint.getViaHeader())
                    .thenAnswer(ignored -> headers.createViaHeader(HOST, 5060, "UDP", null));

            // Construct only the dialog state, without starting a SIP stack or timers.
            var constructor = SIPDialog.class.getDeclaredConstructor(SipProviderImpl.class);
            constructor.setAccessible(true);
            SIPDialog dialog = constructor.newInstance(provider);
            ReflectionTestUtils.setField(dialog, "sipStack", stack);
            ReflectionTestUtils.setField(dialog, "dialogState", DialogState._CONFIRMED);
            ReflectionTestUtils.setField(dialog, "localSequenceNumber", localSequence);
            ReflectionTestUtils.setField(dialog, "lastResponseTopMostVia",
                    headers.createViaHeader(HOST, 5060, "UDP", null));
            ReflectionTestUtils.setField(dialog, "remoteTarget",
                    addresses.createAddress("sip:" + CHANNEL + "@" + DEVICE_HOST + ":5060"));
            ReflectionTestUtils.setField(dialog, "remoteParty",
                    addresses.createAddress("sip:" + CHANNEL + "@" + DEVICE_HOST + ":5060"));
            ReflectionTestUtils.setField(dialog, "localParty",
                    addresses.createAddress("sip:34020000002000000001@3402000000"));
            ReflectionTestUtils.setField(dialog, "callIdHeader", callId);
            ReflectionTestUtils.setField(dialog, "myTag", "platform-tag");
            ReflectionTestUtils.setField(dialog, "hisTag", "camera-tag");
            ReflectionTestUtils.setField(dialog, "firstTransactionSeen", true);
            ReflectionTestUtils.setField(dialog, "firstTransactionId", "initial-invite");
            ReflectionTestUtils.setField(dialog, "firstTransactionMethod", Request.INVITE);
            ReflectionTestUtils.setField(dialog, "method", Request.INVITE);
            registry.register(callId.getCallId(), dialog);

            Hop hop = mock(Hop.class);
            when(hop.getTransport()).thenReturn("UDP");
            MessageChannel channel = mock(MessageChannel.class);
            when(stack.createRawMessageChannel(anyString(), anyInt(), same(hop))).thenReturn(channel);
            when(provider.getNewClientTransaction(any(Request.class))).thenAnswer(invocation -> {
                SIPRequest request = invocation.getArgument(0);
                SIPClientTransactionImpl transaction = mock(SIPClientTransactionImpl.class);
                when(transaction.getOriginalRequest()).thenReturn(request);
                when(transaction.getRequest()).thenReturn(request);
                when(transaction.getMethod()).thenReturn(request.getMethod());
                when(transaction.getInternalState()).thenReturn(-1);
                when(transaction.getBranchId()).thenReturn(request.getMethod() + "-branch");
                when(transaction.getNextHop()).thenReturn(hop);
                when(transaction.getMessageChannel()).thenReturn(channel);
                doCallRealMethod().when(transaction).setDialog(dialog, dialog.getDialogId());
                transaction.setDialog(dialog, dialog.getDialogId());
                doCallRealMethod().when(transaction).sendRequest();
                doAnswer(ignored -> {
                    sent.add((SIPRequest) request.clone());
                    return null;
                }).when(transaction).sendMessage(request);
                return transaction;
            });

            SipLayer layer = mock(SipLayer.class);
            when(layer.getUdpSipProvider(HOST)).thenReturn(provider);
            TenantSipConfigProvider configProvider = mock(TenantSipConfigProvider.class);
            when(configProvider.resolve()).thenReturn(TenantSipConfig.builder()
                    .sipId("34020000002000000001").domain("3402000000")
                    .host(HOST).port(5060).build());
            SIPSender sender = new SIPSender(layer, mock(SipSubscribe.class), new SipConfig());
            commander = new PlayCommander(new SipMessageBuilder(layer), mock(SdpBuilder.class), sender,
                    configProvider, mock(SipCommandEventPublisher.class), registry);
        }

        void stop(long sequence) {
            commander.bye(DEVICE, CHANNEL, DEVICE_HOST, 5060, "UDP", callId,
                    "platform-tag", "camera-tag", sequence);
        }
    }
}
