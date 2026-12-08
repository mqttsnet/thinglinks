package com.mqttsnet.thinglinks.device.service.impl;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.StrUtil;
import com.baomidou.dynamic.datasource.annotation.DS;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.basic.tds.enumeration.TdDataTypeEnum;
import com.mqttsnet.basic.tds.utils.TdsUtils;
import com.mqttsnet.thinglinks.cache.helper.LinkCacheDataHelper;
import com.mqttsnet.thinglinks.cache.vo.device.DeviceCacheVO;
import com.mqttsnet.thinglinks.cache.vo.product.ProductModelCacheVO;
import com.mqttsnet.thinglinks.common.constant.DsConstant;
import com.mqttsnet.thinglinks.device.service.DeviceTimeseriesService;
import com.mqttsnet.thinglinks.device.vo.query.DeviceTimeseriesQuery;
import com.mqttsnet.thinglinks.device.vo.result.DeviceComparisonResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceMetricStatsResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceTimeseriesResultVO;
import com.mqttsnet.thinglinks.product.enumeration.ProductTypeEnum;
import com.mqttsnet.thinglinks.productproperty.vo.param.ProductPropertyParamVO;
import com.mqttsnet.thinglinks.productservice.vo.param.ProductServiceParamVO;
import com.mqttsnet.thinglinks.productversion.util.ProductTdsNamer;
import com.mqttsnet.thinglinks.tds.facade.TdsFacade;
import com.mqttsnet.thinglinks.tds.vo.param.TimeseriesQueryParamVO;
import com.mqttsnet.thinglinks.tds.vo.param.TimeseriesStatsParamVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 设备时序区间查询实现。
 *
 * <p>取数链路与设备影子同源（都读带版本的 TD 子表），差别只在聚合：影子取窗口内最后一条，
 * 这里按 {@code INTERVAL} 分窗返回 avg/min/max/last。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
@DS(DsConstant.BASE_TENANT)
@Slf4j
@RequiredArgsConstructor
@Service
@Transactional(rollbackFor = Exception.class)
public class DeviceTimeseriesServiceImpl implements DeviceTimeseriesService {

    /** 降采样结果里的窗口起点列，各引擎 SQL 统一以此别名对外 */
    private static final String COLUMN_TS = "ts";

    /** 窗口内原始点数列 */
    private static final String COLUMN_SAMPLE_COUNT = "sample_count";

    /** 超级表分组用的伪列。不用 tag：建表时 tag 名被拼成了 device_identificaiton */
    private static final String COLUMN_TBNAME = "tbname";

    /** 单次横向对比的设备数上限 */
    private static final int MAX_COMPARE_DEVICES = 20;

    /** 单次查询的属性数量上限。一个属性最多展开成 4 个聚合值，属性一多返回就没法读 */
    private static final int MAX_PROPERTIES = 8;

    /** 数据点数上限的缺省值与硬上限 */
    private static final int DEFAULT_MAX_POINTS = 100;
    private static final int LIMIT_MAX_POINTS = 500;

    /** 区间跨度上限。超了不放宽，由调用方切段——放宽的代价是一次全表时间扫描 */
    private static final long MAX_SPAN_SECONDS = 31L * 24 * 60 * 60;

    private static final long NANOS_PER_SECOND = 1_000_000_000L;

    /**
     * 时序库的 avg/min/max 只接受数值列，对字符串/布尔/时间列会直接报错。
     * 这几个类型只能取 last
     */
    private static final Set<TdDataTypeEnum> NUMERIC_TYPES = Set.of(
            TdDataTypeEnum.TINYINT, TdDataTypeEnum.SMALLINT, TdDataTypeEnum.INT,
            TdDataTypeEnum.BIGINT, TdDataTypeEnum.FLOAT, TdDataTypeEnum.DOUBLE);

    /**
     * 降采样窗口的候选阶梯（秒）。只用「整齐」的窗口，让返回的时间点落在人能对齐的边界上：
     * 按跨度直接算出 137 秒这种窗口，模型复述给用户时是一串对不上任何东西的时刻
     */
    private static final long[] INTERVAL_LADDER_SECONDS = {
            1, 5, 10, 15, 30, 60, 300, 600, 900, 1800, 3600, 7200, 21600, 43200, 86400, 604800};

    private final LinkCacheDataHelper linkCacheDataHelper;

    private final TdsFacade tdsApi;

