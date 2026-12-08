package com.mqttsnet.thinglinks.video.service.stream;

import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.video.dto.gb28181.record.RecordInfo;
import com.mqttsnet.thinglinks.video.gb28181.cmd.QueryCommander;
import com.mqttsnet.thinglinks.video.gb28181.event.publisher.PlaybackEventPublisher;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolAdapter;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolVersionResolver;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RecordInfoServiceListTest {

    private static final String DEVICE = "34020000001320000001";
    private static final String CHANNEL = "34020000001310000001";

    @AfterEach
    void clearContext() {
        ContextUtil.remove();
    }

    @Test
    void registersBeforeSendingAndConvertsTheCompletedAggregate() {
        ContextUtil.setTenantId(41L);
        PlaybackRequestGuard guard = mock(PlaybackRequestGuard.class);
        QueryCommander commander = mock(QueryCommander.class);
        GbProtocolVersionResolver versions = mock(GbProtocolVersionResolver.class);
        GbProtocolAdapter adapter = mock(GbProtocolAdapter.class);
        DeviceRecordQueryCollector collector = mock(DeviceRecordQueryCollector.class);
        VideoDeviceResultVO device = new VideoDeviceResultVO().setDeviceIdentification(DEVICE)
                .setHost("192.0.2.20").setPort(5060).setTransport("UDP");
        LocalDateTime start = LocalDateTime.of(2026, 8, 30, 0, 0);
        LocalDateTime end = start.plusMinutes(10);
        RecordInfo result = RecordInfo.builder().deviceIdentification(DEVICE)
                .channelIdentification(CHANNEL).sn("701").sumNum(1)
                .recordList(List.of(RecordInfo.RecordItem.builder()
                        .deviceIdentification(CHANNEL).name("record")
                        .filePath("/record/a.ps").startTime("2026-08-30T00:01:00")
                        .endTime("2026-08-30T00:02:00").secrecy(0).type("time").build()))
                .build();
        when(guard.requireOnlineOwnedGbChannel(DEVICE, CHANNEL, "查询录像")).thenReturn(device);
        when(commander.nextQuerySn()).thenReturn("701");
        when(versions.resolveAdapter(device)).thenReturn(adapter);
        when(collector.register(41L, DEVICE, CHANNEL, "701", 15_000L))
                .thenReturn(CompletableFuture.completedFuture(result));

        RecordInfoService service = new RecordInfoService(guard, commander,
                mock(PlaybackEventPublisher.class), versions, collector);

        var records = service.listDeviceRecords(DEVICE, CHANNEL, start, end);

        assertEquals(1, records.size());
        assertEquals(LocalDateTime.of(2026, 8, 30, 0, 1), records.getFirst().getStartTime());
        assertEquals("/record/a.ps", records.getFirst().getRecordIdentification());
        verify(commander).recordInfoQueryByType(DEVICE, CHANNEL, "192.0.2.20", 5060,
                "UDP", adapter, "701", "2026-08-30T00:00:00",
                "2026-08-30T00:10:00", "all");
    }
}
