package com.mqttsnet.thinglinks.video.jt1078.service;

import com.mqttsnet.thinglinks.video.jt1078.codec.Jt1078AvCommands;
import com.mqttsnet.thinglinks.video.jt1078.codec.Jt1078AvResource;
import com.mqttsnet.thinglinks.video.jt1078.codec.Jt1078AvResourceCodec;
import com.mqttsnet.thinglinks.video.jt1078.sdk.Jt1078GatewayAdapter;
import com.mqttsnet.thinglinks.video.jt1078.session.Jt1078ResourceListAwaiter;
import com.mqttsnet.thinglinks.video.vo.result.record.DeviceRecordResultVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.concurrent.CompletableFuture;

/**
 * Description:
 * 车载终端的设备侧录像检索：0x9205 查询 → 0x1205 应答。
 *
 * <p>这是请求-应答式的，一次调用就能拿到结果，因此走
 * {@code listDeviceRecords} 那条同步口，而不是国标那种靠信令异步回填的
 * {@code queryRecordInfo}。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-11
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class Jt1078RecordSearchService {

    /** 报文里的时间格式，两位年。 */
    private static final DateTimeFormatter BCD_TIME = DateTimeFormatter.ofPattern("yyMMddHHmmss");

    /** 等应答的上限。车载终端在弱网下回得慢，但再慢也不该把调用方的线程占住太久。 */
    private static final Duration REPLY_TIMEOUT = Duration.ofSeconds(8);

    private final Jt1078GatewayAdapter gatewayAdapter;
    private final Jt1078ResourceListAwaiter resourceListAwaiter;

    /**
     * 列出终端上指定通道、指定区间的录像。
     *
     * @param deviceIdentification  终端手机号
     * @param channelIdentification 通道标识，仅用于回填结果
     * @param channelNo             逻辑通道号，0 表示全部通道
     * @param startTime             起始时间，null 表示不限
     * @param endTime               结束时间，null 表示不限
     * @return 录像时段；终端不在线、超时或没有录像时为空列表
     */
    public List<DeviceRecordResultVO> listRecords(String deviceIdentification,
                                                  String channelIdentification,
                                                  int channelNo,
                                                  LocalDateTime startTime,
                                                  LocalDateTime endTime) {
        // 先登记等待位再下发：顺序反过来的话，终端回得够快就会撞上"应答先到、没人等"，
        // 那份列表会被当成无人认领直接丢掉，调用方只能等到超时。
        // 而流水号要下发之后才知道，所以这里按"发出去立刻登记"处理——
        // 两者之间没有 IO，终端的应答至少要一个网络往返才可能到。
        OptionalInt serial = gatewayAdapter.queryResourceList(
                deviceIdentification, channelNo,
                format(startTime), format(endTime),
                Jt1078AvCommands.DATA_TYPE_AV, STREAM_TYPE_ALL, STORAGE_TYPE_ALL);
        if (serial.isEmpty()) {
            log.info("[JT1078] 查询录像未能下发，终端可能不在线或不在本副本: sim={}", deviceIdentification);
            return List.of();
        }
        int serialNo = serial.getAsInt();
        CompletableFuture<Jt1078AvResourceCodec.ResourceList> future =
                resourceListAwaiter.register(deviceIdentification, serialNo);
        Optional<Jt1078AvResourceCodec.ResourceList> reply =
                resourceListAwaiter.await(deviceIdentification, serialNo, future, REPLY_TIMEOUT);
        if (reply.isEmpty()) {
            return List.of();
        }
        return reply.get().resources().stream()
                .filter(resource -> channelNo == 0 || resource.channelNo() == channelNo)
                .filter(resource -> overlaps(resource, startTime, endTime))
                .sorted(Comparator.comparing(Jt1078AvResource::startTime))
                .map(resource -> toResult(deviceIdentification, channelIdentification, resource))
                .toList();
    }

    /** 码流类型：所有码流。 */
    private static final byte STREAM_TYPE_ALL = 0;

    /** 存储器类型：所有存储器。 */
    private static final byte STORAGE_TYPE_ALL = 0;

    /**
     * 终端自己也会按区间过滤，但平台不能依赖这一点：现网终端对"不限"和边界的处理各不相同，
     * 有的干脆回全量。这里再筛一遍，保证返回的时段确实与用户选的区间有交集。
     */
    private static boolean overlaps(Jt1078AvResource resource,
                                    LocalDateTime startTime, LocalDateTime endTime) {
        if (startTime != null && resource.endTime().isBefore(startTime)) {
            return false;
        }
        return endTime == null || !resource.startTime().isAfter(endTime);
    }

    private static DeviceRecordResultVO toResult(String deviceIdentification,
                                                 String channelIdentification,
                                                 Jt1078AvResource resource) {
        return DeviceRecordResultVO.builder()
                .deviceIdentification(deviceIdentification)
                .channelIdentification(channelIdentification)
                .startTime(resource.startTime())
                .endTime(resource.endTime())
                .name("通道" + resource.channelNo())
                // 1078 的录像没有设备侧标识，回放靠"通道 + 时间区间"定位（0x9201 就是这么下发的）。
                // 这里留空而不是编一个，免得前端拿着它去当定位依据。
                .recordIdentification(null)
                .build();
    }

    private static String format(LocalDateTime time) {
        return time == null ? "" : time.format(BCD_TIME);
    }
}