    @Override
    public DeviceTimeseriesResultVO queryDeviceTimeseries(DeviceTimeseriesQuery query) {
        String deviceIdentification = query.getDeviceIdentification();
        DeviceCacheVO device = linkCacheDataHelper.getDeviceCacheVO(deviceIdentification)
                .orElseThrow(() -> BizException.wrap("未找到设备 " + deviceIdentification));

        // 版本按设备维度取：灰度期间 device.boundProductVersionNo 可能 ≠ product.activeVersionNo，
        // 用后者会读到一张这台设备根本没往里写过数据的表，返回空序列且看不出原因
        String versionNo = device.getBoundProductVersionNo();
        if (StrUtil.isBlank(versionNo)) {
            throw BizException.wrap("设备 " + deviceIdentification + " 未绑定产品版本，查不到它的历史数据");
        }
        ProductModelCacheVO productModel = linkCacheDataHelper
                .resolveProductModelByVersionNo(device.getProductIdentification(), versionNo)
                .orElseThrow(() -> BizException.wrap("设备 " + deviceIdentification
                        + " 绑定的物模型版本 " + versionNo + " 已不存在，无法解析属性定义"));

        ProductServiceParamVO service = resolveService(productModel, query.getServiceCode());
        List<ProductPropertyParamVO> allProperties = Optional.ofNullable(service.getProperties())
                .orElseGet(Collections::emptyList).stream()
                .filter(Objects::nonNull)
                .filter(property -> StrUtil.isNotBlank(property.getPropertyCode()))
                .toList();
        List<ProductPropertyParamVO> selected = selectProperties(allProperties, query.getPropertyCodes(),
                service.getServiceCode());

        boolean raw = Boolean.TRUE.equals(query.getRaw());
        int maxPoints = normalizeMaxPoints(query.getMaxPoints());
        long spanSeconds = validateWindow(query.getStartTime(), query.getEndTime());
        // raw 模式不分窗，interval 传给下游只是占位；guard 走 checkTimeseriesRaw 不校验它
        String interval = raw ? null : chooseInterval(spanSeconds, maxPoints);

        List<String> numericColumns = selected.stream()
                .filter(DeviceTimeseriesServiceImpl::isNumeric)
                .map(ProductPropertyParamVO::getPropertyCode)
                .toList();
        List<String> textColumns = selected.stream()
                .filter(property -> !isNumeric(property))
                .map(ProductPropertyParamVO::getPropertyCode)
                .toList();

        String stableName = ProductTdsNamer.superTableName(
                ProductTypeEnum.valueOf(productModel.getProductType()).getDesc(),
                productModel.getProductIdentification(),
                versionNo,
                service.getServiceCode());
        String subTableName = TdsUtils.subTableName(stableName, deviceIdentification);

        TimeseriesQueryParamVO tdsQuery = TimeseriesQueryParamVO.builder()
                .tableName(subTableName)
                .startTime(query.getStartTime())
                .endTime(query.getEndTime())
                .interval(interval)
                .numericColumns(numericColumns)
                .textColumns(textColumns)
                .limit(maxPoints)
                .build();

        R<List<Map<String, Object>>> result = raw
                ? tdsApi.queryRawRange(tdsQuery)
                : tdsApi.queryDownsampledRange(tdsQuery);
        if (result != null && result.getCode() == R.TIMEOUT_CODE) {
            throw BizException.wrap("时序数据库暂时不可用，请稍后重试");
        }
        if (result != null && !result.getIsSuccess()) {
            // 时序侧的消息里已写明是哪一步失败、失败在哪张表，再套一层前缀只是把同一件事说两遍，
            // 而这句话是要原样转述给用户的
            throw BizException.wrap(StrUtil.blankToDefault(result.getMsg(), "查询时序数据失败"));
        }
        List<Map<String, Object>> rows = Optional.ofNullable(result)
                .map(R::getData)
                .orElseGet(Collections::emptyList);

        if (raw) {
            // 原始行原样交出去：调用方要的就是每一次真实上报。列已在 SQL 层裁过，
            // 条数由 limit 卡住——取满上限即视为截断，丢的是区间前段
            log.info("[device-timeseries-raw] deviceIdentification={} serviceCode={} versionNo={} table={} rows={}",
                    deviceIdentification, service.getServiceCode(), versionNo, subTableName, rows.size());
            return DeviceTimeseriesResultVO.builder()
                    .deviceIdentification(deviceIdentification)
                    .deviceName(device.getDeviceName())
                    .productIdentification(productModel.getProductIdentification())
                    .serviceCode(service.getServiceCode())
                    .serviceName(service.getServiceName())
                    .versionNo(versionNo)
                    .startTime(toLocalDateTime(query.getStartTime()))
                    .endTime(toLocalDateTime(query.getEndTime()))
                    .raw(true)
                    .downsampled(false)
                    .pointCount(rows.size())
                    .truncated(rows.size() >= maxPoints)
                    .propertiesTruncated(selected.size() < allProperties.size()
                            && CollUtil.isEmpty(query.getPropertyCodes()))
                    .properties(selected.stream().map(DeviceTimeseriesServiceImpl::toProperty).toList())
                    .records(rows)
                    .build();
        }

        List<DeviceTimeseriesResultVO.Point> points = rows.stream()
                .map(row -> toPoint(row, selected))
                .filter(Objects::nonNull)
                .toList();

        log.info("[device-timeseries] deviceIdentification={} serviceCode={} versionNo={} table={} interval={} points={}",
                deviceIdentification, service.getServiceCode(), versionNo, subTableName, interval, points.size());

        return DeviceTimeseriesResultVO.builder()
                .deviceIdentification(deviceIdentification)
                .deviceName(device.getDeviceName())
                .productIdentification(productModel.getProductIdentification())
                .serviceCode(service.getServiceCode())
                .serviceName(service.getServiceName())
                .versionNo(versionNo)
                .startTime(toLocalDateTime(query.getStartTime()))
                .endTime(toLocalDateTime(query.getEndTime()))
                .interval(interval)
                .pointCount(points.size())
                .downsampled(points.stream()
                        .anyMatch(point -> point.getSampleCount() != null && point.getSampleCount() > 1))
                // 取满上限即认为被截断：TD 的 LIMIT 是在窗口序列上截的，区间尾部就没覆盖到
                .truncated(points.size() >= maxPoints)
                .propertiesTruncated(selected.size() < allProperties.size()
                        && CollUtil.isEmpty(query.getPropertyCodes()))
                .properties(selected.stream().map(DeviceTimeseriesServiceImpl::toProperty).toList())
                .raw(false)
                .points(points)
                .build();
    }

