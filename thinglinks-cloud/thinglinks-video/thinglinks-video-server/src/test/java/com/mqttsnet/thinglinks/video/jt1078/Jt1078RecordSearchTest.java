package com.mqttsnet.thinglinks.video.jt1078;

import com.mqttsnet.thinglinks.video.jt1078.codec.Jt1078AvResource;
import com.mqttsnet.thinglinks.video.jt1078.codec.Jt1078AvResourceCodec;
import com.mqttsnet.thinglinks.video.jt1078.sdk.Jt1078GatewayAdapter;
import com.mqttsnet.thinglinks.video.jt1078.service.Jt1078RecordSearchService;
import com.mqttsnet.thinglinks.video.jt1078.session.Jt1078ResourceListAwaiter;
import com.mqttsnet.thinglinks.video.vo.result.record.DeviceRecordResultVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.util.List;
import java.util.OptionalInt;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyByte;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Description:
 * 设备侧录像检索：0x9205 查询 → 0x1205 应答。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-11
 */
class Jt1078RecordSearchTest {

    private static final String SIM = "13800138000";
    private static final String CHANNEL = "13800138000_1";

    private final Jt1078GatewayAdapter adapter = mock(Jt1078GatewayAdapter.class);
    private final Jt1078ResourceListAwaiter awaiter = new Jt1078ResourceListAwaiter();
    private final Jt1078RecordSearchService service = new Jt1078RecordSearchService(adapter, awaiter);

    @Test
    @DisplayName("查询按报文格式下发通道与区间")
    void sendsTheQueryWithTheRequestedChannelAndWindow() {
        when(adapter.queryResourceList(anyString(), anyInt(), anyString(), anyString(),
                anyByte(), anyByte(), anyByte())).thenReturn(OptionalInt.empty());

        service.listRecords(SIM, CHANNEL, 2,
                LocalDateTime.of(2026, 9, 11, 8, 0, 0),
                LocalDateTime.of(2026, 9, 11, 9, 0, 0));

        ArgumentCaptor<String> start = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> end = ArgumentCaptor.forClass(String.class);
        verify(adapter).queryResourceList(eq(SIM), eq(2), start.capture(), end.capture(),
                anyByte(), anyByte(), anyByte());
        assertEquals("260911080000", start.getValue());
        assertEquals("260911090000", end.getValue());
    }

    @Test
    @DisplayName("不限区间时下发空串，终端据此理解为不过滤")
    void sendsEmptyTimesWhenTheWindowIsOpen() {
        when(adapter.queryResourceList(anyString(), anyInt(), anyString(), anyString(),
                anyByte(), anyByte(), anyByte())).thenReturn(OptionalInt.empty());

        service.listRecords(SIM, CHANNEL, 0, null, null);

        verify(adapter).queryResourceList(eq(SIM), eq(0), eq(""), eq(""),
                anyByte(), anyByte(), anyByte());
    }

