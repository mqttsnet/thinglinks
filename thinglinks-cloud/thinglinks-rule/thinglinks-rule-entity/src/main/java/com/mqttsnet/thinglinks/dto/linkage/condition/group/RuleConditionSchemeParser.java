package com.mqttsnet.thinglinks.dto.linkage.condition.group;

import cn.hutool.core.util.StrUtil;
import com.alibaba.fastjson2.JSON;
import com.mqttsnet.thinglinks.entity.linkage.RuleCondition;
import com.mqttsnet.thinglinks.enumeration.linkage.ConditionTypeEnum;
import lombok.extern.slf4j.Slf4j;

import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/**
 * {@code RuleCondition.conditionScheme} 的解析器。
 *
 * <p>放在这里而不是各调用方各写一份：过滤（按产品/设备筛条件）与出参转换都要解析同一段 JSON，
 * 两处解析口径一旦漂移，就会出现「筛出来了却展示不出表达式」这种自相矛盾的结果。
 *
 * <p><b>只认 {@link ConditionTypeEnum#DEVICE_PROPERTIES_TRIGGER} 一种类型。</b>
 * 定时触发、设备动作触发、自定义 API 触发的 scheme 结构完全不同，一律返回空而不是硬解——
 * 硬解出一个半对的结构，比明说「没解析」危险得多。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@Slf4j
public final class RuleConditionSchemeParser {

    private RuleConditionSchemeParser() {
    }

    /**
     * 解析条件内容。
     *
     * @param condition 规则条件
     * @return 条件组清单；类型不符、内容为空或结构对不上时返回空清单
     */
    public static List<DevicePropertiesConditionGroupDTO> parse(RuleCondition condition) {
        if (condition == null
                || !Objects.equals(condition.getConditionType(), ConditionTypeEnum.DEVICE_PROPERTIES_TRIGGER.getValue())) {
            return Collections.emptyList();
        }
        return parseProperties(condition.getConditionScheme());
    }

    /**
     * 解析设备属性触发的条件组。
     *
     * @param conditionScheme 条件内容 JSON
     * @return 条件组清单；内容为空或结构对不上时返回空清单
     */
    public static List<DevicePropertiesConditionGroupDTO> parseProperties(String conditionScheme) {
        return parseGroups(conditionScheme, DevicePropertiesConditionGroupDTO.class,
                DevicePropertiesConditionGroupDTO::getConditions);
    }

    /**
     * 解析设备动作触发的条件组。
     *
     * @param conditionScheme 条件内容 JSON
     * @return 条件组清单；内容为空或结构对不上时返回空清单
     */
    public static List<DeviceActionConditionGroupDTO> parseActions(String conditionScheme) {
        return parseGroups(conditionScheme, DeviceActionConditionGroupDTO.class,
                DeviceActionConditionGroupDTO::getConditions);
    }

    private static <G> List<G> parseGroups(String conditionScheme, Class<G> groupType,
                                           Function<G, List<?>> conditionsGetter) {
        if (StrUtil.isBlank(conditionScheme)) {
            return Collections.emptyList();
        }
        try {
            List<G> groups = JSON.parseArray(conditionScheme, groupType);
            if (groups == null) {
                return Collections.emptyList();
            }
            // fastjson2 很宽容：把一个 JSON 对象按数组解析不会抛异常，而是回一个字段全空的单元素清单。
            // 不筛掉的话，「结构完全对不上」会被报成「解析成功但一个表达式都没有」——
            // 那是最难查的一种：调用方看到 parsed=true 就以为这条规则真的没有阈值
            return groups.stream()
                    .filter(Objects::nonNull)
                    .filter(group -> {
                        List<?> conditions = conditionsGetter.apply(group);
                        return conditions != null && !conditions.isEmpty();
                    })
                    .toList();
        } catch (Exception e) {
            // 历史数据、前端改版都可能让 scheme 与当前 DTO 对不上。这不是错误，
            // 只是这一条不能参与结构化分析，调用方据空清单如实标注即可
            log.info("[rule-condition] conditionScheme 解析失败，按未解析处理。groupType={} reason={}",
                    groupType.getSimpleName(), e.getMessage());
            return Collections.emptyList();
        }
    }

    /**
     * 判断条件是否作用在指定的产品 / 设备上。
     *
     * <p>产品与设备埋在 {@code conditionScheme} 这段 JSON 里，SQL 过滤不了，只能解析后逐条比对。
     * 调用方可以先用 {@code conditionScheme LIKE} 在 DB 侧粗筛，但<b>必须再走一次本方法</b>——
     * LIKE 会命中标识出现在任何字段里的行（比如恰好被写进了某个 desc）。
     *
     * <p><b>设备维度是精确匹配</b>：只命中 {@code leftParam.deviceIdentification} 与入参完全相等的条件。
     * 平台用字面量 {@code "all"}（{@code BizConstant.ALL}）表示「该产品下全部设备」，
     * 这类条件<b>不会</b>被按设备筛出来——当前刻意不做这个展开。
     *
     * <p>由此带来的口径必须在调用方说清：按设备筛返回 0 条，只意味着「没有<b>专门绑定到这台设备</b>的条件」，
     * 不等于「没有规则在盯这台设备」。要把整个产品级的条件一并看到，改按
     * {@code productIdentification} 查。
     *
     * @param condition             规则条件
     * @param productIdentification 产品标识，为空表示不按产品筛
     * @param deviceIdentification  设备标识，为空表示不按设备筛
     * @return 是否命中；两个筛选条件都为空时恒为 true
     */
    public static boolean matchesScope(RuleCondition condition,
                                       String productIdentification,
                                       String deviceIdentification) {
        if (StrUtil.isBlank(productIdentification) && StrUtil.isBlank(deviceIdentification)) {
            return true;
        }
        return parse(condition).stream()
                .filter(Objects::nonNull)
                .map(DevicePropertiesConditionGroupDTO::getConditions)
                .filter(Objects::nonNull)
                .flatMap(List::stream)
                .filter(Objects::nonNull)
                .map(DevicePropertiesConditionDTO::getLeftParam)
                .filter(Objects::nonNull)
                .anyMatch(left -> matchesLeftParam(left, productIdentification, deviceIdentification));
    }

    private static boolean matchesLeftParam(DevicePropertiesLeftParamDTO left,
                                            String productIdentification,
                                            String deviceIdentification) {
        if (StrUtil.isNotBlank(productIdentification)
                && !Objects.equals(productIdentification, left.getProductIdentification())) {
            return false;
        }
        if (StrUtil.isBlank(deviceIdentification)) {
            return true;
        }
        // 精确匹配：作用于「该产品全部设备」的条件（deviceIdentification = BizConstant.ALL）
        // 不在此命中，当前刻意不展开
        return Objects.equals(deviceIdentification, left.getDeviceIdentification());
    }
}
