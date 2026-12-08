package com.mqttsnet.thinglinks.ai.tool.iot.metric;

import com.mqttsnet.thinglinks.ai.tool.ToolErrors;
import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.ai.vo.result.TimeseriesResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceDetailsResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceTimeseriesResultVO;
import com.mqttsnet.thinglinks.link.facade.DeviceMcpFacade;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 设备时序查询。取数走 {@link DeviceMcpFacade#queryTimeseries}，
 * 底层为 {@code /inner/mcp/device}。
 *
 * <p><b>与 {@code get_device_shadow} 的分工</b>：影子回答「现在是多少」，带时间窗时回答
 * 「那一刻是多少」——始终是一个时间点的快照。本工具回答「这段时间怎么变的」，返回的是序列。
 * 用户问「温度这一小时怎么变的」而模型去调影子，会拿一个点的值回答一段过程，答案看着合理但是错的。
 *
 * <p><b>返回的是降采样窗口，不是原始上报点。</b>子表里秒级上报的设备一天有 86400 行，
 * 原样回给模型既装不下也没意义，所以在 TDengine 里按 {@code INTERVAL} 分窗聚合。
 * 窗口大小由 link 按跨度推出、随结果一并返回，<b>不开放给模型指定</b>：
 * 让模型选窗口就会出现「1 天的区间按 1 秒分窗、被点数上限截断后只覆盖了前 100 秒」的结果，
 * 而这种截断看上去是完整的一天，比降采样误导得多。
 *
 * <p>每个窗口同时给出 avg / min / max / last。min 与 max 是刻意保留的——只给 avg 的话，
 * 窗口里的瞬时尖峰会被均值抹平，模型会据此得出「这段时间没有越限」的反向结论，
 * 而「有没有出现过越限值」正是诊断时最常问的那个问题。
 *
 * <p><b>查时序前先查一次设备详情</b>，理由与 {@code get_device_shadow} 相同：
 * 下游解析设备走的是 Redis 缓存（{@code LinkCacheDataHelper}），没有 MyBatis 查询可供
 * {@code DataScopeHelper} 拼 where 条件，组织级数据权限在那条路上不生效；
 * 缓存键含租户，跨租户读不到，但同租户内的组织收窄要靠设备详情这一跳兜住。
 *
 * <p>下游收的是 19 位纳秒时间戳，模型不可能自己吐这个，所以对外用平台统一的
 * {@code yyyy-MM-dd HH:mm:ss}，在这里转。跨度上限同样在这里先拦一道并说清下一步该怎么办，
 * 否则模型拿到的只是一句没有出路的「查询失败」。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TimeseriesTool {

    /** 下游对区间跨度的限制，见 DeviceTimeseriesServiceImpl */
    private static final Duration MAX_WINDOW = Duration.ofDays(31);

    /** 下游对单次属性数量的限制，见 DeviceTimeseriesServiceImpl */
    private static final int MAX_PROPERTIES = 8;

    private final DeviceMcpFacade deviceMcpFacade;

    /**
     * @param deviceIdentification 设备标识
     * @param serviceCode          服务编码，产品只有一个服务时可空
     * @param propertyCodes        属性编码，逗号分隔；可空，为空时下游取该服务的前若干个属性
     * @param startTime            起始时间 {@code yyyy-MM-dd HH:mm:ss}
     * @param endTime              结束时间 {@code yyyy-MM-dd HH:mm:ss}
     * @param maxPoints            期望的最大数据点数，可空
     * @param raw                  为 true 返回原始上报行而非降采样窗口，可空
     */
    public TimeseriesResultVO queryTimeseries(String deviceIdentification, String serviceCode, String propertyCodes,
                                        String startTime, String endTime, Integer maxPoints, Boolean raw) {
        Long tenantId = ContextUtil.getTenantId();
        ArgumentAssert.notNull(tenantId, "无法获取当前租户");
        ArgumentAssert.notEmpty(deviceIdentification, "设备标识不能为空");

        // 先确认设备存在且在当前用户的数据范围内，理由见类注释
        R<DeviceDetailsResultVO> deviceResult = deviceMcpFacade
                .getDevice(deviceIdentification);
        if (deviceResult.getCode() == R.TIMEOUT_CODE) {
            throw ToolErrors.downstreamUnavailable("设备服务");
        }
        DeviceDetailsResultVO device = deviceResult.getData();
        if (device == null) {
            throw BizException.wrap("未找到设备 " + deviceIdentification + "，请确认设备标识是否正确，或该设备不在你的数据范围内");
        }

        LocalDateTime from = TimeseriesToolSupport.parseTime(startTime, "起始时间");
        LocalDateTime to = TimeseriesToolSupport.parseTime(endTime, "结束时间");
        ArgumentAssert.notNull(from, "起始时间不能为空，查当前值请改用 get_device_shadow");
        ArgumentAssert.notNull(to, "结束时间不能为空，查当前值请改用 get_device_shadow");
        ArgumentAssert.isTrue(to.isAfter(from), "结束时间必须晚于起始时间");
        ArgumentAssert.isTrue(Duration.between(from, to).compareTo(MAX_WINDOW) <= 0,
                "时间范围不能超过 31 天。要看更长的跨度，请按 31 天切成多段、逐段查询后自行汇总");

        List<String> properties = TimeseriesToolSupport.splitCodes(propertyCodes);
        ArgumentAssert.isTrue(properties.size() <= MAX_PROPERTIES,
                "单次最多查询 " + MAX_PROPERTIES + " 个属性，当前 " + properties.size() + " 个，请分次查询");

        R<DeviceTimeseriesResultVO> result = deviceMcpFacade.queryTimeseries(
                deviceIdentification, serviceCode, properties.isEmpty() ? null : properties,
                TimeseriesToolSupport.toEpochNanos(from), TimeseriesToolSupport.toEpochNanos(to), maxPoints, raw);
        if (result.getCode() == R.TIMEOUT_CODE) {
            throw ToolErrors.downstreamUnavailable("设备服务");
        }
        DeviceTimeseriesResultVO series = result.getData();
        if (series == null) {
            throw BizException.wrap(StrUtil.isNotBlank(result.getMsg())
                    ? result.getMsg()
                    : "查询设备 " + deviceIdentification + " 的时序数据失败，请稍后重试");
        }

        boolean rawMode = Boolean.TRUE.equals(series.getRaw());
        List<TimeseriesResultVO.Point> points = Optional.ofNullable(series.getPoints())
                .orElseGet(Collections::emptyList).stream()
                .map(TimeseriesTool::toPoint)
                .toList();
        List<Map<String, Object>> records = Optional.ofNullable(series.getRecords())
                .orElseGet(Collections::emptyList);

        log.info("[ai-mcp] queryTimeseries tenantId={} deviceIdentification={} serviceCode={} startTime={} endTime={} raw={} interval={} points={} records={}",
                tenantId, deviceIdentification, series.getServiceCode(), startTime, endTime,
                rawMode, series.getInterval(), points.size(), records.size());

        return TimeseriesResultVO.builder()
                .deviceIdentification(deviceIdentification)
                .deviceName(device.getDeviceName())
                .productIdentification(device.getProductIdentification())
                .serviceCode(series.getServiceCode())
                .serviceName(series.getServiceName())
                .startTime(startTime)
                .endTime(endTime)
                .raw(rawMode)
                .interval(series.getInterval())
                .pointCount(rawMode ? records.size() : points.size())
                .downsampled(series.getDownsampled())
                .truncated(series.getTruncated())
                .propertiesTruncated(series.getPropertiesTruncated())
                .properties(Optional.ofNullable(series.getProperties())
                        .orElseGet(Collections::emptyList).stream()
                        .map(TimeseriesTool::toProperty)
                        .toList())
                .points(rawMode ? List.of() : points)
                .records(rawMode ? records : List.of())
                .build();
    }

    private static TimeseriesResultVO.Property toProperty(DeviceTimeseriesResultVO.Property property) {
        return TimeseriesResultVO.Property.builder()
                .propertyCode(property.getPropertyCode())
                .propertyName(property.getPropertyName())
                .datatype(property.getDatatype())
                .unit(property.getUnit())
                .min(property.getMin())
                .max(property.getMax())
                .numeric(property.getNumeric())
                .build();
    }

    private static TimeseriesResultVO.Point toPoint(DeviceTimeseriesResultVO.Point point) {
        Map<String, TimeseriesResultVO.Metric> metrics = new LinkedHashMap<>();
        Optional.ofNullable(point.getMetrics()).orElseGet(Map::of)
                .forEach((code, metric) -> metrics.put(code, TimeseriesResultVO.Metric.builder()
                        .avg(metric.getAvg())
                        .min(metric.getMin())
                        .max(metric.getMax())
                        .last(metric.getLast())
                        .build()));
        return TimeseriesResultVO.Point.builder()
                .ts(point.getTs())
                .sampleCount(point.getSampleCount())
                .metrics(metrics)
                .build();
    }
}
