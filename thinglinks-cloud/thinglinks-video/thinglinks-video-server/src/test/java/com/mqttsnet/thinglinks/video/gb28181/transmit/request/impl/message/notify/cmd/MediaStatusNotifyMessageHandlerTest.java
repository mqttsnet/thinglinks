package com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.notify.cmd;

import com.mqttsnet.thinglinks.video.dto.gb28181.sip.SsrcTransaction;
import com.mqttsnet.thinglinks.video.enumeration.stream.InviteSessionTypeEnum;
import com.mqttsnet.thinglinks.video.gb28181.session.InviteSessionService;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.notify.NotifyMessageHandler;
import com.mqttsnet.thinglinks.video.service.stream.DownloadService;
import com.mqttsnet.thinglinks.video.service.stream.PlaybackService;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import gov.nist.javax.sip.message.SIPRequest;
import gov.nist.javax.sip.message.SIPResponse;
import org.dom4j.DocumentHelper;
import org.dom4j.Element;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import javax.sip.RequestEvent;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MediaStatusNotifyMessageHandlerTest {

    private static final String DEVICE_ID = "34020000001110000001";

    private NotifyMessageHandler rootHandler;
    private InviteSessionService inviteSessionService;
    private PlaybackService playbackService;
    private DownloadService downloadService;
    private TestMediaStatusNotifyMessageHandler handler;

    @BeforeEach
    void setUp() {
        rootHandler = mock(NotifyMessageHandler.class);
        inviteSessionService = mock(InviteSessionService.class);
        playbackService = mock(PlaybackService.class);
        downloadService = mock(DownloadService.class);
        handler = new TestMediaStatusNotifyMessageHandler();
        ReflectionTestUtils.setField(handler, "notifyMessageHandler", rootHandler);
        ReflectionTestUtils.setField(handler, "inviteSessionService", inviteSessionService);
        ReflectionTestUtils.setField(handler, "playbackService", playbackService);
        ReflectionTestUtils.setField(handler, "downloadService", downloadService);
    }

    @Test
    void registersOnlyBelowMediaStatusNotifyRouter() throws Exception {
        handler.afterPropertiesSet();

        verify(rootHandler).addHandler("MediaStatus", handler);
    }

    @Test
    void notifyType121AcknowledgesFirstAndStopsPlaybackAndDownloadSnapshotsOnly() throws Exception {
        when(inviteSessionService.getAllTransactions(DEVICE_ID)).thenAnswer(invocation -> {
            assertTrue(handler.acknowledged, "SIP 200 must be attempted before session lookup");
            return List.of(
                    transaction(InviteSessionTypeEnum.PLAYBACK, "shared-playback", "call-playback-1"),
                    transaction(InviteSessionTypeEnum.DOWNLOAD, "download-1", "call-download-1"),
                    transaction(InviteSessionTypeEnum.PLAY, "live-play", "call-live-play"),
                    transaction(InviteSessionTypeEnum.PLAYBACK, "shared-playback", "call-playback-2"));
        });

        handler.handForDevice(requestEvent(), device(), notify("121"));

        verify(playbackService).stopPlayback(DEVICE_ID, "shared-playback", "call-playback-1");
        verify(playbackService).stopPlayback(DEVICE_ID, "shared-playback", "call-playback-2");
        verify(downloadService).stopDownload(DEVICE_ID, "download-1", "call-download-1");
        verify(playbackService, never()).stopPlayback(DEVICE_ID, "live-play", "call-live-play");
        verify(downloadService, never()).stopDownload(DEVICE_ID, "live-play", "call-live-play");
    }

    @Test
    void non121OnlyAcknowledgesWithoutReadingOrClearingSessions() throws Exception {
        handler.handForDevice(requestEvent(), device(), notify("110"));

        assertTrue(handler.acknowledged);
        verifyNoInteractions(inviteSessionService, playbackService, downloadService);
    }

    @Test
    void emptyAndRepeatedAlreadyClearedNotificationsAreIdempotent() throws Exception {
        when(inviteSessionService.getAllTransactions(DEVICE_ID))
                .thenReturn(List.of(transaction(
                        InviteSessionTypeEnum.PLAYBACK, "playback-1", "call-playback-1")))
                .thenReturn(Collections.emptyList());

        handler.handForDevice(requestEvent(), device(), notify("121"));
        handler.handForDevice(requestEvent(), device(), notify("121"));

        verify(playbackService, times(1))
                .stopPlayback(DEVICE_ID, "playback-1", "call-playback-1");
        verifyNoInteractions(downloadService);
    }

    @Test
    void blankSnapshotCallIdIsIgnoredWithoutFallingBackToChannelStop() throws Exception {
        when(inviteSessionService.getAllTransactions(DEVICE_ID)).thenReturn(List.of(
                transaction(InviteSessionTypeEnum.PLAYBACK, "playback-1", " "),
                transaction(InviteSessionTypeEnum.DOWNLOAD, "download-1", null)));

        handler.handForDevice(requestEvent(), device(), notify("121"));

        verifyNoInteractions(playbackService, downloadService);
    }

    @Test
    void oneTransactionFailureDoesNotBlockRemainingTransactions() throws Exception {
        when(inviteSessionService.getAllTransactions(DEVICE_ID)).thenReturn(List.of(
                transaction(InviteSessionTypeEnum.PLAYBACK, "broken-playback", "call-broken"),
                transaction(InviteSessionTypeEnum.DOWNLOAD, "download-after-failure", "call-download"),
                transaction(InviteSessionTypeEnum.PLAYBACK, "playback-after-failure", "call-playback")));
        doThrow(new IllegalStateException("authorization=Bearer should-not-leak"))
                .when(playbackService).stopPlayback(DEVICE_ID, "broken-playback", "call-broken");

        assertDoesNotThrow(() -> handler.handForDevice(
                requestEvent(), device(), notify("121")));

        verify(downloadService).stopDownload(DEVICE_ID, "download-after-failure", "call-download");
        verify(playbackService).stopPlayback(DEVICE_ID, "playback-after-failure", "call-playback");
    }

    private static SsrcTransaction transaction(InviteSessionTypeEnum type, String channelId, String callId) {
        SsrcTransaction transaction = new SsrcTransaction();
        transaction.setType(type);
        transaction.setChannelIdentification(channelId);
        transaction.setCallId(callId);
        return transaction;
    }

    private static Element notify(String notifyType) throws Exception {
        return DocumentHelper.parseText("""
                <Notify>
                  <CmdType>MediaStatus</CmdType>
                  <SN>1</SN>
                  <DeviceID>%s</DeviceID>
                  <NotifyType>%s</NotifyType>
                </Notify>
                """.formatted(DEVICE_ID, notifyType)).getRootElement();
    }

    private static VideoDeviceResultVO device() {
        return VideoDeviceResultVO.builder().deviceIdentification(DEVICE_ID).build();
    }

    private static RequestEvent requestEvent() {
        RequestEvent event = mock(RequestEvent.class);
        when(event.getRequest()).thenReturn(mock(SIPRequest.class));
        return event;
    }

    private static final class TestMediaStatusNotifyMessageHandler
            extends MediaStatusNotifyMessageHandler {
        private boolean acknowledged;

        @Override
        public SIPResponse responseAck(SIPRequest sipRequest, int statusCode) {
            acknowledged = true;
            return null;
        }
    }
}
