package com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl;

import com.mqttsnet.thinglinks.context.ContextAwareExecutor;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfig;
import com.mqttsnet.thinglinks.video.gb28181.service.cascade.SuperiorPlatformInviteService;
import com.mqttsnet.thinglinks.video.gb28181.transmit.observer.SIPProcessorObserver;
import gov.nist.javax.sip.header.CallID;
import gov.nist.javax.sip.message.SIPRequest;
import gov.nist.javax.sip.message.SIPResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import javax.sip.RequestEvent;
import javax.sip.SipFactory;
import javax.sip.address.Address;
import javax.sip.header.CSeqHeader;
import javax.sip.header.CallIdHeader;
import javax.sip.header.FromHeader;
import javax.sip.message.Request;
import javax.sip.message.Response;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InviteRequestProcessorTest {

    private final ThreadPoolExecutor executor = new ThreadPoolExecutor(
            1, 1, 0L, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>());

    @AfterEach
    void shutdown() {
        executor.shutdownNow();
    }

    @Test
    @SuppressWarnings("unchecked")
    void tryingPrecedesTenantRoutingAndBusinessRunsThroughContextAwareExecutor() throws Exception {
        SIPProcessorObserver observer = mock(SIPProcessorObserver.class);
        SuperiorPlatformInviteService service = mock(SuperiorPlatformInviteService.class);
        ContextAwareExecutor contextExecutor = mock(ContextAwareExecutor.class);
        InviteRequestProcessor processor = spy(new InviteRequestProcessor(
                observer, service, contextExecutor, executor));
        List<String> order = new ArrayList<>();
        doAnswer(invocation -> {
            order.add("response-" + invocation.getArgument(1));
            return mock(SIPResponse.class);
        }).when(processor).responseAck(any(SIPRequest.class), any(Integer.class));
        doAnswer(invocation -> {
            order.add("tenant");
            return TenantSipConfig.builder().sipId("local").build();
        }).when(processor).routeTenant(any(SIPRequest.class));
        when(contextExecutor.executeWithContext(any(Supplier.class), eq(executor)))
                .thenAnswer(invocation -> {
                    order.add("context-executor");
                    Supplier<Void> task = invocation.getArgument(0);
                    task.get();
                    return CompletableFuture.completedFuture(null);
                });
        doAnswer(invocation -> {
            order.add("business");
            return null;
        }).when(service).handleInvite(any(), any(), any(), any());

        processor.process(event(request()));

        assertEquals(List.of("response-100", "tenant", "context-executor", "business"), order);
        verify(contextExecutor).executeWithContext(any(Supplier.class), eq(executor));
        verify(service).handleInvite(any(), any(), any(), isNull());
    }

    @Test
    void tenantRoutingFailureReturns503WithoutSubmittingBusinessWork() throws Exception {
        SIPProcessorObserver observer = mock(SIPProcessorObserver.class);
        SuperiorPlatformInviteService service = mock(SuperiorPlatformInviteService.class);
        ContextAwareExecutor contextExecutor = mock(ContextAwareExecutor.class);
        InviteRequestProcessor processor = spy(new InviteRequestProcessor(
                observer, service, contextExecutor, executor));
        doAnswer(invocation -> mock(SIPResponse.class))
                .when(processor).responseAck(any(SIPRequest.class), eq(Response.TRYING));
        doAnswer(invocation -> mock(SIPResponse.class))
                .when(processor).responseAck(any(SIPRequest.class), eq(Response.SERVICE_UNAVAILABLE), any());
        doThrow(new IllegalStateException("synthetic route failure"))
                .when(processor).routeTenant(any(SIPRequest.class));

        processor.process(event(request()));

        verify(processor).responseAck(any(SIPRequest.class), eq(Response.TRYING));
        verify(processor).responseAck(any(SIPRequest.class), eq(Response.SERVICE_UNAVAILABLE),
                eq("SIP tenant routing unavailable"));
        verify(contextExecutor, never()).executeWithContext(any(Supplier.class), any());
        verify(service, never()).handleInvite(any(), any(), any(), any());
    }

    @Test
    void saturatedAdmissionExecutorReturns503WithoutRunningBusinessOnListenerThread()
            throws Exception {
        SIPProcessorObserver observer = mock(SIPProcessorObserver.class);
        SuperiorPlatformInviteService service = mock(SuperiorPlatformInviteService.class);
        ContextAwareExecutor contextExecutor = mock(ContextAwareExecutor.class);
        InviteRequestProcessor processor = spy(new InviteRequestProcessor(
                observer, service, contextExecutor, executor));
        doAnswer(invocation -> mock(SIPResponse.class))
                .when(processor).responseAck(any(SIPRequest.class), eq(Response.TRYING));
        doAnswer(invocation -> mock(SIPResponse.class))
                .when(processor).responseAck(any(SIPRequest.class),
                        eq(Response.SERVICE_UNAVAILABLE), any());
        doReturn(TenantSipConfig.builder().sipId("local").build())
                .when(processor).routeTenant(any(SIPRequest.class));
        when(contextExecutor.executeWithContext(any(Supplier.class), eq(executor)))
                .thenThrow(new RejectedExecutionException("saturated"));

        processor.process(event(request()));

        verify(processor).responseAck(any(SIPRequest.class), eq(Response.SERVICE_UNAVAILABLE),
                eq("cascade worker unavailable"));
        verify(service, never()).handleInvite(any(), any(), any(), any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void deviceTalkResponderUsesTenantConfigSdpOverloadRatherThanPlatformContact() throws Exception {
        SIPProcessorObserver observer = mock(SIPProcessorObserver.class);
        SuperiorPlatformInviteService service = mock(SuperiorPlatformInviteService.class);
        ContextAwareExecutor contextExecutor = mock(ContextAwareExecutor.class);
        InviteRequestProcessor processor = spy(new InviteRequestProcessor(
                observer, service, contextExecutor, executor));
        TenantSipConfig tenant = TenantSipConfig.builder().sipId("34020000002000000001")
                .host("198.51.100.8").port(5060).build();
        String sdp = "v=0\r\n";
        doAnswer(invocation -> mock(SIPResponse.class))
                .when(processor).responseAck(any(SIPRequest.class), any(Integer.class));
        doReturn(tenant).when(processor).routeTenant(any(SIPRequest.class));
        doReturn(mock(SIPResponse.class)).when(processor).responseSdpAck(
                any(SIPRequest.class), eq(sdp), same(tenant));
        when(contextExecutor.executeWithContext(any(Supplier.class), eq(executor)))
                .thenAnswer(invocation -> {
                    invocation.<Supplier<Void>>getArgument(0).get();
                    return CompletableFuture.completedFuture(null);
                });
        doAnswer(invocation -> {
            SuperiorPlatformInviteService.SipResponder responder = invocation.getArgument(2);
            responder.respondTalkSdp(sdp);
            return null;
        }).when(service).handleInvite(any(), any(), any(), any());

        processor.process(event(request()));

        verify(processor).responseSdpAck(any(SIPRequest.class), eq(sdp), same(tenant));
        verify(processor, never()).responseSdpAck(any(SIPRequest.class), eq(sdp),
                any(com.mqttsnet.thinglinks.video.dto.platform.VideoPlatformInfo.class));
    }

    @Test
    void uniqueRegistrationAllowsSameProcessorClassRefreshButRejectsAnotherHandlerClass() {
        SIPProcessorObserver observer = new SIPProcessorObserver(mock(com.mqttsnet.thinglinks.video.gb28181.event.subscribe.SipSubscribe.class), new com.mqttsnet.thinglinks.video.gb28181.session.SipDialogRegistry());
        String method = "SYNTHETIC-INVITE-" + System.nanoTime();
        com.mqttsnet.thinglinks.video.gb28181.transmit.request.ISIPRequestProcessor first =
                new SyntheticProcessor();
        com.mqttsnet.thinglinks.video.gb28181.transmit.request.ISIPRequestProcessor refreshed =
                new SyntheticProcessor();
        com.mqttsnet.thinglinks.video.gb28181.transmit.request.ISIPRequestProcessor different = event -> { };

        observer.addRequestProcessorUnique(method, first);
        observer.addRequestProcessorUnique(method, refreshed);

        assertThrows(IllegalStateException.class,
                () -> observer.addRequestProcessorUnique(method, different));
    }

    private RequestEvent event(SIPRequest request) {
        RequestEvent event = mock(RequestEvent.class);
        when(event.getRequest()).thenReturn(request);
        return event;
    }

    private SIPRequest request() throws Exception {
        SIPRequest request = mock(SIPRequest.class);
        var addressFactory = SipFactory.getInstance().createAddressFactory();
        var headerFactory = SipFactory.getInstance().createHeaderFactory();
        Address fromAddress = addressFactory.createAddress(
                addressFactory.createSipURI("34020000002000000999", "superior.example"));
        FromHeader from = headerFactory.createFromHeader(fromAddress, "remote-tag");
        CallIdHeader callId = headerFactory.createCallIdHeader("cascade-call-1");
        CSeqHeader cseq = headerFactory.createCSeqHeader(1L, Request.INVITE);
        lenient().when(request.getHeader(FromHeader.NAME)).thenReturn(from);
        when(request.getCallIdHeader()).thenReturn(callId);
        lenient().when(request.getCallId()).thenReturn((CallID) callId);
        lenient().when(request.getCSeqHeader()).thenReturn((gov.nist.javax.sip.header.CSeq) cseq);
        return request;
    }

    private static final class SyntheticProcessor implements
            com.mqttsnet.thinglinks.video.gb28181.transmit.request.ISIPRequestProcessor {
        @Override
        public void process(RequestEvent event) {
        }
    }
}
