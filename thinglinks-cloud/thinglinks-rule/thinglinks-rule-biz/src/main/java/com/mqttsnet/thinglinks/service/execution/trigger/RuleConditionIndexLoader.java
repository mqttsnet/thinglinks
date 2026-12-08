package com.mqttsnet.thinglinks.service.execution.trigger;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.StrUtil;
import com.baomidou.dynamic.datasource.annotation.DS;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.database.mybatis.conditions.Wraps;
import com.mqttsnet.thinglinks.common.constant.BizConstant;
import com.mqttsnet.thinglinks.common.constant.DsConstant;
import com.mqttsnet.thinglinks.dto.linkage.condition.group.RuleConditionSchemeParser;
import com.mqttsnet.thinglinks.entity.linkage.Rule;
import com.mqttsnet.thinglinks.entity.linkage.RuleCondition;
import com.mqttsnet.thinglinks.enumeration.linkage.ConditionStatusEnum;
import com.mqttsnet.thinglinks.enumeration.linkage.ConditionTypeEnum;
import com.mqttsnet.thinglinks.enumeration.linkage.RuleStatusEnum;
import com.mqttsnet.thinglinks.service.linkage.RuleConditionService;
import com.mqttsnet.thinglinks.service.linkage.RuleService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 触发索引的<b>回源</b>侧 —— 从 DB 把「某产品下有哪些启用规则、各自的条件左值是什么」捞出来。
 *
 * <p>与 {@link RuleTriggerIndexService} 的分工：那边负责桶怎么读、怎么缓存；这边只负责桶miss 时
 * 从哪儿取、怎么筛。分开之后加一类桶（比如按 topic、按设备分组收窄）只需要在那边加一个 key
 * 和一个判据，不用再碰查库与解析。
 *
 * <p>粗筛用 {@code LIKE '%产品标识%'}，前提是：凡命中的规则，其 {@code conditionScheme}
 * 一定含该产品字面量。精确匹配（产品 / 设备 / 属性维度）在内存里做。
 * 回源只发生在桶 miss 时，不在消息热路径。
 *
 * @author mqttsnet
 */
@Slf4j
@Service
@RequiredArgsConstructor
@DS(DsConstant.BASE_TENANT)
public class RuleConditionIndexLoader {

    /** 条件清单短时记忆的窗口(秒)，覆盖住一波桶重建即可 */
    private static final long CONDITION_MEMO_SECONDS = 5L;
    /** 条件清单短时记忆的条数上限 */
    private static final int CONDITION_MEMO_MAX_SIZE = 2000;

    private final RuleConditionService ruleConditionService;
    private final RuleService ruleService;

    /**
     * 条件清单短时记忆，key = {@code 租户:条件类型:产品}。
     *
     * <p>属性维度下推后，一条消息可能同时触发多个属性桶的重建，而这些重建用的是同一条
     * {@code LIKE} 查询与同一次全量解析。不做记忆的话，10 个上报属性在桶集中过期时
     * 会打出 20 次一模一样的查询。窗口只要覆盖住这一波重建即可，所以取秒级 ——
     * 索引本身的新鲜度仍由桶 TTL 决定，这里不改变一致性模型。
     *
     * <p>key 必须带租户：本类是单例，而查询走 {@code @DS} 按上下文切库，
     * 不带租户会把 A 租户的规则算进 B 租户的索引。
     */
    private final Cache<String, List<IndexedCondition>> conditionRefsMemo = Caffeine.newBuilder()
            .maximumSize(CONDITION_MEMO_MAX_SIZE)
            .expireAfterWrite(Duration.ofSeconds(CONDITION_MEMO_SECONDS))
            .build();

    /**
     * 「全部设备」范围的规则（条件左值 device = all）。
     *
     * @param deviceIdentification null=只要「全部设备」范围的；非空=只要绑定该设备的
     */
    public List<String> loadByScope(Integer conditionType, String productIdentification,
                                    String deviceIdentification) {
        return loadMatched(conditionType, productIdentification,
                refs -> refs.stream()
                        .filter(ref -> Objects.equals(ref.productIdentification(), productIdentification))
                        .anyMatch(ref -> deviceIdentification == null
                                ? isAllDevice(ref.deviceIdentification())
                                : Objects.equals(ref.deviceIdentification(), deviceIdentification)));
    }

    /**
     * 引用了指定属性的规则。
     *
     * @param deviceIdentification null=只要「全部设备」范围的；非空=只要绑定该设备的
     * @param propertyKey          {@code serviceCode.propertyCode}
     */
    public List<String> loadByProperty(Integer conditionType, String productIdentification,
                                       String deviceIdentification, String propertyKey) {
        return loadMatched(conditionType, productIdentification,
                refs -> refs.stream().anyMatch(ref -> Objects.equals(ref.productIdentification(), productIdentification)
                        && Objects.equals(ref.propertyKey(), propertyKey)
                        && (deviceIdentification == null
                                ? isAllDevice(ref.deviceIdentification())
                                : Objects.equals(ref.deviceIdentification(), deviceIdentification))));
    }

