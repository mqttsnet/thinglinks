package com.mqttsnet.thinglinks.service.execution.trigger;

import com.mqttsnet.basic.cache.redis2.CacheResult;
import com.mqttsnet.basic.cache.repository.CachePlusOps;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.thinglinks.common.cache.rule.trigger.RuleTriggerCacheKeys;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 条件组「持续时长」闸 ── 本组整体成立并稳住 N 秒才算真的成立。
 *
 * <p><b>与防抖的区别</b>:防抖是「窗口 T 秒内出现 N 次」,门槛与设备上报频率绑定,
 * 采样周期一变同一个 N 代表的时长就跟着变。持续时长按时间判定,与上报频率无关,
 * 对应「温度 &gt; 50 持续 5 分钟」这类语义。
 *
 * <p><b>实现</b>:记一个「本轮连续成立的起始时刻」。组成立且无记录 → 写入当前时刻并返回未达标;
 * 组成立且已达门槛 → 放行;组不成立 → 删除记录,下次重新计时。
 * 只有配了 duration 的组才碰 Redis,没配的零开销。
 *
 * <p><b>时间基准取服务端时钟</b>,不取设备事件时间:设备时钟不可信,乱序上报下用事件时间
 * 会把持续时长算成负数或凭空拉长。代价是网络积压时略微高估,可接受。
 *
 * @author mqttsnet
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ConditionDurationService {

    private final CachePlusOps cachePlusOps;

    /**
     * 判断条件组是否已「持续成立」够久。
     *
     * @param ruleIdentification   规则标识
     * @param groupUuid            条件组 uuid
     * @param deviceIdentification 设备标识
     * @param durationSeconds      要求的持续秒数
     * @param groupMet             本次组评估结果
     * @return true=已达持续门槛，可以按成立处理
     */
    public boolean isSustained(String ruleIdentification, String groupUuid, String deviceIdentification,
                               long durationSeconds, boolean groupMet) {
        CacheKey key = RuleTriggerCacheKeys.conditionGroupDurationSince(
                ruleIdentification, groupUuid, deviceIdentification, durationSeconds);
        try {
            if (!groupMet) {
                // 中断即清零:持续时长要求的是"连续",中间断一次就得从头计时
                cachePlusOps.del(key);
                return false;
            }
            CacheResult<String> since = cachePlusOps.get(key);
            String sinceValue = since == null ? null : since.getValue();
            long now = System.currentTimeMillis();
            if (sinceValue == null) {
                cachePlusOps.set(key, String.valueOf(now));
                log.debug("[ConditionDuration] start counting rule={} group={} device={} duration={}s",
                        ruleIdentification, groupUuid, deviceIdentification, durationSeconds);
                return false;
            }
            long elapsedSeconds = (now - Long.parseLong(sinceValue)) / 1000L;
            if (elapsedSeconds < durationSeconds) {
                log.debug("[ConditionDuration] not sustained yet rule={} group={} device={} elapsed={}s/{}s",
                        ruleIdentification, groupUuid, deviceIdentification, elapsedSeconds, durationSeconds);
                return false;
            }
            return true;
        } catch (NumberFormatException e) {
            // 起始时刻被写坏:重新开始计时,而不是当成"已经够久了"放行
            log.warn("[ConditionDuration] invalid since value, restart counting. rule={} group={} device={}",
                    ruleIdentification, groupUuid, deviceIdentification);
            cachePlusOps.set(key, String.valueOf(System.currentTimeMillis()));
            return false;
        } catch (Exception e) {
            // 与边沿闸方向相反:这道闸用来压制误报,失败时放行等于把它架空
            log.warn("[ConditionDuration] state access failed, treat as not sustained. rule={} group={} device={} err={}",
                    ruleIdentification, groupUuid, deviceIdentification, e.getMessage());
            return false;
        }
    }
}
