package com.mqttsnet.thinglinks.video.service.device.impl;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import cn.hutool.core.util.StrUtil;
import com.baomidou.dynamic.datasource.annotation.DS;
import com.mqttsnet.basic.base.service.impl.SuperServiceImpl;
import com.mqttsnet.basic.cache.lock.DistributedLock;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.database.mybatis.conditions.query.QueryWrap;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.basic.utils.BeanPlusUtil;
import com.mqttsnet.thinglinks.common.constant.DsConstant;
import com.mqttsnet.thinglinks.common.lock.video.VideoLockKeyBuilder;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfigCacheVO;
import com.mqttsnet.thinglinks.video.entity.device.VideoSipConfig;
import com.mqttsnet.thinglinks.video.utils.IpWhitelistMatcher;
import com.mqttsnet.thinglinks.video.manager.device.VideoSipConfigManager;
import com.mqttsnet.thinglinks.video.service.device.VideoSipConfigService;
import com.mqttsnet.thinglinks.video.vo.save.device.VideoSipConfigSaveVO;
import com.mqttsnet.thinglinks.video.vo.update.device.VideoSipConfigUpdateVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Description:
 * 租户 SIP 配置业务实现。
 * <p>
 * 核心职责: CRUD + Redis 缓存刷新 + sipId 唯一校验。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-04-10
 */
@DS(DsConstant.BASE_TENANT)
@Slf4j
@RequiredArgsConstructor
@Service
public class VideoSipConfigServiceImpl extends SuperServiceImpl<VideoSipConfigManager, Long, VideoSipConfig> implements VideoSipConfigService {

    private static final int CACHE_LOCK_RETRY_TIMES = 60;
    private static final long CACHE_LOCK_RETRY_SLEEP_MILLIS = 50L;

    @Autowired
    private DistributedLock distributedLock;

    @Override
    public List<VideoSipConfig> listEnabled() {
        return superManager.listEnabled();
    }


    @Override
    public void refreshTenantCache(Long tenantId) {
        if (tenantId == null || tenantId <= 0
            || !Objects.equals(tenantId, ContextUtil.getTenantId())
            || !Objects.equals(tenantId, ContextUtil.getBasePoolNameHeader())) {
            throw BizException.wrap("SIP cache refresh tenant must match the selected tenant datasource");
        }
        CacheKey lockKey = VideoLockKeyBuilder.forSipTenantConfigCacheRefresh();
        boolean locked = distributedLock.lock(lockKey.getKey(), lockKey.getExpire().toMillis(),
            CACHE_LOCK_RETRY_TIMES, CACHE_LOCK_RETRY_SLEEP_MILLIS);
        if (!locked) {
            throw BizException.wrap("SIP cache refresh lock unavailable");
        }

        RuntimeException actionFailure = null;
        try {
            refreshTenantCacheLocked(tenantId);
        } catch (RuntimeException failure) {
            actionFailure = failure;
            throw failure;
        } finally {
            try {
                boolean released = distributedLock.releaseLock(lockKey.getKey());
                if (!released) {
                    BizException releaseFailure = BizException.wrap("SIP cache refresh lock release rejected");
                    if (actionFailure == null) {
                        throw releaseFailure;
                    }
                    actionFailure.addSuppressed(releaseFailure);
                }
            } catch (RuntimeException releaseFailure) {
                if (actionFailure == null) {
                    throw releaseFailure;
                }
                actionFailure.addSuppressed(releaseFailure);
            }
        }
    }

    private void refreshTenantCacheLocked(Long tenantId) {
        List<VideoSipConfig> configs = superManager.listEnabledForCacheRefresh();
        Map<String, TenantSipConfigCacheVO> enabled = new LinkedHashMap<>();
        for (VideoSipConfig config : configs == null ? List.<VideoSipConfig>of() : configs) {
            if (StrUtil.isBlank(config.getSipId())) {
                throw BizException.wrap("Enabled SIP cache row is missing sipId");
            }
            TenantSipConfigCacheVO previous = enabled.putIfAbsent(config.getSipId(), buildCacheVO(config, tenantId));
            if (previous != null) {
                throw BizException.wrap("Duplicate enabled SIP ID in tenant cache refresh: " + config.getSipId());
            }
        }

        Map<String, TenantSipConfigCacheVO> existing = superManager.listSipConfigCaches();
        Set<String> enabledIds = enabled.keySet();
        for (String enabledId : enabledIds) {
            TenantSipConfigCacheVO occupied = existing.get(enabledId);
            if (occupied != null && !Objects.equals(tenantId, occupied.getTenantId())) {
                throw BizException.wrap("SIP ID cache ownership is not the current tenant: " + enabledId);
            }
        }
        List<String> staleCurrentTenantFields = new ArrayList<>();
        existing.forEach((field, cached) -> {
            if (cached != null && Objects.equals(tenantId, cached.getTenantId()) && !enabledIds.contains(field)) {
                staleCurrentTenantFields.add(field);
            }
        });

        superManager.removeSipConfigCaches(staleCurrentTenantFields);
        superManager.putSipConfigCaches(enabled);
        log.info("[SIP 缓存] 租户 {} 刷新完成, 配置数={}, 清理失效数={}", tenantId, enabled.size(), staleCurrentTenantFields.size());
    }

    @Override
    public void setDefault(Long id) {
        VideoSipConfig config = superManager.getById(id);
        if (config == null) {
            return;
        }
        // 取消旧默认
        QueryWrap<VideoSipConfig> wrap = new QueryWrap<>();
        wrap.lambda().eq(VideoSipConfig::getIsDefault, 1);
        List<VideoSipConfig> oldDefaults = superManager.list(wrap);
        for (VideoSipConfig old : oldDefaults) {
            old.setIsDefault(0);
            superManager.updateById(old);
        }
        // 设置新默认
        config.setIsDefault(1);
        superManager.updateById(config);
        // 刷 Redis
        refreshTenantCache(ContextUtil.getTenantId());
    }

