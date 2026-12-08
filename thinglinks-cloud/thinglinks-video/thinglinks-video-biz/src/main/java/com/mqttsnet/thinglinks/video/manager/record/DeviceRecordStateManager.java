package com.mqttsnet.thinglinks.video.manager.record;

import com.mqttsnet.basic.cache.redis2.CacheResult;
import com.mqttsnet.basic.cache.repository.CachePlusOps;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.thinglinks.common.cache.video.record.DeviceRecordStateCacheKeyBuilder;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 设备端录像下发状态 Manager（biz 数据持久化层 — 缓存原始操作）。
 * <p>
 * 只回答一个问题：这个录像计划有没有已经让设备开始录像。设备侧没有"查询是否在录"的命令，
 * 平台记不住就只能每轮重发，而每次重发都要等一次 SIP 应答。
 * <p>
 * 读失败一律当成"未开录"：宁可多下发一次开始命令（设备侧幂等），也不要因为 Redis 抖动
 * 让整个窗口一条命令都不发。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-08
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DeviceRecordStateManager {

    private static final String RECORDING = "1";

    private final CachePlusOps cachePlusOps;

    /**
     * 该计划是否已经让设备开始录像。
     *
     * @param planId 录像计划ID
     * @return 已下发过开始命令且未下发停止命令返回 true
     */
    public boolean isRecording(Long planId) {
        try {
            CacheResult<Object> result = cachePlusOps.get(DeviceRecordStateCacheKeyBuilder.build(planId));
            return result != null && result.getRawValue() != null
                    && RECORDING.equals(result.getRawValue().toString());
        } catch (Exception e) {
            log.warn("[设备录像] 读取下发状态失败，按未开录处理: planId={}", planId, e);
            return false;
        }
    }

    /**
     * 标记该计划已让设备开始录像，并续期。
     * <p>窗口内每轮都调用一次，让长窗口不会因为 TTL 到期而丢状态。
     *
     * @param planId 录像计划ID
     */
    public void markRecording(Long planId) {
        try {
            cachePlusOps.set(DeviceRecordStateCacheKeyBuilder.build(planId), RECORDING);
        } catch (Exception e) {
            log.warn("[设备录像] 写入下发状态失败: planId={}", planId, e);
        }
    }

    /**
     * 清除该计划的开录标记。
     *
     * @param planId 录像计划ID
     */
    public void clearRecording(Long planId) {
        try {
            cachePlusOps.del(DeviceRecordStateCacheKeyBuilder.build(planId));
        } catch (Exception e) {
            log.warn("[设备录像] 清除下发状态失败: planId={}", planId, e);
        }
    }
}
