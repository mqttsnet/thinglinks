package com.mqttsnet.thinglinks.ai.tool.iot.metric;

import com.mqttsnet.thinglinks.ai.tool.ToolErrors;
import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.ai.vo.result.MetricComparisonResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceComparisonResultVO;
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
 * 多设备同属性横向对比。取数走 {@link DeviceMcpFacade#compareDevices}，
 * 底层为 {@code /inner/mcp/device}。
 *
 * <p>回答「同一批设备里哪台不正常」。逐台调 {@code get_metric_stats} 也能拼出同样的表，
 * 但那是 N 次往返，而且拼的人不会注意到「某台设备根本不在同一张时序表里」——
 * 超级表由「产品 + 绑定版本 + 服务」决定，产品不同或灰度期间绑定版本不同的设备，
 * 数据物理上就不在一起，硬凑出来的对比是错的。
 *
 * <p><b>被排除的设备必须原样带回。</b>少一台设备的横向对比看上去照样成立，
 * 但「谁最高谁最低」的结论可能正好被排除掉的那台推翻。这里不做任何静默过滤：
 * 解析不出的、产品不同的、版本不同的，都进 {@code excluded} 并附原因。
 *
 * <p>下游对设备数有上限（20 台）。这不是性能保护而是可读性约束——
 * 一次对比几百台设备，返回的表模型读不动，也不该由模型来做全网巡检。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DeviceComparisonTool {

    /** 下游对区间跨度的限制，见 DeviceTimeseriesServiceImpl */
    private static final Duration MAX_WINDOW = Duration.ofDays(31);

    /** 下游对单次对比设备数的限制，见 DeviceTimeseriesServiceImpl */
    private static final int MAX_DEVICES = 20;

    private final DeviceMcpFacade deviceMcpFacade;

    /**
     * @param deviceIdentifications 设备标识，逗号分隔，最多 20 台
     * @param serviceCode           服务编码，产品只有一个服务时可空
     * @param propertyCode          被对比的属性编码
     * @param startTime             起始时间 {@code yyyy-MM-dd HH:mm:ss}
     * @param endTime               结束时间 {@code yyyy-MM-dd HH:mm:ss}
     */
    public MetricComparisonResultVO compareDevices(String deviceIdentifications, String serviceCode,
                                                   String propertyCode, String startTime, String endTime) {
        Long tenantId = ContextUtil.getTenantId();
        ArgumentAssert.notNull(tenantId, "无法获取当前租户");
        ArgumentAssert.notEmpty(propertyCode, "被对比的属性编码不能为空");

        List<String> devices = TimeseriesToolSupport.splitCodes(deviceIdentifications);
        ArgumentAssert.isTrue(!devices.isEmpty(), "设备标识不能为空，请给出至少两台要对比的设备，逗号分隔");
        ArgumentAssert.isTrue(devices.size() > 1,
                "横向对比至少需要两台设备。只看一台设备这段时间的水平请用 get_metric_stats");
        ArgumentAssert.isTrue(devices.size() <= MAX_DEVICES,
                "单次最多对比 " + MAX_DEVICES + " 台设备，当前 " + devices.size() + " 台，请分批对比");

        LocalDateTime from = TimeseriesToolSupport.parseTime(startTime, "起始时间");
        LocalDateTime to = TimeseriesToolSupport.parseTime(endTime, "结束时间");
        ArgumentAssert.notNull(from, "起始时间不能为空");
        ArgumentAssert.notNull(to, "结束时间不能为空");
        ArgumentAssert.isTrue(to.isAfter(from), "结束时间必须晚于起始时间");
        ArgumentAssert.isTrue(Duration.between(from, to).compareTo(MAX_WINDOW) <= 0,
                "时间范围不能超过 31 天。要看更长的跨度，请按 31 天切成多段、逐段对比后自行汇总");

        R<DeviceComparisonResultVO> result =
                deviceMcpFacade.compareDevices(devices, serviceCode, propertyCode,
                        TimeseriesToolSupport.toEpochNanos(from), TimeseriesToolSupport.toEpochNanos(to));
        if (result.getCode() == R.TIMEOUT_CODE) {
            throw ToolErrors.downstreamUnavailable("设备服务");
        }
        DeviceComparisonResultVO comparison = result.getData();
        if (comparison == null) {
            throw BizException.wrap(StrUtil.isNotBlank(result.getMsg())
                    ? result.getMsg()
                    : "多设备横向对比失败，请稍后重试");
        }

        List<MetricComparisonResultVO.DeviceStats> stats = Optional.ofNullable(comparison.getDevices())
                .orElseGet(Collections::emptyList).stream()
                .map(DeviceComparisonTool::toDeviceStats)
                .toList();
        List<MetricComparisonResultVO.Excluded> excluded = Optional.ofNullable(comparison.getExcluded())
                .orElseGet(Collections::emptyList).stream()
                .map(item -> MetricComparisonResultVO.Excluded.builder()
                        .deviceIdentification(item.getDeviceIdentification())
                        .reason(item.getReason())
                        .build())
                .toList();

        log.info("[ai-mcp] compareDevices tenantId={} propertyCode={} requested={} compared={} excluded={}",
                tenantId, propertyCode, devices.size(), stats.size(), excluded.size());

        return MetricComparisonResultVO.builder()
                .productIdentification(comparison.getProductIdentification())
                .serviceCode(comparison.getServiceCode())
                .propertyCode(comparison.getPropertyCode())
                .propertyName(comparison.getPropertyName())
                .unit(comparison.getUnit())
                .rangeMin(comparison.getRangeMin())
                .rangeMax(comparison.getRangeMax())
                .startTime(startTime)
                .endTime(endTime)
                .comparedCount(stats.size())
                .devices(stats)
                .excluded(excluded)
                .build();
    }

    private static MetricComparisonResultVO.DeviceStats toDeviceStats(
            DeviceComparisonResultVO.DeviceStats source) {
        return MetricComparisonResultVO.DeviceStats.builder()
                .deviceIdentification(source.getDeviceIdentification())
                .deviceName(source.getDeviceName())
                .count(source.getCount())
                .avg(source.getAvg())
                .minValue(source.getMinValue())
                .maxValue(source.getMaxValue())
                .last(source.getLast())
                .build();
    }
}
