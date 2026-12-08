package com.mqttsnet.thinglinks.video.media.abl;

import com.mqttsnet.thinglinks.video.dto.gb28181.SendRtpInfo;
import com.mqttsnet.thinglinks.video.entity.media.VideoMediaServer;
import com.mqttsnet.thinglinks.video.enumeration.media.MediaServerCapabilityEnum;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

@DisplayName("ABL typed RTP media-node contract")
@ExtendWith(MockitoExtension.class)
class AblMediaNodeRtpServiceTest {

    private AblRestClient restClient;
    private AblMediaNodeServiceImpl service;
    private VideoMediaServer mediaServer;
    private SendRtpInfo rtpInfo;

    @BeforeEach
    void setUp() {
        restClient = mock(AblRestClient.class);
        service = new AblMediaNodeServiceImpl(restClient);
        mediaServer = new VideoMediaServer().setMediaIdentification("abl@tenant-a");
        rtpInfo = new SendRtpInfo();
        rtpInfo.setApp("rtp");
        rtpInfo.setStream("stream-1");
        rtpInfo.setSsrc("0100000001");
    }

    @Test
    @DisplayName("connect, active send, passive send and stop are explicitly unsupported")
    void typedRtpSendingOperations_areUnsupportedWithoutRemoteCalls() {
        assertThrows(UnsupportedOperationException.class,
                () -> service.connectRtpServer(mediaServer, "stream-1", "192.0.2.10", 32000));
        assertThrows(UnsupportedOperationException.class,
                () -> service.startSendRtp(mediaServer, rtpInfo));
        assertThrows(UnsupportedOperationException.class,
                () -> service.startSendRtpPassive(mediaServer, rtpInfo));
        assertThrows(UnsupportedOperationException.class,
                () -> service.stopSendRtp(mediaServer, rtpInfo));
        verifyNoInteractions(restClient);
    }

    @Test
    @DisplayName("unsupported RTP sending operations are absent from capabilities")
    void capabilities_doNotAdvertiseUnsupportedRtpSendingOperations() {
        assertFalse(service.supports(MediaServerCapabilityEnum.CONNECT_RTP_SERVER));
        assertFalse(service.supports(MediaServerCapabilityEnum.RTP_SEND_ACTIVE));
        assertFalse(service.supports(MediaServerCapabilityEnum.RTP_SEND_PASSIVE));
        assertFalse(service.supports(MediaServerCapabilityEnum.STOP_SEND_RTP));
        assertFalse(service.supports(MediaServerCapabilityEnum.RTP_SEND_TALK));
        assertEquals(com.mqttsnet.thinglinks.video.media.common.MediaNodeService.MediaSourceState.UNKNOWN,
                service.inspectMediaSource(mediaServer, "talk", "stream-1"));
        verifyNoInteractions(restClient);
    }
}
