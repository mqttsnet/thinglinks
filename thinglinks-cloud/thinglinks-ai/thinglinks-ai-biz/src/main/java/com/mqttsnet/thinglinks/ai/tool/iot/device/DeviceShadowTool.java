package com.mqttsnet.thinglinks.ai.tool.iot.device;

import com.mqttsnet.thinglinks.ai.tool.ToolErrors;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.basic.utils.DateUtils;
import com.mqttsnet.thinglinks.ai.vo.result.DeviceShadowResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceShadowMcpResultVO;
import com.mqttsnet.thinglinks.link.facade.DeviceMcpFacade;
import com.mqttsnet.thinglinks.productproperty.vo.result.ProductPropertyResultVO;
import com.mqttsnet.thinglinks.productservice.vo.result.ProductServiceResultVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 设备影子查询。取数走 {@link DeviceMcpFacade#queryDeviceShadowByNorthbound}，
 * 底层为 {@code /inner/mcp/device}。
 *
 * <p>下游返回类型是 {@code ProductResultVO}，名实不符——影子值挂在
 * {@code services[].properties[].propertyValue} 上，与物模型元数据同处一个结构。
 *
 * <p><b>查影子前先查一次设备详情，两个原因，都不是多余的调用：</b>
 * <ol>
 * <li>影子服务在设备不存在、未绑定版本、物模型解析不出时，一律
 * {@code orElseGet(ProductResultVO::new)} 返回<b>空对象</b>而不是报错。直接透传的话，
 * 「设备标识写错了」在模型眼里和「这台设备一个属性都没有」长得一模一样。</li>
 * <li>影子链路全程走 Redis 缓存（{@code LinkCacheDataHelper}），没有 MyBatis 查询可供
 * {@code DataScopeHelper} 拼 where 条件，组织级数据权限在那条路上<b>不生效</b>；
 * 缓存键含租户，跨租户读不到，但同租户内的组织收窄要靠设备详情这一跳兜住。</li>
 * </ol>
 *
 * <p>不对模型暴露产品版本号入参：版本固定取设备详情里的 {@code boundProductVersionNo}，
 * 这正是「当前状态」该有的语义。回看历史版本快照是控制台的功能，不属于本工具。
 *
 * <p><b>时间窗</b>：不传则取最新值；传了则取<b>该区间内最后一次上报</b>的值。
 * 注意这是一个时间点的快照而不是一段序列——下游 SQL 虽然 {@code order by ts desc} 返回了区间内全部行，
 * 但 {@code DeviceShadowServiceImpl.buildPropertyResults} 只 {@code findFirst()} 取了最新那条。
 * 描述里必须写死这一点，否则模型会拿一个点的值去回答「这段时间怎么变的」。
 *
 * <p>下游收的是 19 位纳秒时间戳，
 * 模型不可能自己吐这个，所以对外用平台统一的 {@code yyyy-MM-dd HH:mm:ss}，在这里转。
 * 下游还有两条硬约束——起止必须成对、跨度不得超过 60 分钟——在这里就拦掉并说清原因，
 * 否则模型拿到的只是一句没有下一步的「查询失败」。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DeviceShadowTool {

    private static final int MAX_SERVICES = 50;

    /**
     * 原始上报行的<b>总量</b>预算，跨全部服务。
     *
     * <p>下游那条 SQL（{@code getDataInRangeOrLastRecord}）<b>没有 LIMIT</b>：区间内有多少行就回多少行。
     * 秒级上报的设备，60 分钟窗口就是 3600 行 × 每行十几列，四个服务再乘四——
     * 足以撑爆调用方的上下文，且撑爆时不报错，只是回答开始失真。
     *
     * <p>按总量而不是按服务算：不指定 serviceCode 时会同时查全部服务，
     * 按服务给上限的话总量还是会翻几倍。
     */
    private static final int MAX_RECORDS = 500;

    /** 下游对时间窗的跨度限制，见 DeviceShadowController */
    private static final Duration MAX_WINDOW = Duration.ofMinutes(60);

    private static final DateTimeFormatter TIME_FORMAT =
            DateTimeFormatter.ofPattern(DateUtils.DEFAULT_DATE_TIME_FORMAT);

    private final DeviceMcpFacade deviceMcpFacade;

    /**
     * @param deviceIdentification 设备标识
     * @param serviceCode          只看某个服务时传，可空
     * @param startTime            起始时间 {@code yyyy-MM-dd HH:mm:ss}，可空
     * @param endTime              结束时间 {@code yyyy-MM-dd HH:mm:ss}，可空
     */
    public DeviceShadowResultVO getDeviceShadow(String deviceIdentification, String serviceCode,
                                          String startTime, String endTime) {
        Long tenantId = ContextUtil.getTenantId();
        ArgumentAssert.notNull(tenantId, "无法获取当前租户");
        ArgumentAssert.notEmpty(deviceIdentification, "设备标识不能为空");

        LocalDateTime from = parseTime(startTime, "起始时间");
        LocalDateTime to = parseTime(endTime, "结束时间");
        ArgumentAssert.isTrue((from == null) == (to == null), "起始时间和结束时间必须同时提供，或者都不提供");
        if (from != null) {
            ArgumentAssert.isTrue(to.isAfter(from), "结束时间必须晚于起始时间");
            ArgumentAssert.isTrue(Duration.between(from, to).compareTo(MAX_WINDOW) <= 0,
                    "时间范围不能超过 60 分钟。要看更长的跨度，请按 60 分钟切成多段、逐段查询后自行汇总");
        }

        // 设备解析与影子取数由下游一次完成：数据权限在它那次 MyBatis 设备查询上生效，
        // 版本号也钉在同一次调用里——分两跳的话，两跳之间 OTA 有可能把绑定版本切走，
        // 出现「设备详情报版本 A、影子按版本 B 解析」的自相矛盾结果
        R<DeviceShadowMcpResultVO> result = deviceMcpFacade.getDeviceShadowSnapshot(
                deviceIdentification, serviceCode, toEpochNanos(from), toEpochNanos(to));
        if (result.getCode() == R.TIMEOUT_CODE) {
            throw ToolErrors.downstreamUnavailable("设备服务");
        }
        DeviceShadowMcpResultVO shadow = result.getData();
        if (shadow == null) {
            throw BizException.wrap("未找到设备 " + deviceIdentification
                    + "，请确认设备标识是否正确，或该设备不在你的数据范围内");
        }

        List<ProductServiceResultVO> source = Optional.ofNullable(shadow.getServices())
                .orElse(Collections.emptyList());
        if (source.isEmpty()) {
            // 下游对「设备不存在 / 未绑版本 / 快照解析不出」一律 orElseGet(ProductResultVO::new) 返空对象，
            // productIdentification 是唯一能把「压根没解析出物模型」与「解析出来了但没匹配上」分开的字段
            if (shadow.getProductIdentification() == null) {
                throw BizException.wrap("设备 " + deviceIdentification
                        + " 暂无可用的物模型版本，无法解析影子，请确认其所属产品已发布物模型");
            }
            // 物模型解析成功却一个服务都没剩下，只可能是 serviceCode 写错了：
            // 下游 buildServiceResults 用的是 filter 而不是查找，匹配不上返回空清单且不报错。
            // 原样透传的话，模型收到的是一次「成功、0 个服务」的响应，它没有任何理由怀疑自己拼错，
            // 只会答「这台设备没有数据」——比报错难查得多
            if (StrUtil.isNotBlank(serviceCode)) {
                throw BizException.wrap("设备 " + deviceIdentification + " 的物模型中没有服务 " + serviceCode
                        + "，请先用 get_thing_model 确认该产品有哪些服务编码，不要据此判断设备没有数据");
            }
            throw BizException.wrap("设备 " + deviceIdentification
                    + " 的物模型没有定义任何服务，请确认其所属产品的物模型是否完整");
        }
        int serviceCount = source.size();
        int propertyCount = source.stream()
                .mapToInt(s -> Optional.ofNullable(s.getProperties()).map(List::size).orElse(0))
                .sum();

        // 原始行按总量预算分配：先来的服务先占，占满为止。剩下的服务照常返回属性快照，
        // 只是没有原始行——这比整体截断更可读，也让 recordsTruncated 有确切含义
        // 不带时间窗时下游走的是 select last(*)，同样会回一行，落进 echoList。
        // 那一行的每个值 propertyValue 里都已经有了，透传等于把同一份数据发两遍——
        // 而「现在什么状态」正是本工具最高频的调用方式，这一份重复是纯浪费
        RecordBudget budget = new RecordBudget(from == null ? 0 : MAX_RECORDS);
        List<DeviceShadowResultVO.Service> services = source.stream()
                .limit(MAX_SERVICES)
                .map(service -> toService(service, budget))
                .toList();

        log.info("[ai-mcp] getDeviceShadow tenantId={} deviceIdentification={} startTime={} endTime={} services={} properties={} records={} recordsTruncated={}",
                tenantId, deviceIdentification, startTime, endTime, serviceCount, propertyCount,
                budget.used(), budget.truncated());

        return DeviceShadowResultVO.builder()
                .deviceIdentification(deviceIdentification)
                .deviceName(shadow.getDeviceName())
                .productIdentification(shadow.getProductIdentification())
                .productName(shadow.getProductName())
                .startTime(startTime)
                .endTime(endTime)
                .serviceCount(serviceCount)
                .propertyCount(propertyCount)
                .truncated(serviceCount > services.size())
                .recordCount(budget.used())
                .recordsTruncated(budget.truncated())
                .services(services)
                .build();
    }

    private static LocalDateTime parseTime(String text, String label) {
        if (StrUtil.isBlank(text)) {
            return null;
        }
        try {
            return LocalDateTime.parse(text.trim(), TIME_FORMAT);
        } catch (DateTimeParseException e) {
            throw BizException.wrap(label + "「" + text + "」格式不对，应为 "
                    + DateUtils.DEFAULT_DATE_TIME_FORMAT + "，例如 2026-08-16 10:00:00");
        }
    }

    /** 下游收的是 19 位纳秒时间戳 */
    private static Long toEpochNanos(LocalDateTime time) {
        if (time == null) {
            return null;
        }
        var instant = time.atZone(ZoneId.systemDefault()).toInstant();
        return instant.getEpochSecond() * 1_000_000_000L + instant.getNano();
    }

    private static DeviceShadowResultVO.Service toService(ProductServiceResultVO service, RecordBudget budget) {
        List<Map<String, Object>> records = budget.take(service.getEchoList());
        return DeviceShadowResultVO.Service.builder()
                .serviceCode(service.getServiceCode())
                .serviceName(service.getServiceName())
                .properties(Optional.ofNullable(service.getProperties()).orElse(Collections.emptyList())
                        .stream().map(DeviceShadowTool::toProperty).toList())
                .records(records)
                .recordCount(records.size())
                .build();
    }

    /**
     * 原始行的总量预算。
     *
     * <p>下游给的是 {@code ts} 降序（最新在前），这里做两件事：<b>按预算取最新的若干行</b>，
     * 然后<b>翻成升序</b>再交出去。
     *
     * <p>截断保留最新端而不是最早端：设备诊断问的几乎总是「最近怎么了」，
     * 丢掉区间开头比丢掉结尾的代价小。但这意味着截断时区间前段是空的，
     * 必须靠 {@code recordsTruncated} 说出来，否则调用方会把「没覆盖到」读成「那段没数据」。
     */
    private static final class RecordBudget {

        private final int budget;
        private int remaining;
        private int used;
        private boolean truncated;

        RecordBudget(int budget) {
            this.budget = budget;
            this.remaining = budget;
        }

        List<Map<String, Object>> take(List<Map<String, Object>> source) {
            if (CollUtil.isEmpty(source) || budget == 0) {
                // 预算为 0 表示本次压根不返回原始行（不带时间窗），这不是截断
                return List.of();
            }
            if (remaining <= 0) {
                truncated = true;
                return List.of();
            }
            if (source.size() > remaining) {
                truncated = true;
            }
            // 下游是 ts desc：先取前 remaining 条（即最新的若干条），再整体翻成升序
            List<Map<String, Object>> taken = new ArrayList<>(source.subList(0, Math.min(source.size(), remaining)));
            Collections.reverse(taken);
            remaining -= taken.size();
            used += taken.size();
            return taken;
        }

        int used() {
            return used;
        }

        boolean truncated() {
            return truncated;
        }
    }

    private static DeviceShadowResultVO.Property toProperty(ProductPropertyResultVO property) {
        return DeviceShadowResultVO.Property.builder()
                .propertyCode(property.getPropertyCode())
                .propertyName(property.getPropertyName())
                .propertyValue(property.getPropertyValue())
                .datatype(property.getDatatype())
                .unit(property.getUnit())
                .min(property.getMin())
                .max(property.getMax())
                .enumlist(property.getEnumlist())
                .method(property.getMethod())
                .build();
    }
}
