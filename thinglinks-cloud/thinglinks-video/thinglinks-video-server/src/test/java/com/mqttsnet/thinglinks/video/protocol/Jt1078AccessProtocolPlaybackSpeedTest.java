package com.mqttsnet.thinglinks.video.protocol;

import com.mqttsnet.thinglinks.video.jt1078.service.Jt1078RecordSearchService;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.video.jt1078.cmd.Jt1078ControlCommander;
import com.mqttsnet.thinglinks.video.jt1078.cmd.Jt1078PlayCommander;
import com.mqttsnet.thinglinks.video.jt1078.config.Jt1078Config;
import com.mqttsnet.thinglinks.video.jt1078.media.Jt1078StreamPreparer;
import com.mqttsnet.thinglinks.video.manager.stream.StreamInfoManager;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import com.mqttsnet.thinglinks.video.config.gb28181.SipConfig;
import com.mqttsnet.thinglinks.video.jt1078.media.Jt1078MediaServer;
import com.mqttsnet.thinglinks.video.jt1078.server.Jt808SignalServer;

@ExtendWith(MockitoExtension.class)
class Jt1078AccessProtocolPlaybackSpeedTest {

    private static final String DEVICE_ID = "013800138000";
    private static final String CHANNEL_ID = "2";

    @ParameterizedTest
    @ValueSource(doubles = {0.25D, 0.5D, 0.75D, 1.5D, 3D})
    void rejectsFractionalOrUndocumentedSpeedInsteadOfSilentlyRounding(double speed) {
        Jt1078PlayCommander playCommander = mock(Jt1078PlayCommander.class);
        Jt1078ControlCommander controlCommander = mock(Jt1078ControlCommander.class);
        Jt1078AccessProtocol protocol = new Jt1078AccessProtocol(playCommander, controlCommander,
                new Jt1078Config(), new SipConfig(), mock(Jt1078MediaServer.class),
                mock(Jt808SignalServer.class), mock(StreamInfoManager.class),
                mock(StreamReadyAwaiter.class), mock(Jt1078StreamPreparer.class),
                mock(VideoDeviceService.class),
                mock(Jt1078RecordSearchService.class));

        assertThrows(BizException.class,
                () -> protocol.setPlaybackSpeed(DEVICE_ID, CHANNEL_ID, speed));

        verifyNoInteractions(playCommander, controlCommander);
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 4})
    void forwardsExactlyRepresentableDocumentedSpeed(int speed) {
        Jt1078ControlCommander controlCommander = mock(Jt1078ControlCommander.class);
        Jt1078AccessProtocol protocol = new Jt1078AccessProtocol(
                mock(Jt1078PlayCommander.class), controlCommander,
                new Jt1078Config(), new SipConfig(), mock(Jt1078MediaServer.class),
                mock(Jt808SignalServer.class), mock(StreamInfoManager.class),
                mock(StreamReadyAwaiter.class), mock(Jt1078StreamPreparer.class),
                mock(VideoDeviceService.class),
                mock(Jt1078RecordSearchService.class));

        protocol.setPlaybackSpeed(DEVICE_ID, CHANNEL_ID, (double) speed);

        verify(controlCommander).playbackControl(DEVICE_ID, 2, 3, speed);
    }
}
