package com.mqttsnet.thinglinks.ai.tool.iot.metric;

import com.mqttsnet.thinglinks.ai.tool.ToolErrors;
import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.ai.vo.result.MetricStatsResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceDetailsResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceMetricStatsResultVO;
import com.mqttsnet.thinglinks.link.facade.DeviceMcpFacade;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

/**
 * 设备属性区间统计。取数走 {@link DeviceMcpFacade#queryMetricStats}，
 * 底层为 {@code /inner/mcp/device}。
 *
 * <p><b>与 {@code query_timeseries} 的分工</b>：那个回答「怎么变的」，返回一条序列；
 * 这个回答「这段时间整体什么水平」，返回一组数。用户问「这周平均温度多少」时，
 * 模型很容易先查时序、再自己把窗口 avg 平均一下——<b>那个数是错的</b>：
 * 时序库会跳过无数据的窗口，各窗口点数不同，「均值的均值」不等于区间真均值，
 * 而且错得完全看不出来。所以这条路必须由数据库对全部原始点直接算。
 *
 * <p>查统计前先查一次设备详情，理由与 {@code query_timeseries} 相同：下游解析设备走 Redis 缓存，
 * 没有 MyBatis 查询可供 {@code DataScopeHelper} 拼 where 条件，同租户内的组织收窄要靠这一跳兜住。
 *
 * <p>只统计数值属性。字符串/布尔属性上 avg/min/max 没有意义，时序库也直接报错，
 * 这类属性要看变化请改用 {@code query_timeseries}。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MetricStatsTool {

    /** 下游对区间跨度的限制，见 DeviceTimeseriesServiceImpl */
    private static final Duration MAX_WINDOW = Duration.ofDays(31);

    /** 下游对单次属性数量的限制，见 DeviceTimeseriesServiceImpl */
    private static final int MAX_PROPERTIES = 8;

    private final DeviceMcpFacade deviceMcpFacade;

    /**
     * @param deviceIdentification 设备标识
     * @param serviceCode          服务编码，产品只有一个服务时可空
     * @param propertyCodes        属性编码，逗号分隔；可空，为空时下游取该服务的数值属性
     * @param startTime            起始时间 {@code yyyy-MM-dd HH:mm:ss}
     * @param endTime              结束时间 {@code yyyy-MM-dd HH:mm:ss}
     */
    public MetricStatsResultVO queryMetricStats(String deviceIdentification, String serviceCode, String propertyCodes,
                                                String startTime, String endTime) {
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
                "单次最多统计 " + MAX_PROPERTIES + " 个属性，当前 " + properties.size() + " 个，请分次查询");

        R<DeviceMetricStatsResultVO> result = deviceMcpFacade.queryMetricStats(
                deviceIdentification, serviceCode, properties.isEmpty() ? null : properties,
                TimeseriesToolSupport.toEpochNanos(from), TimeseriesToolSupport.toEpochNanos(to));
        if (result.getCode() == R.TIMEOUT_CODE) {
            throw ToolErrors.downstreamUnavailable("设备服务");
        }
        DeviceMetricStatsResultVO stats = result.getData();
        if (stats == null) {
            throw BizException.wrap(StrUtil.isNotBlank(result.getMsg())
                    ? result.getMsg()
                    : "查询设备 " + deviceIdentification + " 的区间统计失败，请稍后重试");
        }

        log.info("[ai-mcp] queryMetricStats tenantId={} deviceIdentification={} serviceCode={} startTime={} endTime={} sampleCount={}",
                tenantId, deviceIdentification, stats.getServiceCode(), startTime, endTime, stats.getSampleCount());

        return MetricStatsResultVO.builder()
                .deviceIdentification(deviceIdentification)
                .deviceName(device.getDeviceName())
                .productIdentification(device.getProductIdentification())
                .serviceCode(stats.getServiceCode())
                .serviceName(stats.getServiceName())
                .startTime(startTime)
                .endTime(endTime)
                .sampleCount(stats.getSampleCount())
                .properties(Optional.ofNullable(stats.getProperties())
                        .orElseGet(Collections::emptyList).stream()
                        .map(MetricStatsTool::toPropertyStats)
                        .toList())
                .build();
    }

    private static MetricStatsResultVO.PropertyStats toPropertyStats(DeviceMetricStatsResultVO.PropertyStats source) {
        return MetricStatsResultVO.PropertyStats.builder()
                .propertyCode(source.getPropertyCode())
                .propertyName(source.getPropertyName())
                .unit(source.getUnit())
                .rangeMin(source.getRangeMin())
                .rangeMax(source.getRangeMax())
                .count(source.getCount())
                .avg(source.getAvg())
                .minValue(source.getMinValue())
                .maxValue(source.getMaxValue())
                .first(source.getFirst())
                .last(source.getLast())
                .build();
    }
}
