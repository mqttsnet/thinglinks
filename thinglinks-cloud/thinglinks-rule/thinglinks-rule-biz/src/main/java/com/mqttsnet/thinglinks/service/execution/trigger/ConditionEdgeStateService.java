package com.mqttsnet.thinglinks.service.execution.trigger;

import com.mqttsnet.basic.cache.repository.CachePlusOps;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.thinglinks.common.cache.rule.trigger.RuleTriggerCacheKeys;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 边沿触发闸 ── 只在条件由「不成立」变为「成立」的那一次放行。
 *
 * <p><b>与冷却闸的分工</b>:边沿判「是不是新发生的一次」,冷却判「最小间隔」,两者并存。
 * 值在阈值附近抖动时会反复跨越边沿,这时靠冷却兜住。顺序是先边沿后冷却 ——
 * 被冷却挡下的那次不会重试,与冷却本身的丢弃语义一致。
 *
 * <p><b>状态只在 EDGE 模式下读写</b>:LEVEL 模式(默认)不碰 Redis。
 *
 * @author mqttsnet
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ConditionEdgeStateService {

    private final CachePlusOps cachePlusOps;

    /**
     * 记录本次评估结果，并返回状态跳变。
     *
     * <p>上升沿是「异常刚发生」，下降沿是「异常刚恢复」——告警的开单与结单分别挂在这两个沿上。
     *
     * <p><b>用「键存在与否」表示条件是否成立，而不是往键里写 true/false</b>：
     * 这样两个方向都能用单条原子命令判权，与 {@link ActionCooldownService} 是同一套惯用法。
     * 先 GET 再 SET 的写法在并发下会让同设备的两条消息<b>都</b>读到「上次不成立」、
     * 于是<b>都</b>报上升沿 —— 边沿触发的意义就没了，告警会重复开单。
     *
     * <ul>
     *   <li>成立：{@code INCR} 返回 1 = 键原本不存在 = 上升沿；返回 &gt;1 = 本来就成立，抑制；</li>
     *   <li>不成立：{@code DEL} 返回 1 = 键原本存在 = 下降沿；返回 0 = 本来就不成立。</li>
     * </ul>
     *
     * <p>TTL 每次成立都续：条件一直成立就一直不过期。TTL 到期等同于「上次不成立」，
     * 下一次成立会再放行一次 —— 取的是"宁可多触发一次"的方向。
     *
     * @param conditionsMet 本次评估结果
     * @return 跳变类型；无跳变返回 {@link Edge#NONE}
     */
    public Edge transition(String ruleIdentification, String conditionKey,
                           String deviceIdentification, boolean conditionsMet) {
        CacheKey key = RuleTriggerCacheKeys.conditionEdgeState(ruleIdentification, conditionKey, deviceIdentification);
        try {
            return conditionsMet
                    ? onConditionMet(key, ruleIdentification, conditionKey, deviceIdentification)
                    : onConditionNotMet(key);
        } catch (Exception e) {
            // 状态读写失败:成立按上升沿放行(宁可多触发一次),不成立不报下降沿(避免一次抖动误结单)
            log.warn("[ConditionEdge] state access failed. rule={} condition={} device={} err={}",
                    ruleIdentification, conditionKey, deviceIdentification, e.getMessage());
            return conditionsMet ? Edge.RISING : Edge.NONE;
        }
    }

    private Edge onConditionMet(CacheKey key, String ruleIdentification, String conditionKey,
                                String deviceIdentification) {
        Long count = cachePlusOps.incr(key);
        // 条件持续成立期间一直续期,否则键到点过期会让下一次评估误判成新的上升沿
        cachePlusOps.expire(key);
        if (count != null && count == 1L) {
            return Edge.RISING;
        }
        log.debug("[ConditionEdge] still met, suppressed. rule={} condition={} device={}",
                ruleIdentification, conditionKey, deviceIdentification);
        return Edge.NONE;
    }

    private Edge onConditionNotMet(CacheKey key) {
        // DEL 的返回值就是判权:只有真正删掉键的那一次才是下降沿。
        // 键不存在(从没成立过、或状态已过期)返回 0,不报恢复 —— 服务重启不会把历史告警批量结掉
        Long removed = cachePlusOps.del(key);
        return removed != null && removed > 0 ? Edge.FALLING : Edge.NONE;
    }

    /**
     * 是否为一次新发生的成立。
     *
     * @return true=上升沿
     */
    public boolean isRisingEdge(String ruleIdentification, String conditionKey,
                                String deviceIdentification, boolean conditionsMet) {
        return transition(ruleIdentification, conditionKey, deviceIdentification, conditionsMet) == Edge.RISING;
    }

    /** 条件成立状态的跳变 */
    public enum Edge {
        /** 不成立 → 成立：异常刚发生 */
        RISING,
        /** 成立 → 不成立：异常刚恢复 */
        FALLING,
        /** 状态没变 */
        NONE
    }
}