    @Override
    public boolean isSipIdExists(String sipId) {
        return superManager.existsSipConfigCache(sipId);
    }

    @Override
    public String getDefaultSipId() {
        QueryWrap<VideoSipConfig> wrap = new QueryWrap<>();
        wrap.lambda()
            .eq(VideoSipConfig::getIsDefault, 1)
            .eq(VideoSipConfig::getStatus, 1)
            .last("LIMIT 1");
        VideoSipConfig config = superManager.getOne(wrap);
        return config != null ? config.getSipId() : null;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public VideoSipConfig createClaimed(Long configId, VideoSipConfigSaveVO saveVO) {
        requireTenant();
        if (configId == null || configId <= 0L || saveVO == null) {
            throw BizException.wrap("Claimed SIP config create requires positive id and payload");
        }
        requireValidIpWhitelist(saveVO.getIpWhitelist());
        VideoSipConfig entity = BeanPlusUtil.toBean(saveVO, VideoSipConfig.class);
        entity.setId(configId);
        // created_org_id 必须显式设置，且要与查询侧取的是同一个值。
        // 租户行拦截器在本表的 INSERT 上不会补这一列（插入结果为 null），
        // 而它在 SELECT 时照样拼 `WHERE created_org_id = <当前company>`——
        // 写成 null 的行之后一条也查不出来。
        entity.setCreatedOrgId(ContextUtil.getCurrentCompanyId());
        entity.setDeleted(0);
        if (!superManager.save(entity)) {
            throw BizException.wrap("Claimed SIP config insert failed");
        }
        return entity;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public VideoSipConfig updateClaimed(VideoSipConfigUpdateVO updateVO,
                                        String expectedOldSipId) {
        requireTenant();
        if (updateVO == null || updateVO.getId() == null || updateVO.getId() <= 0L) {
            throw BizException.wrap("Claimed SIP config update requires positive id");
        }
        VideoSipConfig current = superManager.getById(updateVO.getId());
        requireExactTenantRow(current, expectedOldSipId);
        requireValidIpWhitelist(updateVO.getIpWhitelist());
        VideoSipConfig patch = BeanPlusUtil.toBean(updateVO, VideoSipConfig.class);
        if (!superManager.updateById(patch)) {
            throw BizException.wrap("Claimed SIP config update failed");
        }
        VideoSipConfig updated = superManager.getById(updateVO.getId());
        if (updated == null) {
            throw BizException.wrap("Claimed SIP config disappeared after update");
        }
        return updated;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean deleteClaimed(Long configId, String expectedSipId) {
        requireTenant();
        if (configId == null || configId <= 0L) {
            throw BizException.wrap("Claimed SIP config delete requires positive id");
        }
        VideoSipConfig current = superManager.getById(configId);
        requireExactTenantRow(current, expectedSipId);
        if (!superManager.removeById(configId)) {
            throw BizException.wrap("Claimed SIP config delete failed");
        }
        return true;
    }

    /**
     * SIP 接入配置是租户级数据，写入只要求租户上下文。
     *
     * <p>不校验组织：{@code DATASOURCE_COLUMN} 模式下租户隔离已经由数据源完成——
     * 请求会被路由到 {@code thinglinks_base_&#123;tenantId&#125;}，同一个库里的记录天然属于
     * 同一个租户。{@code created_org_id} 是组织级的二级隔离，这张表不需要。</p>
     */
    private void requireTenant() {
        Long tenantId = ContextUtil.getTenantId();
        if (tenantId == null || tenantId <= 0L) {
            throw BizException.wrap("SIP 配置写入缺少租户上下文");
        }
    }

    /**
     * 确认目标行存在且 sipId 与预期一致（防止并发下改到已经被换号的那条）。
     * <p>不比对组织：租户隔离由数据源保证，见 {@link #requireTenant()}。</p>
     */
    private void requireExactTenantRow(VideoSipConfig current, String expectedSipId) {
        if (current == null || !Objects.equals(expectedSipId, current.getSipId())) {
            throw BizException.wrap("SIP 配置不存在，或编号已被其他请求变更");
        }
    }

    private TenantSipConfigCacheVO buildCacheVO(VideoSipConfig config, Long tenantId) {
        return TenantSipConfigCacheVO.builder()
            .tenantId(tenantId)
            .createdOrgId(config.getCreatedOrgId())
            .sipId(config.getSipId())
            .sipDomain(config.getSipDomain())
            .sipPassword(config.getSipPassword())
            .isDefault(config.getIsDefault())
            .registerInterval(config.getRegisterInterval())
            .configName(config.getConfigName())
            .ipWhitelist(config.getIpWhitelist())
            .allowDeviceAutoRegister(config.getAllowDeviceAutoRegister())
            .autoRegisterChannelLimit(config.getAutoRegisterChannelLimit())
            .build();
    }

    /**
     * 白名单写错就等于把设备挡在门外，必须在保存时拦下，不能等设备注册失败才发现。
     * 留空是合法的，表示不启用。
     */
    private void requireValidIpWhitelist(String ipWhitelist) {
        List<String> invalid = IpWhitelistMatcher.invalidEntries(ipWhitelist);
        if (!invalid.isEmpty()) {
            throw BizException.wrap("IP白名单条目非法（需为IP或CIDR网段）: " + String.join(", ", invalid));
        }
    }
}
