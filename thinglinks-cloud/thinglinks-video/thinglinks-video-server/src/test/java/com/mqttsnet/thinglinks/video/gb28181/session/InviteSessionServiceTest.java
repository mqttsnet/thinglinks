package com.mqttsnet.thinglinks.video.gb28181.session;

import com.mqttsnet.thinglinks.video.dto.gb28181.sip.SsrcTransaction;
import com.mqttsnet.thinglinks.video.gb28181.event.publisher.InviteSessionEventPublisher;
import com.mqttsnet.thinglinks.video.gb28181.event.source.InviteSessionClosedEventSource;
import com.mqttsnet.thinglinks.video.gb28181.event.source.InviteSessionCreatedEventSource;
import com.mqttsnet.thinglinks.video.manager.ssrc.SsrcTransactionManager;
import com.mqttsnet.thinglinks.video.service.stream.SsrcPoolService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.InOrder;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InviteSessionServiceTest {

    @Test
    void createdEventFailureRemovesOnlyPartiallyPersistedTransaction() {
        SsrcTransactionManager transactionManager = mock(SsrcTransactionManager.class);
        SsrcPoolService ssrcPoolService = mock(SsrcPoolService.class);
        RtpPortService rtpPortService = mock(RtpPortService.class);
        InviteSessionEventPublisher eventPublisher = mock(InviteSessionEventPublisher.class);
        InviteSessionService service = new InviteSessionService(
                transactionManager, ssrcPoolService, rtpPortService, eventPublisher);
        SsrcTransaction transaction = new SsrcTransaction();
        transaction.setDeviceIdentification("34020000001110000001");
        transaction.setChannelIdentification("34020000001320000002");
        transaction.setCallId("synthetic-call-id");
        transaction.setSsrc("0123400001");
        doThrow(new IllegalStateException("synthetic publisher failure"))
                .when(eventPublisher).publishInviteSessionCreatedEvent(any(InviteSessionCreatedEventSource.class));

        assertThrows(IllegalStateException.class, () -> service.createSession(transaction));

        InOrder order = inOrder(transactionManager, eventPublisher);
        order.verify(transactionManager).put(transaction.getDeviceIdentification(), transaction);
        order.verify(eventPublisher).publishInviteSessionCreatedEvent(any(InviteSessionCreatedEventSource.class));
        order.verify(transactionManager).remove(transaction.getDeviceIdentification(), transaction.getCallId());
        verifyNoInteractions(ssrcPoolService, rtpPortService);
    }

    @Test
    void ssrcReleaseFailureStillReleasesPortRemovesTransactionAndPublishesClose() {
        SsrcTransactionManager transactionManager = mock(SsrcTransactionManager.class);
        SsrcPoolService ssrcPoolService = mock(SsrcPoolService.class);
        RtpPortService rtpPortService = mock(RtpPortService.class);
        InviteSessionEventPublisher eventPublisher = mock(InviteSessionEventPublisher.class);
        InviteSessionService service = new InviteSessionService(
                transactionManager, ssrcPoolService, rtpPortService, eventPublisher);
        SsrcTransaction transaction = transaction();
        when(transactionManager.get(transaction.getDeviceIdentification(), transaction.getCallId()))
                .thenReturn(transaction);
        doThrow(new IllegalStateException("synthetic SSRC release failure"))
                .when(ssrcPoolService).releaseSsrc(transaction.getMediaIdentification(), transaction.getSsrc());

        assertDoesNotThrow(() -> service.closeSession(
                transaction.getDeviceIdentification(), transaction.getCallId(), "synthetic close"));

        verify(rtpPortService).releasePort(transaction.getMediaIdentification(), transaction.getRtpPort());
        verify(transactionManager).remove(transaction.getDeviceIdentification(), transaction.getCallId());
        verify(eventPublisher).publishInviteSessionClosedEvent(any(InviteSessionClosedEventSource.class));
    }

    @Test
    void closeEventFailureDoesNotUndoCleanupOrEscape() {
        SsrcTransactionManager transactionManager = mock(SsrcTransactionManager.class);
        SsrcPoolService ssrcPoolService = mock(SsrcPoolService.class);
        RtpPortService rtpPortService = mock(RtpPortService.class);
        InviteSessionEventPublisher eventPublisher = mock(InviteSessionEventPublisher.class);
        InviteSessionService service = new InviteSessionService(
                transactionManager, ssrcPoolService, rtpPortService, eventPublisher);
        SsrcTransaction transaction = transaction();
        when(transactionManager.get(transaction.getDeviceIdentification(), transaction.getCallId()))
                .thenReturn(transaction);
        doThrow(new IllegalStateException("synthetic close event failure"))
                .when(eventPublisher).publishInviteSessionClosedEvent(any(InviteSessionClosedEventSource.class));

        assertDoesNotThrow(() -> service.closeSession(
                transaction.getDeviceIdentification(), transaction.getCallId(), "synthetic close"));

        verify(ssrcPoolService).releaseSsrc(transaction.getMediaIdentification(), transaction.getSsrc());
        verify(rtpPortService).releasePort(transaction.getMediaIdentification(), transaction.getRtpPort());
        verify(transactionManager).remove(transaction.getDeviceIdentification(), transaction.getCallId());
    }

    @Test
    void updatePersistsExistingSessionWithoutCreateEventOrDeletion() {
        SsrcTransactionManager transactionManager = mock(SsrcTransactionManager.class);
        SsrcPoolService ssrcPoolService = mock(SsrcPoolService.class);
        RtpPortService rtpPortService = mock(RtpPortService.class);
        InviteSessionEventPublisher eventPublisher = mock(InviteSessionEventPublisher.class);
        InviteSessionService service = new InviteSessionService(
                transactionManager, ssrcPoolService, rtpPortService, eventPublisher);
        SsrcTransaction transaction = transaction();

        service.updateSession(transaction);

        verify(transactionManager).put(transaction.getDeviceIdentification(), transaction);
        verify(transactionManager, never()).remove(
                transaction.getDeviceIdentification(), transaction.getCallId());
        verifyNoInteractions(ssrcPoolService, rtpPortService, eventPublisher);
    }

    @Test
    void updateFailureDoesNotDeleteExistingSessionOrPublishCreatedEvent() {
        SsrcTransactionManager transactionManager = mock(SsrcTransactionManager.class);
        SsrcPoolService ssrcPoolService = mock(SsrcPoolService.class);
        RtpPortService rtpPortService = mock(RtpPortService.class);
        InviteSessionEventPublisher eventPublisher = mock(InviteSessionEventPublisher.class);
        InviteSessionService service = new InviteSessionService(
                transactionManager, ssrcPoolService, rtpPortService, eventPublisher);
        SsrcTransaction transaction = transaction();
        doThrow(new IllegalStateException("synthetic update failure"))
                .when(transactionManager).put(transaction.getDeviceIdentification(), transaction);

        assertThrows(IllegalStateException.class, () -> service.updateSession(transaction));

        verify(transactionManager, never()).remove(
                transaction.getDeviceIdentification(), transaction.getCallId());
        verifyNoInteractions(ssrcPoolService, rtpPortService, eventPublisher);
    }

    private SsrcTransaction transaction() {
        SsrcTransaction transaction = new SsrcTransaction();
        transaction.setDeviceIdentification("34020000001110000001");
        transaction.setChannelIdentification("34020000001320000002");
        transaction.setCallId("synthetic-call-id");
        transaction.setMediaIdentification("zlm-synthetic");
        transaction.setSsrc("0123400001");
        transaction.setRtpPort(31000);
        return transaction;
    }
}
