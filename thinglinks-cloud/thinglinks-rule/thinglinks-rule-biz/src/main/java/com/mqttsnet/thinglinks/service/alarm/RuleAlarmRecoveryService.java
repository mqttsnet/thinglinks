package com.mqttsnet.thinglinks.service.alarm;

import java.time.LocalDateTime;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.cache.redis2.CacheResult;
import com.mqttsnet.basic.cache.repository.CachePlusOps;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.thinglinks.common.cache.rule.trigger.RuleTriggerCacheKeys;
import com.mqttsnet.thinglinks.entity.alarm.RuleAlarmRecord;
import com.mqttsnet.thinglinks.enumeration.alarm.AlarmRecordHandledStatusEnum;
import com.mqttsnet.thinglinks.manager.alarm.RuleAlarmRecordManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 告警自动结单 —— 条件恢复(下降沿)时，把这一轮开出的告警记录标成已解决。
 *
 * <p><b>为什么按条件维度记 id，而不是按告警编码反查未结单记录</b>：同一条告警规则常常挂在
 * 「全部设备」范围上，按告警编码反查会把别的设备的告警一起结掉 —— A 设备恢复了，
 * B 设备还在异常，却被一起标成已解决。按 {@code (规则, 条件, 设备)} 记下开出的那条记录，
 * 恢复时才对得上是哪一台。
 *
 * <p>记录 id 与边沿状态同 TTL：状态没了就不自动结单，记录留着走人工处理 —— 与改造前一致，
 * 不会因为服务重启把历史告警批量结掉。
 *
 * @author mqttsnet
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RuleAlarmRecoveryService {

    private final CachePlusOps cachePlusOps;
    private final RuleAlarmRecordManager ruleAlarmRecordManager;

    /**
     * 记下这一轮开出的告警记录，供条件恢复时结单。
     *
     * @param stateKey 条件维度，{@code 规则:条件:设备}
     * @param recordId 告警记录 id
     */
    public void rememberOpenRecord(ConditionStateKey stateKey, Long recordId) {
        if (stateKey == null || recordId == null) {
            return;
        }
        try {
            cachePlusOps.set(cacheKey(stateKey), String.valueOf(recordId));
        } catch (Exception e) {
            // 记不下来只是失去自动结单能力,不影响告警本身,不要因此让告警链路失败
            log.warn("[AlarmRecovery] remember open record failed. state={} recordId={} err={}",
                    stateKey, recordId, e.getMessage());
        }
    }

    /**
     * 条件恢复：结掉这一轮开出的告警记录。
     *
     * <p>只结 {@code PENDING} / {@code IN_PROGRESS} 的记录 —— 人已经处理过并标成已解决的不再覆盖，
     * 覆盖会把人工填的处理结论冲掉。
     *
     * @param stateKey 条件维度
     */
    public void resolveOnRecovery(ConditionStateKey stateKey) {
        if (stateKey == null) {
            return;
        }
        CacheKey key = cacheKey(stateKey);
        try {
            CacheResult<String> cached = cachePlusOps.get(key);
            String recordId = cached == null ? null : cached.getValue();
            if (StrUtil.isBlank(recordId)) {
                return;
            }
            cachePlusOps.del(key);
            resolveRecord(Long.parseLong(recordId), stateKey);
        } catch (NumberFormatException e) {
            log.warn("[AlarmRecovery] invalid record id in cache. state={}", stateKey);
        } catch (Exception e) {
            log.warn("[AlarmRecovery] resolve failed. state={} err={}", stateKey, e.getMessage());
        }
    }

    private void resolveRecord(Long recordId, ConditionStateKey stateKey) {
        RuleAlarmRecord record = ruleAlarmRecordManager.getById(recordId);
        if (record == null) {
            return;
        }
        if (AlarmRecordHandledStatusEnum.RESOLVED.getValue().equals(record.getHandledStatus())) {
            return;
        }
        record.setHandledStatus(AlarmRecordHandledStatusEnum.RESOLVED.getValue());
        record.setResolvedTime(LocalDateTime.now());
        record.setResolutionNotes("触发条件已恢复，系统自动结单");
        ruleAlarmRecordManager.updateById(record);
        log.info("[AlarmRecovery] auto resolved alarm record={} rule={} device={}",
                recordId, stateKey.ruleIdentification(), stateKey.deviceIdentification());
    }

    private CacheKey cacheKey(ConditionStateKey stateKey) {
        return RuleTriggerCacheKeys.alarmOpenRecord(stateKey.ruleIdentification(),
                stateKey.conditionKey(), stateKey.deviceIdentification());
    }

    /**
     * 条件维度 —— 与边沿状态、冷却闸用的是同一套 {@code (规则, 条件, 设备)}。
     *
     * @param ruleIdentification   规则标识
     * @param conditionKey         条件维度
     * @param deviceIdentification 设备标识
     */
    public record ConditionStateKey(String ruleIdentification, String conditionKey, String deviceIdentification) {
    }
}