    /**
     * 找服务。找不到时把该版本下可用的服务一并报出去——调用方（多为模型）
     * 拿到「没有这个服务」而不知道有哪些服务，只能靠猜第二次。
     *
     * <p><b>编码要配上名称。</b>只报 {@code serviceCode} 时，模型没法把
     * {@code default_battery_monitoring} 这种编码转述给用户，只能自己挑一个——挑错了
     * 查出来的是另一个服务的数据，而结果看上去完全正常。带上 {@code serviceName}
     * 才能让模型把选择权交回用户。
     */
    private ProductServiceParamVO resolveService(ProductModelCacheVO productModel, String serviceCode) {
        List<ProductServiceParamVO> services = Optional.ofNullable(productModel.getServices())
                .orElseGet(Collections::emptyList).stream()
                .filter(Objects::nonNull)
                .toList();
        if (services.isEmpty()) {
            throw BizException.wrap("产品 " + productModel.getProductIdentification() + " 的物模型没有定义任何服务");
        }
        if (StrUtil.isBlank(serviceCode)) {
            // 只有一个服务时不必强求指定，这是绝大多数产品的形态
            if (services.size() == 1) {
                return services.get(0);
            }
            throw BizException.wrap("该产品有 " + services.size()
                    + " 个服务，无法替用户判断要查哪一个。请把下列服务列给用户、问清楚要看哪个，"
                    + "再带上对应的 serviceCode 重新查询。可选服务: " + describeServices(services));
        }
        return services.stream()
                .filter(service -> Objects.equals(service.getServiceCode(), serviceCode))
                .findFirst()
                .orElseThrow(() -> BizException.wrap("物模型中没有服务 " + serviceCode
                        + "。可选服务: " + describeServices(services)
                        + "。若无法确定用户要看哪一个，请先向用户确认再查询"));
    }

    private static String describeServices(List<ProductServiceParamVO> services) {
        return services.stream()
                .filter(service -> StrUtil.isNotBlank(service.getServiceCode()))
                .map(service -> describe(service.getServiceCode(), service.getServiceName()))
                .collect(Collectors.joining(", "));
    }

    /** 名称缺失的物模型不少见，缺了就只报编码，不要输出 {@code code()} 这种空括号 */
    private static String describe(String code, String name) {
        return StrUtil.isBlank(name) || StrUtil.equals(code, name) ? code : code + "(" + name + ")";
    }