    /**
     * 左值指向<b>别的</b>产品/设备的规则（跨设备条件）。
     *
     * <p>这类规则的取值来自快照，与本次上报了什么无关，所以每条消息都要评估，
     * 不能按「本次上报了哪些属性」筛掉。
     */
    public List<String> loadCrossDevice(Integer conditionType, String productIdentification) {
        return loadMatched(conditionType, productIdentification,
                refs -> refs.stream().anyMatch(ref -> ref.productIdentification() != null
                        && !Objects.equals(ref.productIdentification(), productIdentification)));
    }

    /**
     * 属性索引键 —— {@code serviceCode.propertyCode}。
     *
     * <p>建索引与查索引必须用同一个拼法，否则桶永远 miss、候选集恒空、规则完全不触发。
     *
     * @return 任一段为空时返回 null（该左值不进属性桶）
     */
    public static String propertyKey(String serviceCode, String field) {
        return StrUtil.hasBlank(serviceCode, field) ? null : serviceCode + StrUtil.DOT + field;
    }

    private List<String> loadMatched(Integer conditionType, String productIdentification,
                                     Predicate<List<LeftParamRef>> matcher) {
        return loadIndexedConditions(conditionType, productIdentification).stream()
                .filter(indexed -> matcher.test(indexed.refs()))
                .map(IndexedCondition::ruleIdentification)
                .distinct()
                .toList();
    }

    private List<IndexedCondition> loadIndexedConditions(Integer conditionType, String productIdentification) {
        String memoKey = ContextUtil.getTenantId() + ":" + conditionType + ":" + productIdentification;
        return conditionRefsMemo.get(memoKey, k -> doLoadIndexedConditions(conditionType, productIdentification));
    }

    private List<IndexedCondition> doLoadIndexedConditions(Integer conditionType, String productIdentification) {
        List<RuleCondition> conditions = ruleConditionService.list(Wraps.<RuleCondition>lbQ()
                .eq(RuleCondition::getConditionType, conditionType)
                .eq(RuleCondition::getStatus, ConditionStatusEnum.ENABLED.getValue())
                .like(RuleCondition::getConditionScheme, productIdentification));
        if (CollUtil.isEmpty(conditions)) {
            return List.of();
        }
        Map<Long, List<LeftParamRef>> refsByRuleId = new LinkedHashMap<>();
        for (RuleCondition condition : conditions) {
            if (condition.getRuleId() == null) {
                continue;
            }
            refsByRuleId.computeIfAbsent(condition.getRuleId(), k -> new ArrayList<>())
                    .addAll(extractLeftParams(conditionType, condition.getConditionScheme()));
        }
        if (refsByRuleId.isEmpty()) {
            return List.of();
        }
        Map<Long, String> activated = ruleService.listByIds(new ArrayList<>(refsByRuleId.keySet())).stream()
                .filter(r -> Objects.equals(r.getStatus(), RuleStatusEnum.ACTIVATED.getValue()))
                .filter(r -> StrUtil.isNotBlank(r.getRuleIdentification()))
                .collect(Collectors.toMap(Rule::getId, Rule::getRuleIdentification, (a, b) -> a));
        return refsByRuleId.entrySet().stream()
                .filter(entry -> activated.containsKey(entry.getKey()))
                .map(entry -> new IndexedCondition(activated.get(entry.getKey()), entry.getValue()))
                .toList();
    }

    /**
     * 按条件类型解析条件组，拉平出全部左值维度。
     *
     * <p>解析统一走 {@link RuleConditionSchemeParser}：它挡住了 fastjson2
     * 「把 JSON 对象按数组解析不抛异常、回一个字段全空的单元素清单」这个坑。
     */
    private List<LeftParamRef> extractLeftParams(Integer conditionType, String conditionScheme) {
        if (Objects.equals(conditionType, ConditionTypeEnum.DEVICE_PROPERTIES_TRIGGER.getValue())) {
            return RuleConditionSchemeParser.parseProperties(conditionScheme).stream()
                    .flatMap(g -> g.getConditions().stream())
                    .filter(c -> c != null && c.getLeftParam() != null)
                    .map(c -> new LeftParamRef(c.getLeftParam().getProductIdentification(),
                            c.getLeftParam().getDeviceIdentification(),
                            propertyKey(c.getLeftParam().getServiceCode(), c.getLeftParam().getField())))
                    .toList();
        }
        if (Objects.equals(conditionType, ConditionTypeEnum.DEVICE_ACTION_TRIGGER.getValue())) {
            return RuleConditionSchemeParser.parseActions(conditionScheme).stream()
                    .flatMap(g -> g.getConditions().stream())
                    .filter(c -> c != null && c.getLeftParam() != null)
                    .map(c -> new LeftParamRef(c.getLeftParam().getProductIdentification(),
                            c.getLeftParam().getDeviceIdentification(), null))
                    .toList();
        }
        return List.of();
    }

    private boolean isAllDevice(String deviceIdentification) {
        return StrUtil.equals(BizConstant.ALL, deviceIdentification);
    }

    /** 条件左值定位维度(产品 + 设备 + 属性) */
    private record LeftParamRef(String productIdentification, String deviceIdentification, String propertyKey) {
    }

    /** 一条启用规则在本产品下的全部条件左值 */
    private record IndexedCondition(String ruleIdentification, List<LeftParamRef> refs) {
    }
}