    @Test
    @DisplayName("终端不在线时当场返回空，不去等一个不会到的应答")
    void returnsEmptyWithoutWaitingWhenTheCommandCannotBeDelivered() {
        when(adapter.queryResourceList(anyString(), anyInt(), anyString(), anyString(),
                anyByte(), anyByte(), anyByte())).thenReturn(OptionalInt.empty());

        long startedAt = System.nanoTime();
        List<DeviceRecordResultVO> records = service.listRecords(SIM, CHANNEL, 1, null, null);

        assertTrue(records.isEmpty());
        assertTrue(TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - startedAt) < 2,
                "下发失败必须立刻返回，不能占着调用方的线程等超时");
    }

    @Test
    @DisplayName("应答到了就按流水号认领并映射成录像时段")
    void mapsTheReplyIntoDeviceRecords() throws Exception {
        when(adapter.queryResourceList(anyString(), anyInt(), anyString(), anyString(),
                anyByte(), anyByte(), anyByte())).thenReturn(OptionalInt.of(42));

        ExecutorService replier = Executors.newSingleThreadExecutor();
        try {
            CompletableFuture<List<DeviceRecordResultVO>> query =
                    CompletableFuture.supplyAsync(() -> service.listRecords(SIM, CHANNEL, 1, null, null), replier);
            List<DeviceRecordResultVO> records = completeWhenRegistered(query, 42, List.of(
                    resource(1, LocalDateTime.of(2026, 9, 11, 9, 0, 0),
                            LocalDateTime.of(2026, 9, 11, 9, 30, 0)),
                    resource(1, LocalDateTime.of(2026, 9, 11, 8, 0, 0),
                            LocalDateTime.of(2026, 9, 11, 8, 30, 0))));

            assertEquals(2, records.size());
            // 报文里怎么排不保证，平台按开始时间给出去
            assertEquals(LocalDateTime.of(2026, 9, 11, 8, 0, 0), records.get(0).getStartTime());
            assertEquals(SIM, records.get(0).getDeviceIdentification());
            assertEquals(CHANNEL, records.get(0).getChannelIdentification());
            // 1078 的录像没有设备侧标识，回放靠"通道 + 区间"定位，这里不能编一个出来
            assertNull(records.get(0).getRecordIdentification());
        } finally {
            replier.shutdownNow();
        }
    }

    @Test
    @DisplayName("只回本通道的录像：终端对通道过滤的处理各不相同，平台再筛一遍")
    void filtersOutResourcesFromOtherChannels() throws Exception {
        when(adapter.queryResourceList(anyString(), anyInt(), anyString(), anyString(),
                anyByte(), anyByte(), anyByte())).thenReturn(OptionalInt.of(7));

        ExecutorService replier = Executors.newSingleThreadExecutor();
        try {
            CompletableFuture<List<DeviceRecordResultVO>> query =
                    CompletableFuture.supplyAsync(() -> service.listRecords(SIM, CHANNEL, 1, null, null), replier);
            List<DeviceRecordResultVO> records = completeWhenRegistered(query, 7, List.of(
                    resource(1, LocalDateTime.of(2026, 9, 11, 8, 0, 0),
                            LocalDateTime.of(2026, 9, 11, 8, 30, 0)),
                    resource(3, LocalDateTime.of(2026, 9, 11, 8, 0, 0),
                            LocalDateTime.of(2026, 9, 11, 8, 30, 0))));

            assertEquals(1, records.size());
        } finally {
            replier.shutdownNow();
        }
    }

    @Test
    @DisplayName("与查询区间没有交集的录像不返回")
    void filtersOutResourcesOutsideTheRequestedWindow() throws Exception {
        when(adapter.queryResourceList(anyString(), anyInt(), anyString(), anyString(),
                anyByte(), anyByte(), anyByte())).thenReturn(OptionalInt.of(8));

        ExecutorService replier = Executors.newSingleThreadExecutor();
        try {
            CompletableFuture<List<DeviceRecordResultVO>> query = CompletableFuture.supplyAsync(
                    () -> service.listRecords(SIM, CHANNEL, 1,
                            LocalDateTime.of(2026, 9, 11, 9, 0, 0),
                            LocalDateTime.of(2026, 9, 11, 10, 0, 0)),
                    replier);
            List<DeviceRecordResultVO> records = completeWhenRegistered(query, 8, List.of(
                    resource(1, LocalDateTime.of(2026, 9, 11, 7, 0, 0),
                            LocalDateTime.of(2026, 9, 11, 7, 30, 0)),
                    resource(1, LocalDateTime.of(2026, 9, 11, 9, 30, 0),
                            LocalDateTime.of(2026, 9, 11, 9, 45, 0))));

            assertEquals(1, records.size());
            assertEquals(LocalDateTime.of(2026, 9, 11, 9, 30, 0), records.get(0).getStartTime());
        } finally {
            replier.shutdownNow();
        }
    }

    @Test
    @DisplayName("不是在等的那条流水号一律不认，等待位也不能被它占掉")
    void ignoresAReplyThatDoesNotMatchTheOutstandingSerial() {
        CompletableFuture<Jt1078AvResourceCodec.ResourceList> future = awaiter.register(SIM, 5);

        boolean claimed = awaiter.complete(SIM,
                new Jt1078AvResourceCodec.ResourceList(6, 0, List.of()));

        assertTrue(!claimed, "流水号对不上不该认领");
        assertTrue(!future.isDone());
        awaiter.cancel(SIM, 5);
    }

    private List<DeviceRecordResultVO> completeWhenRegistered(
            CompletableFuture<List<DeviceRecordResultVO>> query,
            int serialNo, List<Jt1078AvResource> resources) throws Exception {
        // 等查询线程把等待位登记好再送应答，模拟"指令先出、应答后到"的真实顺序
        for (int i = 0; i < 200 && awaiter.pendingCount() == 0; i++) {
            Thread.sleep(5);
        }
        awaiter.complete(SIM, new Jt1078AvResourceCodec.ResourceList(
                serialNo, resources.size(), resources));
        return query.get(5, TimeUnit.SECONDS);
    }

    private static Jt1078AvResource resource(int channelNo, LocalDateTime start, LocalDateTime end) {
        return new Jt1078AvResource(channelNo, start, end, 0L, 0, 1, 1, 1024);
    }
}
