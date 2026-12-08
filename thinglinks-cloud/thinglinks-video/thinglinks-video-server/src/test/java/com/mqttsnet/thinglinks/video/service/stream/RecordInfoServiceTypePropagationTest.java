package com.mqttsnet.thinglinks.video.service.stream;

import com.mqttsnet.basic.exception.ArgumentException;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.video.gb28181.cmd.QueryCommander;
import com.mqttsnet.thinglinks.video.gb28181.event.publisher.PlaybackEventPublisher;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolAdapter;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolVersionResolver;
import com.mqttsnet.thinglinks.video.service.device.VideoChannelService;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoChannelResultVO;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RecordInfoServiceTypePropagationTest {

    private static final String DEVICE = "34020000001110000001";
    private static final String CHANNEL = "34020000001320000001";

    @Test
    void forwardsRequestedRecordTypeAndSipDefaultsToTheVersionedCommander() {
        VideoDeviceService deviceService = mock(VideoDeviceService.class);
        VideoChannelService channelService = mock(VideoChannelService.class);
        QueryCommander commander = mock(QueryCommander.class);
        GbProtocolVersionResolver versionResolver = mock(GbProtocolVersionResolver.class);
        GbProtocolAdapter adapter = mock(GbProtocolAdapter.class);
        VideoDeviceResultVO device = new VideoDeviceResultVO()
                .setDeviceIdentification(DEVICE)
                .setOnlineStatus(true)
                .setHost("192.0.2.50")
                .setPort(null)
                .setTransport(" ");
        when(deviceService.getByDeviceIdentification(DEVICE)).thenReturn(device);
        when(channelService.getByChannelIdentification(CHANNEL)).thenReturn(ownedOnlineChannel());
        when(versionResolver.resolveAdapter(device)).thenReturn(adapter);
        RecordInfoService service = new RecordInfoService(
                new PlaybackRequestGuard(deviceService, channelService), commander,
                mock(PlaybackEventPublisher.class), versionResolver);
        LocalDateTime start = LocalDateTime.of(2026, 8, 30, 8, 0);
        LocalDateTime end = start.plusMinutes(10);

        service.queryRecordInfo(DEVICE, CHANNEL, start, end, "alarm");

        verify(commander).recordInfoQueryByType(
                DEVICE, CHANNEL, "192.0.2.50", 5060, "UDP", adapter,
                "2026-08-30T08:00:00", "2026-08-30T08:10:00", "alarm");
    }

    @Test
    void blankRecordTypeUsesAllWithoutDroppingTheFilterArgument() {
        VideoDeviceService deviceService = mock(VideoDeviceService.class);
        VideoChannelService channelService = mock(VideoChannelService.class);
        QueryCommander commander = mock(QueryCommander.class);
        GbProtocolVersionResolver versionResolver = mock(GbProtocolVersionResolver.class);
        GbProtocolAdapter adapter = mock(GbProtocolAdapter.class);
        VideoDeviceResultVO device = new VideoDeviceResultVO()
                .setDeviceIdentification(DEVICE)
                .setOnlineStatus(true)
                .setHost("192.0.2.51")
                .setPort(5070)
                .setTransport("TCP");
        when(deviceService.getByDeviceIdentification(DEVICE)).thenReturn(device);
        when(channelService.getByChannelIdentification(CHANNEL)).thenReturn(ownedOnlineChannel());
        when(versionResolver.resolveAdapter(device)).thenReturn(adapter);
        RecordInfoService service = new RecordInfoService(
                new PlaybackRequestGuard(deviceService, channelService), commander,
                mock(PlaybackEventPublisher.class), versionResolver);
        LocalDateTime start = LocalDateTime.of(2026, 8, 30, 9, 0);
        LocalDateTime end = start.plusMinutes(10);

        service.queryRecordInfo(DEVICE, CHANNEL, start, end, " ");

        verify(commander).recordInfoQueryByType(
                DEVICE, CHANNEL, "192.0.2.51", 5070, "TCP", adapter,
                "2026-08-30T09:00:00", "2026-08-30T09:10:00", "all");
    }

    @Test
    void rejectsUnknownRecordTypeBeforeBuildingManscdpXml() {
        VideoDeviceService deviceService = mock(VideoDeviceService.class);
        VideoChannelService channelService = mock(VideoChannelService.class);
        QueryCommander commander = mock(QueryCommander.class);
        RecordInfoService service = new RecordInfoService(
                new PlaybackRequestGuard(deviceService, channelService), commander,
                mock(PlaybackEventPublisher.class),
                mock(GbProtocolVersionResolver.class));
        LocalDateTime start = LocalDateTime.of(2026, 8, 30, 10, 0);

        assertThrows(BizException.class, () -> service.queryRecordInfo(
                DEVICE, CHANNEL, start, start.plusMinutes(5), "alarm</Type>"));

        verifyNoInteractions(deviceService, channelService, commander);
    }

    @Test
    void missingChannelIsRejectedBeforeRecordQueryCommand() {
        QueryHarness harness = new QueryHarness();
        when(harness.channelService.getByChannelIdentification(CHANNEL)).thenReturn(null);

        assertThrows(BizException.class, harness::query);

        verifyNoInteractions(harness.commander, harness.versionResolver);
    }

    @Test
    void foreignChannelIsRejectedBeforeRecordQueryCommand() {
        QueryHarness harness = new QueryHarness();
        when(harness.channelService.getByChannelIdentification(CHANNEL)).thenReturn(
                ownedOnlineChannel().setDeviceIdentification("34020000001110009999"));

        assertThrows(BizException.class, harness::query);

        verifyNoInteractions(harness.commander, harness.versionResolver);
    }

    @Test
    void offlineChannelIsRejectedBeforeRecordQueryCommand() {
        QueryHarness harness = new QueryHarness();
        when(harness.channelService.getByChannelIdentification(CHANNEL)).thenReturn(
                ownedOnlineChannel().setOnlineStatus(false));

        assertThrows(BizException.class, harness::query);

        verifyNoInteractions(harness.commander, harness.versionResolver);
    }

    @Test
    void nonExactChannelLookupResultIsRejectedBeforeRecordQueryCommand() {
        QueryHarness harness = new QueryHarness();
        when(harness.channelService.getByChannelIdentification(CHANNEL)).thenReturn(
                ownedOnlineChannel().setChannelIdentification("34020000001320009999"));

        assertThrows(BizException.class, harness::query);

        verifyNoInteractions(harness.commander, harness.versionResolver);
    }

    @Test
    void offlineDeviceIsRejectedBeforeRecordQueryCommand() {
        QueryHarness harness = new QueryHarness();
        harness.device.setOnlineStatus(false);

        assertThrows(BizException.class, harness::query);

        verifyNoInteractions(harness.channelService, harness.commander, harness.versionResolver);
    }

    @Test
    void nonExactDeviceLookupResultIsRejectedBeforeRecordQueryCommand() {
        QueryHarness harness = new QueryHarness();
        harness.device.setDeviceIdentification("34020000001110009999");

        assertThrows(BizException.class, harness::query);

        verifyNoInteractions(harness.channelService, harness.commander, harness.versionResolver);
    }

    @Test
    void incompatibleChannelProtocolIsRejectedBeforeRecordQueryCommand() {
        QueryHarness harness = new QueryHarness();
        when(harness.channelService.getByChannelIdentification(CHANNEL)).thenReturn(
                ownedOnlineChannel().setAccessProtocol("JT1078"));

        assertThrows(BizException.class, harness::query);

        verifyNoInteractions(harness.commander, harness.versionResolver);
    }

    @Test
    void equalQueryBoundsAreRejectedBeforeDatabaseOrCommandEffects() {
        QueryHarness harness = new QueryHarness();
        LocalDateTime point = LocalDateTime.of(2026, 8, 30, 8, 0);

        assertThrows(BizException.class, () -> harness.service.queryRecordInfo(
                DEVICE, CHANNEL, point, point, "all"));

        verifyNoInteractions(harness.deviceService, harness.channelService,
                harness.commander, harness.versionResolver);
    }

    @Test
    void reversedQueryBoundsAreRejectedBeforeDatabaseOrCommandEffects() {
        QueryHarness harness = new QueryHarness();
        LocalDateTime start = LocalDateTime.of(2026, 8, 30, 8, 5);

        assertThrows(BizException.class, () -> harness.service.queryRecordInfo(
                DEVICE, CHANNEL, start, start.minusMinutes(5), "all"));

        verifyNoInteractions(harness.deviceService, harness.channelService,
                harness.commander, harness.versionResolver);
    }

    @Test
    void nullQueryBoundsAreRejectedBeforeDatabaseOrCommandEffects() {
        QueryHarness harness = new QueryHarness();

        assertThrows(ArgumentException.class, () -> harness.service.queryRecordInfo(
                DEVICE, CHANNEL, null, harness.start.plusMinutes(5), "all"));
        assertThrows(ArgumentException.class, () -> harness.service.queryRecordInfo(
                DEVICE, CHANNEL, harness.start, null, "all"));

        verifyNoInteractions(harness.deviceService, harness.channelService,
                harness.commander, harness.versionResolver);
    }

    private static VideoChannelResultVO ownedOnlineChannel() {
        return new VideoChannelResultVO()
                .setDeviceIdentification(DEVICE)
                .setChannelIdentification(CHANNEL)
                .setOnlineStatus(true);
    }

    private static final class QueryHarness {
        private final VideoDeviceService deviceService = mock(VideoDeviceService.class);
        private final VideoChannelService channelService = mock(VideoChannelService.class);
        private final QueryCommander commander = mock(QueryCommander.class);
        private final GbProtocolVersionResolver versionResolver = mock(GbProtocolVersionResolver.class);
        private final RecordInfoService service = new RecordInfoService(
                new PlaybackRequestGuard(deviceService, channelService), commander,
                mock(PlaybackEventPublisher.class), versionResolver);
        private final LocalDateTime start = LocalDateTime.of(2026, 8, 30, 8, 0);
        private final VideoDeviceResultVO device;

        private QueryHarness() {
            device = new VideoDeviceResultVO()
                    .setDeviceIdentification(DEVICE)
                    .setOnlineStatus(true)
                    .setHost("192.0.2.50")
                    .setPort(5060)
                    .setTransport("UDP");
            lenient().when(deviceService.getByDeviceIdentification(DEVICE)).thenReturn(device);
            lenient().when(channelService.getByChannelIdentification(CHANNEL)).thenReturn(ownedOnlineChannel());
            lenient().when(versionResolver.resolveAdapter(device)).thenReturn(mock(GbProtocolAdapter.class));
        }

        private void query() {
            service.queryRecordInfo(DEVICE, CHANNEL, start, start.plusMinutes(5), "all");
        }
    }
}
