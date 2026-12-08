package com.mqttsnet.thinglinks.video.service.stream;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.common.constant.BizConstant;
import com.mqttsnet.thinglinks.video.dto.gb28181.record.RecordInfo;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import com.mqttsnet.thinglinks.video.vo.result.record.DeviceRecordResultVO;
import com.mqttsnet.thinglinks.video.gb28181.cmd.QueryCommander;
import com.mqttsnet.thinglinks.video.gb28181.event.publisher.PlaybackEventPublisher;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolVersionResolver;
import lombok.extern.slf4j.Slf4j;
import com.baomidou.dynamic.datasource.annotation.DS;
import com.mqttsnet.thinglinks.common.constant.DsConstant;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Description:
 * 设备端录像查询业务服务。
 * 通过 SIP MESSAGE 向设备发起录像查询，
 * 查询结果通过设备异步回复的 MESSAGE 消息返回。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-03-30
 */
@Slf4j
@Service
@DS(DsConstant.BASE_TENANT)
public class RecordInfoService {

    /** 国标录像查询使用固定秒级时间；整分也要保留秒，不携带纳秒部分。 */
    private static final DateTimeFormatter RECORD_QUERY_TIME_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");
    private static final long RECORD_LIST_TIMEOUT_MS = 15_000L;

    private static final Set<String> SUPPORTED_RECORD_TYPES =
            Set.of("time", "alarm", "manual", BizConstant.ALL);

    private final PlaybackRequestGuard playbackRequestGuard;
    private final QueryCommander queryCommander;
    private final PlaybackEventPublisher playbackEventPublisher;
    private final GbProtocolVersionResolver gbProtocolVersionResolver;
    private final DeviceRecordQueryCollector deviceRecordQueryCollector;

    /** 保留原有构造签名，便于异步发送契约测试继续使用。 */
    public RecordInfoService(PlaybackRequestGuard playbackRequestGuard,
                             QueryCommander queryCommander,
                             PlaybackEventPublisher playbackEventPublisher,
                             GbProtocolVersionResolver gbProtocolVersionResolver) {
        this(playbackRequestGuard, queryCommander, playbackEventPublisher,
                gbProtocolVersionResolver, null);
    }

    @Autowired
    public RecordInfoService(PlaybackRequestGuard playbackRequestGuard,
                             QueryCommander queryCommander,
                             PlaybackEventPublisher playbackEventPublisher,
                             GbProtocolVersionResolver gbProtocolVersionResolver,
                             DeviceRecordQueryCollector deviceRecordQueryCollector) {
        this.playbackRequestGuard = playbackRequestGuard;
        this.queryCommander = queryCommander;
        this.playbackEventPublisher = playbackEventPublisher;
        this.gbProtocolVersionResolver = gbProtocolVersionResolver;
        this.deviceRecordQueryCollector = deviceRecordQueryCollector;
    }

    /**
     * 发起设备端录像查询
     *
     * @param deviceIdentification  设备国标编号
     * @param channelIdentification 通道国标编号
     * @param startTime 查询开始时间
     * @param endTime   查询结束时间
     * @param type      录像类型（time/alarm/manual/all）
     */
    public void queryRecordInfo(String deviceIdentification, String channelIdentification,
                                 LocalDateTime startTime, LocalDateTime endTime,
                                 String type) {
        PlaybackRequestGuard.requireTimeRange(
                deviceIdentification, channelIdentification, startTime, endTime);
        String recordType = normalizeRecordType(type);

        VideoDeviceResultVO device = playbackRequestGuard.requireOnlineOwnedGbChannel(
                deviceIdentification, channelIdentification, "查询录像");

        int port = device.getPort() == null ? 5060 : device.getPort();
        String transport = StrUtil.isBlank(device.getTransport()) ? "UDP" : device.getTransport();
        queryCommander.recordInfoQueryByType(deviceIdentification, channelIdentification,
                device.getHost(), port, transport,
                gbProtocolVersionResolver.resolveAdapter(device),
                startTime.format(RECORD_QUERY_TIME_FORMAT),
                endTime.format(RECORD_QUERY_TIME_FORMAT), recordType);

        log.info("发起录像查询: deviceIdentification={}, channelIdentification={}, time={} ~ {}, type={}",
                deviceIdentification, channelIdentification, startTime, endTime, recordType);
    }

