package com.mqttsnet.thinglinks.dto.linkage.execution;

import java.util.List;

import com.mqttsnet.thinglinks.dto.linkage.AntiShakeSchemePolicyDTO;
import com.mqttsnet.thinglinks.dto.linkage.condition.group.DeviceActionConditionGroupDTO;
import com.mqttsnet.thinglinks.dto.linkage.condition.group.DevicePropertiesConditionGroupDTO;

/**
 * 一条规则条件的编译产物 —— 装配时解析一次，评估时直接读。
 *
 * <p>规则配置的变更频率是分钟级，事件路径的评估频率是毫秒级。{@code conditionScheme} 与
 * {@code antiShakeScheme} 的解析提到装配期做，评估只剩内存读取。
 *
 * <p><b>做成 sealed 而不是在 DTO 上并列挂几个 {@code compiledXxx} 字段</b>：
 * 每种条件类型的条件组结构完全不同，并列字段意味着「同时只有一个非空」这条约束靠约定维持，
 * 加第四种类型就再加一个字段、再加一处 null 判断。sealed + 模式匹配把类型分派交给编译器，
 * 新增类型时 switch 少一个分支就编不过。
 *
 * <p><b>编译产物在多次评估之间共享，必须只读</b>：评估链路不得改写条件组与防抖方案。
 * 需要按次修改时请拷贝一份。
 *
 * @author mqttsnet
 */
public sealed interface CompiledCondition {

    /**
     * 防抖方案（含触发模式）。各类型都有，所以提到接口上。
     *
     * @return 未配置时为 null
     */
    AntiShakeSchemePolicyDTO antiShakeScheme();

    /**
     * 设备属性触发的编译产物。
     *
     * @param groups          条件组
     * @param antiShakeScheme 防抖方案
     */
    record DeviceProperties(List<DevicePropertiesConditionGroupDTO> groups,
                            AntiShakeSchemePolicyDTO antiShakeScheme) implements CompiledCondition {
    }

    /**
     * 设备动作触发的编译产物。
     *
     * @param groups          条件组
     * @param antiShakeScheme 防抖方案
     */
    record DeviceAction(List<DeviceActionConditionGroupDTO> groups,
                        AntiShakeSchemePolicyDTO antiShakeScheme) implements CompiledCondition {
    }

    /**
     * 没有条件组结构的类型（定时触发、自定义 API 触发）的编译产物。
     *
     * <p>它们的 {@code conditionScheme} 不是条件组数组，硬解出一个半对的结构比明说「没有」危险得多。
     *
     * @param antiShakeScheme 防抖方案
     */
    record WithoutGroups(AntiShakeSchemePolicyDTO antiShakeScheme) implements CompiledCondition {
    }
}
