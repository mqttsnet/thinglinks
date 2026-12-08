package com.mqttsnet.thinglinks.video.onvif;

import com.mqttsnet.thinglinks.video.vo.result.record.DeviceRecordResultVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.DateTimeException;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * <p>
 * ONVIF 设备端录像检索（Profile G）。
 * </p>
 *
 * @author mqttsnet
 * @date 2026-09-07
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OnvifRecordingSearchService {

    /**
     * 单次检索最多取多少条，避免长跨度查询把设备和页面都拖垮。
     */
    private static final int MAX_RESULTS = 200;

    private static final DateTimeFormatter UTC_FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'").withZone(ZoneOffset.UTC);

    private final OnvifSoapClient onvifSoapClient;
    private final OnvifEndpointResolver endpointResolver;

    /**
     * 该设备是否报了录像检索服务。
     * Profile G 是 ONVIF 的可选功能，设备没报就别给用户一个点了必然报错的入口。
     *
     * @param deviceIdentification 设备标识
     * @return 支持返回 true
     */
    public boolean isSupported(String deviceIdentification) {
        try {
            String searchXaddr = endpointResolver.resolve(deviceIdentification).searchServiceUrl();
            return searchXaddr != null && !searchXaddr.isBlank();
        } catch (Exception e) {
            log.debug("[ONVIF] 判定录像检索能力失败，按不支持处理: device={}, error={}",
                    deviceIdentification, e.getMessage());
            return false;
        }
    }

    /**
     * 检索设备上落在给定时间窗内的录像时段。
     *
     * @param deviceIdentification  设备标识
     * @param channelIdentification 通道标识
     * @param startTime             起始时间，平台本地时区
     * @param endTime               结束时间，平台本地时区
     * @return 录像时段，按开始时间升序；设备上没有录像时为空列表
     */
    public List<DeviceRecordResultVO> listRecords(String deviceIdentification, String channelIdentification,
                                                  LocalDateTime startTime, LocalDateTime endTime) {
        OnvifEndpointResolver.OnvifEndpoint endpoint = endpointResolver.resolve(deviceIdentification);
        String searchXaddr = endpoint.requireSearchServiceUrl(deviceIdentification);

        List<OnvifSoapClient.OnvifRecording> recordings = onvifSoapClient.findRecordings(
                searchXaddr, endpoint.username(), endpoint.password(),
                toUtc(startTime), toUtc(endTime), MAX_RESULTS);

        List<DeviceRecordResultVO> records = new ArrayList<>();
        for (OnvifSoapClient.OnvifRecording recording : recordings) {
            LocalDateTime from = parseDeviceTime(recording.earliest());
            LocalDateTime until = parseDeviceTime(recording.latest());
            if (from == null || until == null) {
                log.warn("[ONVIF] 录像时间无法解析，已跳过: device={}, earliest={}, latest={}",
                        deviceIdentification, recording.earliest(), recording.latest());
                continue;
            }
            // 设备返回的是整段录像的首尾，可能远超查询窗口，这里裁到窗口内再判定是否有交集
            if (until.isBefore(startTime) || from.isAfter(endTime)) {
                continue;
            }
            records.add(DeviceRecordResultVO.builder()
                    .deviceIdentification(deviceIdentification)
                    .channelIdentification(channelIdentification)
                    .startTime(from.isBefore(startTime) ? startTime : from)
                    .endTime(until.isAfter(endTime) ? endTime : until)
                    .name(recording.content())
                    .recordIdentification(recording.recordingToken())
                    .build());
        }
        records.sort(Comparator.comparing(DeviceRecordResultVO::getStartTime));
        log.info("[ONVIF] 设备端录像检索完成: device={}, channel={}, 命中 {} 段",
                deviceIdentification, channelIdentification, records.size());
        return records;
    }

    /**
     * 平台本地时间转 ONVIF 要求的 UTC 字面量。
     *
     * @param localDateTime 本地时间
     * @return ISO8601 UTC 字符串
     */
    private String toUtc(LocalDateTime localDateTime) {
        return UTC_FORMATTER.format(localDateTime.atZone(ZoneId.systemDefault()));
    }

    /**
     * 解析设备返回的时间。设备普遍返回带 Z 的 UTC，但也有厂商省略时区，
     * 两种都收下，解析不了返回 null 由调用方跳过。
     *
     * @param text 设备返回的时间文本
     * @return 平台本地时间
     */
    private LocalDateTime parseDeviceTime(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String trimmed = text.trim();
        try {
            return java.time.OffsetDateTime.parse(trimmed)
                    .atZoneSameInstant(ZoneId.systemDefault())
                    .toLocalDateTime();
        } catch (DateTimeParseException ignored) {
            // 落到下面按无时区解析
        }
        try {
            return LocalDateTime.parse(trimmed);
        } catch (DateTimeException e) {
            return null;
        }
    }
}
