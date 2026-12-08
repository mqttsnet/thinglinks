package com.mqttsnet.thinglinks.dto.linkage.execution;

import com.mqttsnet.basic.utils.SnowflakeIdUtil;
import com.mqttsnet.thinglinks.dto.linkage.RulePolicyDTO;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.HashMap;
import java.util.Map;

/**
 * 封装执行策略所需的上下文信息。
 *
 * @author xiaonan
 */
@Data
public class PolicyContext implements Serializable {

    @Serial
    private static final long serialVersionUID = 2877163343519909517L;

    /**
     * 规则执行流水号 (每次执行生成全局唯一ID，可用于数据追溯)
     */
    private Long ruleExecutionId = Long.valueOf(SnowflakeIdUtil.nextId());

    // 租户ID
    private String tenantId;
    // 规则标识
    private String ruleIdentification;

    // 规则名称
    private String ruleName;

    // 规则对象DTO
    private RulePolicyDTO rulePolicyDTO;

    /**
     * 事件路径要评估的条件类型(ConditionTypeEnum.value)。
     * <p>非空时策略工厂只分发匹配类型的条件组(混搭规则的定时条件仍归定时任务触发);null=全量评估(定时/API 路径)。
     */
    private Integer triggerConditionType;

    /**
     * 触发事件上下文(消息内值)。null=定时/API 触发路径。
     */
    private TriggerEventDTO triggerEvent;

    /**
     * 本次评估的条件维度 {@code 规则:条件:设备} —— 与边沿状态、冷却闸同一套口径。
     *
     * <p>告警侧凭它把「条件成立时开出的告警」与「条件恢复时该结的单」对上:
     * 同一条告警规则常挂在"全部设备"范围上,只按告警编码反查会把别的设备的告警一起结掉。
     */
    private String conditionStateKey;

    /**
     * 本次评估内的设备快照缓存,key = {@code 产品标识:设备标识}。
     *
     * <p>快照按条件读取,同一条规则里多个条件常指向同一台设备。缓存的生命周期与本次评估一致,
     * 评估在单线程内完成,故用普通 HashMap。value 允许为 null,表示"这台设备没有快照"。
     */
    private final Map<String, Object> snapshotCacheHolder = new HashMap<>();

    /**
     * 取本次评估的快照缓存视图。
     *
     * @param <T> 快照类型
     * @return 可读写的缓存
     */
    @SuppressWarnings("unchecked")
    public <T> Map<String, T> getSnapshotCache() {
        return (Map<String, T>) snapshotCacheHolder;
    }
}