    /**
     * 同步查询设备录像片段。
     *
     * <p>GB28181 的 RecordInfo 通过 MESSAGE 异步返回，且一个 SN 可能对应多个响应包。
     * 发送前登记聚合器，只有收齐 SumNum 后才向上层返回，不能把首包当成完整列表。</p>
     */
    public List<DeviceRecordResultVO> listDeviceRecords(String deviceIdentification,
                                                         String channelIdentification,
                                                         LocalDateTime startTime,
                                                         LocalDateTime endTime) {
        PlaybackRequestGuard.requireTimeRange(
                deviceIdentification, channelIdentification, startTime, endTime);
        if (deviceRecordQueryCollector == null) {
            throw BizException.wrap("国标录像片段聚合器未装配");
        }
        VideoDeviceResultVO device = playbackRequestGuard.requireOnlineOwnedGbChannel(
                deviceIdentification, channelIdentification, "查询录像");
        long tenantId = requireTenantId();
        int port = device.getPort() == null ? 5060 : device.getPort();
        String transport = StrUtil.isBlank(device.getTransport()) ? "UDP" : device.getTransport();
        String sn = queryCommander.nextQuerySn();
        CompletableFuture<RecordInfo> future = deviceRecordQueryCollector.register(
                tenantId, deviceIdentification, channelIdentification, sn, RECORD_LIST_TIMEOUT_MS);
        try {
            queryCommander.recordInfoQueryByType(
                    deviceIdentification, channelIdentification, device.getHost(), port, transport,
                    gbProtocolVersionResolver.resolveAdapter(device), sn,
                    startTime.format(RECORD_QUERY_TIME_FORMAT),
                    endTime.format(RECORD_QUERY_TIME_FORMAT), BizConstant.ALL);
        } catch (RuntimeException sendFailure) {
            deviceRecordQueryCollector.cancel(tenantId, deviceIdentification, sn);
            throw BizException.wrap("发送录像片段查询失败: " + sendFailure.getMessage());
        }

        try {
            RecordInfo result = future.get(RECORD_LIST_TIMEOUT_MS + 1_000L, TimeUnit.MILLISECONDS);
            return toDeviceRecords(result, deviceIdentification, channelIdentification, startTime, endTime);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            deviceRecordQueryCollector.cancel(tenantId, deviceIdentification, sn);
            throw BizException.wrap("等待录像片段查询被中断");
        } catch (TimeoutException | CancellationException timeout) {
            deviceRecordQueryCollector.cancel(tenantId, deviceIdentification, sn);
            throw BizException.wrap("录像片段查询超时");
        } catch (ExecutionException failure) {
            deviceRecordQueryCollector.cancel(tenantId, deviceIdentification, sn);
            Throwable cause = failure.getCause() == null ? failure : failure.getCause();
            throw BizException.wrap("录像片段查询失败: " + cause.getMessage());
        }
    }

    private List<DeviceRecordResultVO> toDeviceRecords(RecordInfo result,
                                                        String deviceIdentification,
                                                        String channelIdentification,
                                                        LocalDateTime startTime,
                                                        LocalDateTime endTime) {
        List<DeviceRecordResultVO> records = new ArrayList<>();
        if (result == null || result.getRecordList() == null) {
            return records;
        }
        result.getRecordList().forEach(item -> {
            LocalDateTime from = LocalDateTime.parse(item.getStartTime(), RECORD_QUERY_TIME_FORMAT);
            LocalDateTime until = LocalDateTime.parse(item.getEndTime(), RECORD_QUERY_TIME_FORMAT);
            if (until.isBefore(startTime) || from.isAfter(endTime)) {
                return;
            }
            records.add(DeviceRecordResultVO.builder()
                    .deviceIdentification(deviceIdentification)
                    .channelIdentification(channelIdentification)
                    .startTime(from.isBefore(startTime) ? startTime : from)
                    .endTime(until.isAfter(endTime) ? endTime : until)
                    .name(item.getName())
                    .recordIdentification(StrUtil.blankToDefault(item.getFilePath(), item.getAddress()))
                    .build());
        });
        records.sort(Comparator.comparing(DeviceRecordResultVO::getStartTime));
        return List.copyOf(records);
    }

    private long requireTenantId() {
        Long tenantId = ContextUtil.getTenantId();
        if (tenantId == null || tenantId <= 0L) {
            throw BizException.wrap("录像片段查询缺少租户上下文");
        }
        return tenantId;
    }

    private String normalizeRecordType(String type) {
        String normalized = StrUtil.isBlank(type)
                ? BizConstant.ALL : type.trim().toLowerCase(Locale.ROOT);
        if (!SUPPORTED_RECORD_TYPES.contains(normalized)) {
            throw BizException.wrap("不支持的录像类型: " + type);
        }
        return normalized;
    }
}
