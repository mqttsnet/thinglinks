package com.mqttsnet.thinglinks.video.service.sip.impl;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.cache.lock.DistributedLock;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.basic.utils.SnowflakeIdUtil;
import com.mqttsnet.thinglinks.common.lock.video.VideoLockKeyBuilder;
import com.mqttsnet.thinglinks.video.cache.VideoCacheDataHelper;
import com.mqttsnet.thinglinks.video.entity.device.VideoSipConfig;
import com.mqttsnet.thinglinks.video.service.device.VideoSipConfigService;
import com.mqttsnet.thinglinks.video.service.sip.VideoSipConfigWriteOrchestrator;
import com.mqttsnet.thinglinks.video.vo.save.device.VideoSipConfigSaveVO;
import com.mqttsnet.thinglinks.video.vo.update.device.VideoSipConfigUpdateVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/**
 * SIP 接入配置的写入编排。
 *
 * <p><b>隔离维度只有租户。</b>{@code DATASOURCE_COLUMN} 下租户隔离由数据源完成——请求已被
 * 路由到 {@code thinglinks_base_&#123;tenantId&#125;}，同库内的记录天然属于同一租户，
 * 不需要再按 {@code created_org_id} 做组织级二级隔离。</p>
 *
 * <p><b>跨租户唯一性怎么保证</b>：sipId 要求跨租户唯一，而配置表在各租户物理库里，
 * 单库唯一索引裁决不了跨租户冲突。这里用「sipId 粒度的全局锁 + 写前查全局 Hash 判重」——
 * 锁把并发写串行化，判重发现已被占用。</p>
 *
 * <p><b>已知窗口</b>：判重读的是 Redis 全局 Hash。Redis 整体丢失时判重会全部放行，
 * 两个租户可以各自落库；之后其中一个租户的缓存刷新会持续报
 * {@code ownership is not the current tenant}，需要人工删掉重复的那条。这个代价是刻意接受的：
 * 本页面只对运维开放、写入极低频，不值得为它引入公共库的全局占用表加两阶段状态机。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class VideoSipConfigWriteOrchestratorImpl
        implements VideoSipConfigWriteOrchestrator {

    private static final int LOCK_RETRY_TIMES = 60;
    private static final long LOCK_RETRY_SLEEP_MILLIS = 50L;

    private final VideoSipConfigService configService;
    private final VideoCacheDataHelper videoCacheDataHelper;
    private final DistributedLock distributedLock;

    @Override
    public VideoSipConfig create(VideoSipConfigSaveVO saveVO) {
        Objects.requireNonNull(saveVO, "saveVO");
        requireSipId(saveVO.getSipId());
        long tenantId = requireTenantId();
        long configId = SnowflakeIdUtil.nextLong();
        return withSipLocks(Set.of(saveVO.getSipId()), () -> {
            requireSipIdAvailable(saveVO.getSipId());
            VideoSipConfig created = configService.createClaimed(configId, saveVO);
            configService.refreshTenantCache(tenantId);
            return created;
        });
    }

    @Override
    public VideoSipConfig update(VideoSipConfigUpdateVO updateVO) {
        Objects.requireNonNull(updateVO, "updateVO");
        long tenantId = requireTenantId();
        if (updateVO.getId() == null || updateVO.getId() <= 0L) {
            throw BizException.wrap("SIP config update requires positive id");
        }
        VideoSipConfig current = configService.getById(updateVO.getId());
        requireExists(current, updateVO.getId());
        String oldSipId = current.getSipId();
        String newSipId = StrUtil.isBlank(updateVO.getSipId())
                ? oldSipId : updateVO.getSipId();
        requireSipId(newSipId);

        Set<String> lockIds = new LinkedHashSet<>();
        lockIds.add(oldSipId);
        lockIds.add(newSipId);
        return withSipLocks(lockIds, () -> {
            // 换号才判重；没改 sipId 时全局 Hash 里命中的必然是自己那条，判了会误报占用
            if (!Objects.equals(oldSipId, newSipId)) {
                requireSipIdAvailable(newSipId);
            }
            VideoSipConfig updated = configService.updateClaimed(updateVO, oldSipId);
            configService.refreshTenantCache(tenantId);
            return updated;
        });
    }

    @Override
    public boolean delete(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return true;
        }
        long tenantId = requireTenantId();
        List<VideoSipConfig> plans = new ArrayList<>(ids.size());
        Set<String> lockIds = new LinkedHashSet<>();
        for (Long id : ids) {
            if (id == null || id <= 0L) {
                throw BizException.wrap("SIP config delete requires positive id");
            }
            VideoSipConfig current = configService.getById(id);
            requireExists(current, id);
            plans.add(current);
            lockIds.add(current.getSipId());
        }

        return withSipLocks(lockIds, () -> {
            for (VideoSipConfig current : plans) {
                configService.deleteClaimed(current.getId(), current.getSipId());
            }
            configService.refreshTenantCache(tenantId);
            return true;
        });
    }

    /**
     * 全局 Hash 里已存在该 sipId 就拒绝。
     *
     * <p>不区分占用者是哪个租户：新增和换号两种场景下，目标编号都必须是空闲的。
     * 未换号的更新根本不会走到这里。</p>
     */
    private void requireSipIdAvailable(String sipId) {
        if (videoCacheDataHelper.getSipConfigBySipId(sipId).isPresent()) {
            throw BizException.wrap("SIP 服务器编号 [" + sipId + "] 已被占用，请更换");
        }
    }

    /**
     * 按 sipId 升序逐把加锁后执行，结束时逆序释放。
     *
     * <p><b>拿不到锁必须拒绝</b>：这把锁是跨租户唯一性的唯一串行化手段，背后没有数据库
     * 唯一键兜底。放行等于允许两个租户同时通过判重。升序加锁是为了让"换号"这类需要
     * 同时持有新旧两把锁的操作不会互相死锁。</p>
     */
    private <T> T withSipLocks(Set<String> sipIds, Supplier<T> action) {
        List<String> orderedIds = sipIds.stream()
                .filter(StrUtil::isNotBlank).distinct()
                .sorted(Comparator.naturalOrder()).toList();
        List<CacheKey> acquired = new ArrayList<>(orderedIds.size());
        try {
            for (String sipId : orderedIds) {
                CacheKey lockKey = VideoLockKeyBuilder.forSipIdRegistration(sipId);
                boolean locked;
                try {
                    locked = distributedLock.lock(
                            lockKey.getKey(), lockKey.getExpire().toMillis(),
                            LOCK_RETRY_TIMES, LOCK_RETRY_SLEEP_MILLIS);
                } catch (RuntimeException lockFailure) {
                    log.warn("SIP 编号占用锁获取异常: sipId={}, errorType={}",
                            sipId, lockFailure.getClass().getSimpleName());
                    throw BizException.wrap("SIP 服务器编号 [" + sipId + "] 加锁失败，请稍后重试");
                }
                if (!locked) {
                    throw BizException.wrap(
                            "SIP 服务器编号 [" + sipId + "] 正在被另一个请求占用，请稍后重试");
                }
                acquired.add(lockKey);
            }
            return action.get();
        } finally {
            for (int index = acquired.size() - 1; index >= 0; index--) {
                CacheKey key = acquired.get(index);
                try {
                    if (!distributedLock.releaseLock(key.getKey())) {
                        log.warn("SIP 编号占用锁释放被拒绝，等待租期到期: key={}", key.getKey());
                    }
                } catch (RuntimeException releaseFailure) {
                    log.warn("SIP 编号占用锁释放失败，等待租期到期: key={}, errorType={}",
                            key.getKey(), releaseFailure.getClass().getSimpleName());
                }
            }
        }
    }

    /**
     * 取当前租户。
     *
     * <p>只要租户，不取组织——理由见类注释。</p>
     */
    private long requireTenantId() {
        Long tenantId = ContextUtil.getTenantId();
        if (tenantId == null || tenantId <= 0L) {
            log.warn("SIP 配置写入缺少租户上下文: tenantId={}", tenantId);
            throw BizException.wrap("当前请求缺少租户上下文，无法写入 SIP 配置");
        }
        return tenantId;
    }

    /** 目标行必须存在且 id 匹配。租户隔离由数据源保证，这里不比对组织。 */
    private void requireExists(VideoSipConfig config, Long expectedId) {
        if (config == null || !Objects.equals(expectedId, config.getId())) {
            throw BizException.wrap("SIP 配置不存在: id=" + expectedId);
        }
    }

    private void requireSipId(String sipId) {
        if (sipId == null || !sipId.matches("\\d{20}")) {
            throw BizException.wrap("SIP 服务器编号必须为 20 位数字");
        }
    }
}