    /**
     * 挑要查的属性。指定了编码就按编码挑，并对写错的编码直接报错——静默忽略的话，
     * 调用方会把「这个属性拼错了」读成「这个属性没有数据」
     */
    private List<ProductPropertyParamVO> selectProperties(List<ProductPropertyParamVO> allProperties,
                                                          List<String> propertyCodes,
                                                          String serviceCode) {
        if (allProperties.isEmpty()) {
            throw BizException.wrap("服务 " + serviceCode + " 下没有定义任何属性");
        }
        if (CollUtil.isEmpty(propertyCodes)) {
            return allProperties.stream().limit(MAX_PROPERTIES).toList();
        }
        Map<String, ProductPropertyParamVO> byCode = allProperties.stream()
                .collect(Collectors.toMap(ProductPropertyParamVO::getPropertyCode, property -> property,
                        (first, second) -> first, LinkedHashMap::new));
        List<String> unknown = propertyCodes.stream()
                .filter(StrUtil::isNotBlank)
                .map(String::trim)
                .filter(code -> !byCode.containsKey(code))
                .toList();
        if (!unknown.isEmpty()) {
            throw BizException.wrap("服务 " + serviceCode + " 下没有属性 " + String.join(", ", unknown)
                    + "。可选属性: " + byCode.values().stream()
                    .map(property -> describe(property.getPropertyCode(), property.getPropertyName()))
                    .collect(Collectors.joining(", "))
                    + "。若无法确定用户指的是哪一个，请先向用户确认再查询");
        }
        List<ProductPropertyParamVO> selected = propertyCodes.stream()
                .filter(StrUtil::isNotBlank)
                .map(String::trim)
                .distinct()
                .map(byCode::get)
                .toList();
        if (selected.size() > MAX_PROPERTIES) {
            throw BizException.wrap("单次最多查询 " + MAX_PROPERTIES + " 个属性，当前 " + selected.size()
                    + " 个，请分次查询");
        }
        return selected;
    }

    private static int normalizeMaxPoints(Integer maxPoints) {
        if (maxPoints == null || maxPoints <= 0) {
            return DEFAULT_MAX_POINTS;
        }
        return Math.min(maxPoints, LIMIT_MAX_POINTS);
    }

    /**
     * 校验时间窗并返回跨度秒数。
     */
    private static long validateWindow(Long startTime, Long endTime) {
        if (startTime == null || endTime == null) {
            throw BizException.wrap("起始时间与结束时间必须同时提供");
        }
        if (endTime <= startTime) {
            throw BizException.wrap("结束时间必须晚于起始时间");
        }
        long spanSeconds = (endTime - startTime) / NANOS_PER_SECOND;
        if (spanSeconds > MAX_SPAN_SECONDS) {
            throw BizException.wrap("时间范围不能超过 31 天。要看更长的跨度，请按 31 天切成多段、逐段查询后自行汇总");
        }
        return Math.max(spanSeconds, 1);
    }

    /**
     * 从阶梯里挑最细的、且能让整个区间落在点数上限内的窗口。
     * 挑不到（跨度大到连最粗的窗口都装不下）时用最粗的那档，由 truncated 如实标出。
     */
    private static String chooseInterval(long spanSeconds, int maxPoints) {
        for (long candidate : INTERVAL_LADDER_SECONDS) {
            // +1 是给窗口对齐留的余量：区间两端多半落在窗口内部，首尾各会多出一个不完整窗口
            if (spanSeconds / candidate + 1 <= maxPoints) {
                return formatInterval(candidate);
            }
        }
        return formatInterval(INTERVAL_LADDER_SECONDS[INTERVAL_LADDER_SECONDS.length - 1]);
    }

    /**
     * 秒数转窗口字面量。单位只用 s/m/h/d/w，与 TdsSqlGuard 的白名单一致；
     * 各引擎由 TDS 自行翻成本方言
     */
    private static String formatInterval(long seconds) {
        if (seconds % 604800 == 0) {
            return (seconds / 604800) + "w";
        }
        if (seconds % 86400 == 0) {
            return (seconds / 86400) + "d";
        }
        if (seconds % 3600 == 0) {
            return (seconds / 3600) + "h";
        }
        if (seconds % 60 == 0) {
            return (seconds / 60) + "m";
        }
        return seconds + "s";
    }

    private static boolean isNumeric(ProductPropertyParamVO property) {
        return NUMERIC_TYPES.contains(TdDataTypeEnum.valueOfByDataType(property.getDatatype()));
    }

    private static DeviceTimeseriesResultVO.Property toProperty(ProductPropertyParamVO property) {
        return DeviceTimeseriesResultVO.Property.builder()
                .propertyCode(property.getPropertyCode())
                .propertyName(property.getPropertyName())
                .datatype(property.getDatatype())
                .unit(property.getUnit())
                .min(property.getMin())
                .max(property.getMax())
                .numeric(isNumeric(property))
                .build();
    }

    /**
     * 把一行窗口聚合结果转成数据点。
     *
     * <p>列名按小写比对：TDengine 对未加引号的标识符不区分大小写，回来的键与物模型里写的
     * propertyCode 大小写不保证一致，直接用原名取会取到 null 而看不出任何异常。
     */
    private static DeviceTimeseriesResultVO.Point toPoint(Map<String, Object> row,
                                                           List<ProductPropertyParamVO> properties) {
        if (CollUtil.isEmpty(row)) {
            return null;
        }
        Map<String, Object> lowerCased = new LinkedHashMap<>();
        row.forEach((key, value) -> {
            if (key != null) {
                lowerCased.put(key.toLowerCase(Locale.ROOT), value);
            }
        });

        Map<String, DeviceTimeseriesResultVO.Metric> metrics = new LinkedHashMap<>();
        for (ProductPropertyParamVO property : properties) {
            String code = property.getPropertyCode().toLowerCase(Locale.ROOT);
            boolean numeric = isNumeric(property);
            metrics.put(property.getPropertyCode(), DeviceTimeseriesResultVO.Metric.builder()
                    .avg(numeric ? lowerCased.get(code + "_avg") : null)
                    .min(numeric ? lowerCased.get(code + "_min") : null)
                    .max(numeric ? lowerCased.get(code + "_max") : null)
                    .last(lowerCased.get(code + "_last"))
                    .build());
        }

        return DeviceTimeseriesResultVO.Point.builder()
                .ts(toLocalDateTime(lowerCased.get(COLUMN_TS)))
                .sampleCount(toInteger(lowerCased.get(COLUMN_SAMPLE_COUNT)))
                .metrics(metrics)
                .build();
    }

    /**
     * TD 的时间列在不同驱动/连接方式下回来的类型不一样（Timestamp / 毫秒数 / 字符串），三种都收。
     */
    private static LocalDateTime toLocalDateTime(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Timestamp timestamp) {
            return timestamp.toLocalDateTime();
        }
        if (value instanceof LocalDateTime localDateTime) {
            return localDateTime;
        }
        if (value instanceof Number number) {
            // 入参侧的时间戳是 19 位纳秒，TD 回来的时间列是毫秒，按位数区分
            long raw = number.longValue();
            Instant instant = String.valueOf(Math.abs(raw)).length() > 13
                    ? Instant.ofEpochSecond(raw / NANOS_PER_SECOND, raw % NANOS_PER_SECOND)
                    : Instant.ofEpochMilli(raw);
            return LocalDateTime.ofInstant(instant, ZoneId.systemDefault());
        }
        try {
            return LocalDateTime.parse(String.valueOf(value).replace(' ', 'T'));
        } catch (Exception e) {
            log.warn("[device-timeseries] 无法解析时间列: {}", value);
            return null;
        }
    }

    private static Integer toInteger(Object value) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value == null) {
            return null;
        }
        try {
            return Integer.valueOf(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    @Override
    public DeviceMetricStatsResultVO queryMetricStats(DeviceTimeseriesQuery query) {
        String deviceIdentification = query.getDeviceIdentification();
        DeviceCacheVO device = linkCacheDataHelper.getDeviceCacheVO(deviceIdentification)
                .orElseThrow(() -> BizException.wrap("未找到设备 " + deviceIdentification));
        String versionNo = requireBoundVersion(device);
        ProductModelCacheVO productModel = requireProductModel(device, versionNo);

        ProductServiceParamVO service = resolveService(productModel, query.getServiceCode());
        List<ProductPropertyParamVO> selected = selectNumericProperties(service, query.getPropertyCodes());
        validateWindow(query.getStartTime(), query.getEndTime());

        String subTableName = TdsUtils.subTableName(
                superTableName(productModel, versionNo, service.getServiceCode()), deviceIdentification);

        TimeseriesStatsParamVO statsQuery = TimeseriesStatsParamVO.builder()
                .tableName(subTableName)
                .startTime(query.getStartTime())
                .endTime(query.getEndTime())
                .numericColumns(selected.stream().map(ProductPropertyParamVO::getPropertyCode).toList())
                .build();
        Map<String, Object> row = firstRow(tdsApi.queryTimeseriesStats(statsQuery));

        log.info("[device-metric-stats] deviceIdentification={} serviceCode={} versionNo={} table={} samples={}",
                deviceIdentification, service.getServiceCode(), versionNo, subTableName, row.get(COLUMN_SAMPLE_COUNT));

        return DeviceMetricStatsResultVO.builder()
                .deviceIdentification(deviceIdentification)
                .deviceName(device.getDeviceName())
                .productIdentification(productModel.getProductIdentification())
                .serviceCode(service.getServiceCode())
                .serviceName(service.getServiceName())
                .versionNo(versionNo)
                .startTime(toLocalDateTime(query.getStartTime()))
                .endTime(toLocalDateTime(query.getEndTime()))
                .sampleCount(toLong(lowerCased(row).get(COLUMN_SAMPLE_COUNT)))
                .properties(selected.stream()
                        .map(property -> toPropertyStats(property, lowerCased(row)))
                        .toList())
                .build();
    }

    @Override
    public DeviceComparisonResultVO compareAcrossDevices(List<String> deviceIdentifications, String serviceCode,
                                                          String propertyCode, Long startTime, Long endTime) {
        if (CollUtil.isEmpty(deviceIdentifications)) {
            throw BizException.wrap("参与对比的设备清单不能为空");
        }
        if (deviceIdentifications.size() > MAX_COMPARE_DEVICES) {
            throw BizException.wrap("单次最多对比 " + MAX_COMPARE_DEVICES + " 台设备，当前 "
                    + deviceIdentifications.size() + " 台，请分批对比");
        }
        ArgumentAssert.notEmpty(propertyCode, "被对比的属性编码不能为空");
        validateWindow(startTime, endTime);

        // 以第一台能解析出来的设备为基准：超级表由「产品 + 绑定版本 + 服务」决定，
        // 只有落在同一张表的设备才可比
        List<String> distinct = deviceIdentifications.stream()
                .filter(StrUtil::isNotBlank).map(String::trim).distinct().toList();
        List<DeviceComparisonResultVO.Excluded> excluded = new ArrayList<>();
        DeviceCacheVO anchor = null;
        for (String identification : distinct) {
            Optional<DeviceCacheVO> cached = linkCacheDataHelper.getDeviceCacheVO(identification);
            if (cached.isEmpty()) {
                excluded.add(excluded(identification, "未找到该设备"));
            } else if (anchor == null) {
                anchor = cached.get();
            }
        }
        if (anchor == null) {
            throw BizException.wrap("给出的设备一台都解析不出来，请确认设备标识是否正确");
        }

        String versionNo = requireBoundVersion(anchor);
        ProductModelCacheVO productModel = requireProductModel(anchor, versionNo);
        ProductServiceParamVO service = resolveService(productModel, serviceCode);
        ProductPropertyParamVO property = modelProperties(service).stream()
                .filter(item -> Objects.equals(propertyCode, item.getPropertyCode()))
                .findFirst()
                .orElseThrow(() -> BizException.wrap("服务 " + service.getServiceCode() + " 下没有属性 " + propertyCode));
        if (!isNumeric(property)) {
            throw BizException.wrap("属性 " + propertyCode + " 不是数值类型，横向对比只对数值属性有意义");
        }

        // 逐台校验是否与基准同产品同版本；不同的排除掉并说明原因，绝不静默丢弃
        Map<String, String> subTableToDevice = new LinkedHashMap<>();
        Map<String, String> deviceNames = new LinkedHashMap<>();
        String stableName = superTableName(productModel, versionNo, service.getServiceCode());
        for (String identification : distinct) {
            Optional<DeviceCacheVO> cached = linkCacheDataHelper.getDeviceCacheVO(identification);
            if (cached.isEmpty()) {
                continue;
            }
            DeviceCacheVO candidate = cached.get();
            if (!Objects.equals(productModel.getProductIdentification(), candidate.getProductIdentification())) {
                excluded.add(excluded(identification, "所属产品与基准设备不同，两者的数据不可直接对比"));
                continue;
            }
            if (!Objects.equals(versionNo, candidate.getBoundProductVersionNo())) {
                excluded.add(excluded(identification, "绑定的产品版本为 "
                        + candidate.getBoundProductVersionNo() + "，与基准版本 " + versionNo
                        + " 不同，数据不在同一张表"));
                continue;
            }
            subTableToDevice.put(TdsUtils.subTableName(stableName, identification), identification);
            deviceNames.put(identification, candidate.getDeviceName());
        }
        if (subTableToDevice.isEmpty()) {
            throw BizException.wrap("没有可对比的设备：给出的这些设备所属产品或绑定版本各不相同，数据之间不可直接对比");
        }

        TimeseriesStatsParamVO statsQuery = TimeseriesStatsParamVO.builder()
                .tableName(stableName)
                .startTime(startTime)
                .endTime(endTime)
                .numericColumns(List.of(propertyCode))
                .compareTableNames(List.copyOf(subTableToDevice.keySet()))
                .limit(MAX_COMPARE_DEVICES)
                .build();
        R<List<Map<String, Object>>> result = tdsApi.queryTimeseriesStats(statsQuery);
        List<Map<String, Object>> rows = unwrap(result);

        // TD 只会返回有数据的子表，没数据的设备要补 0 行——否则「没上报」会被读成「不在对比范围」
        Map<String, Map<String, Object>> byDevice = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> lower = lowerCased(row);
            String tbname = Optional.ofNullable(lower.get(COLUMN_TBNAME)).map(String::valueOf).orElse(null);
            String identification = tbname == null ? null : subTableToDevice.get(tbname);
            if (identification != null) {
                byDevice.put(identification, lower);
            }
        }

        String field = propertyCode.toLowerCase(Locale.ROOT);
        List<DeviceComparisonResultVO.DeviceStats> devices = subTableToDevice.values().stream()
                .map(identification -> {
                    Map<String, Object> row = byDevice.getOrDefault(identification, Map.of());
                    Long count = toLong(row.get(field + "_count"));
                    return DeviceComparisonResultVO.DeviceStats.builder()
                            .deviceIdentification(identification)
                            .deviceName(deviceNames.get(identification))
                            // TD 不返回没数据的子表，此时 count 要给 0 而不是 null：
                            // 「这台这段时间没上报」是对比里的有效结论，null 会被读成「查不到、跳过它」。
                            // avg/min/max/last 保持 null——没有数据就没有均值，填 0 会变成假读数。
                            .count(count == null ? 0L : count)
                            .avg(row.get(field + "_avg"))
                            .minValue(row.get(field + "_min"))
                            .maxValue(row.get(field + "_max"))
                            .last(row.get(field + "_last"))
                            .build();
                })
                .toList();

        log.info("[device-comparison] productIdentification={} serviceCode={} propertyCode={} versionNo={} compared={} excluded={}",
                productModel.getProductIdentification(), service.getServiceCode(), propertyCode,
                versionNo, devices.size(), excluded.size());

        return DeviceComparisonResultVO.builder()
                .productIdentification(productModel.getProductIdentification())
                .serviceCode(service.getServiceCode())
                .propertyCode(propertyCode)
                .propertyName(property.getPropertyName())
                .unit(property.getUnit())
                .rangeMin(property.getMin())
                .rangeMax(property.getMax())
                .versionNo(versionNo)
                .startTime(toLocalDateTime(startTime))
                .endTime(toLocalDateTime(endTime))
                .devices(devices)
                .excluded(excluded)
                .build();
    }

    /**
     * 挑参与统计的数值属性。
     *
     * <p>没指定属性时先筛数值再截断，不能沿用时序那条「先取前 N 个再筛」的路径——
     * 前 N 个恰好都是字符串属性的产品并不罕见，那样会得到「这个服务没有数值属性」的假结论。
     *
     * <p>显式指定了属性却混进非数值的，把具体是哪几个报出去：只说「没有数值属性」，
     * 调用方不知道该去掉哪个。
     */
    private List<ProductPropertyParamVO> selectNumericProperties(ProductServiceParamVO service,
                                                                  List<String> propertyCodes) {
        List<ProductPropertyParamVO> all = modelProperties(service);
        if (CollUtil.isEmpty(propertyCodes)) {
            List<ProductPropertyParamVO> numeric = all.stream()
                    .filter(DeviceTimeseriesServiceImpl::isNumeric)
                    .limit(MAX_PROPERTIES)
                    .toList();
            if (numeric.isEmpty()) {
                throw BizException.wrap("服务 " + service.getServiceCode()
                        + " 下没有数值型属性，区间统计只对数值属性有意义；"
                        + "要看字符串/布尔属性的变化请改用时序查询");
            }
            return numeric;
        }

        List<ProductPropertyParamVO> requested = selectProperties(all, propertyCodes, service.getServiceCode());
        List<String> nonNumeric = requested.stream()
                .filter(property -> !isNumeric(property))
                .map(ProductPropertyParamVO::getPropertyCode)
                .toList();
        if (!nonNumeric.isEmpty()) {
            throw BizException.wrap("属性 " + String.join(", ", nonNumeric)
                    + " 不是数值类型，区间统计只对数值属性有意义；"
                    + "要看它们的变化请改用时序查询");
        }
        return requested;
    }

    private static DeviceComparisonResultVO.Excluded excluded(String deviceIdentification, String reason) {
        return DeviceComparisonResultVO.Excluded.builder()
                .deviceIdentification(deviceIdentification).reason(reason).build();
    }

    private String requireBoundVersion(DeviceCacheVO device) {
        String versionNo = device.getBoundProductVersionNo();
        if (StrUtil.isBlank(versionNo)) {
            throw BizException.wrap("设备 " + device.getDeviceIdentification() + " 未绑定产品版本，查不到它的历史数据");
        }
        return versionNo;
    }

    private ProductModelCacheVO requireProductModel(DeviceCacheVO device, String versionNo) {
        return linkCacheDataHelper
                .resolveProductModelByVersionNo(device.getProductIdentification(), versionNo)
                .orElseThrow(() -> BizException.wrap("设备 " + device.getDeviceIdentification()
                        + " 绑定的物模型版本 " + versionNo + " 已不存在，无法解析属性定义"));
    }

    private static List<ProductPropertyParamVO> modelProperties(ProductServiceParamVO service) {
        return Optional.ofNullable(service.getProperties()).orElseGet(Collections::emptyList).stream()
                .filter(Objects::nonNull)
                .filter(property -> StrUtil.isNotBlank(property.getPropertyCode()))
                .toList();
    }

    private static String superTableName(ProductModelCacheVO productModel, String versionNo, String serviceCode) {
        return ProductTdsNamer.superTableName(
                ProductTypeEnum.valueOf(productModel.getProductType()).getDesc(),
                productModel.getProductIdentification(), versionNo, serviceCode);
    }

    private static List<Map<String, Object>> unwrap(R<List<Map<String, Object>>> result) {
        if (result != null && result.getCode() == R.TIMEOUT_CODE) {
            throw BizException.wrap("时序数据库暂时不可用，请稍后重试");
        }
        if (result != null && !result.getIsSuccess()) {
            throw BizException.wrap(StrUtil.blankToDefault(result.getMsg(), "查询时序统计失败"));
        }
        return Optional.ofNullable(result).map(R::getData).orElseGet(Collections::emptyList);
    }

    private static Map<String, Object> firstRow(R<List<Map<String, Object>>> result) {
        return unwrap(result).stream().filter(CollUtil::isNotEmpty).findFirst().orElseGet(Map::of);
    }

    /** TDengine 回来的列名大小写不保证与物模型一致，统一转小写再取 */
    private static Map<String, Object> lowerCased(Map<String, Object> row) {
        Map<String, Object> lower = new LinkedHashMap<>();
        row.forEach((key, value) -> {
            if (key != null) {
                lower.put(key.toLowerCase(Locale.ROOT), value);
            }
        });
        return lower;
    }

    private static DeviceMetricStatsResultVO.PropertyStats toPropertyStats(ProductPropertyParamVO property,
                                                                            Map<String, Object> row) {
        String field = property.getPropertyCode().toLowerCase(Locale.ROOT);
        return DeviceMetricStatsResultVO.PropertyStats.builder()
                .propertyCode(property.getPropertyCode())
                .propertyName(property.getPropertyName())
                .unit(property.getUnit())
                .rangeMin(property.getMin())
                .rangeMax(property.getMax())
                .count(toLong(row.get(field + "_count")))
                .avg(row.get(field + "_avg"))
                .minValue(row.get(field + "_min"))
                .maxValue(row.get(field + "_max"))
                .first(row.get(field + "_first"))
                .last(row.get(field + "_last"))
                .build();
    }

    private static Long toLong(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value == null) {
            return null;
        }
        try {
            return Long.valueOf(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
