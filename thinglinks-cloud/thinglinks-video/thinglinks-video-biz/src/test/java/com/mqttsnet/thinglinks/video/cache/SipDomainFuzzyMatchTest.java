package com.mqttsnet.thinglinks.video.cache;

import com.mqttsnet.basic.cache.redis2.CacheResult;
import com.mqttsnet.basic.cache.repository.CachePlusOps;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfigCacheVO;
import com.mqttsnet.thinglinks.video.cache.impl.VideoCacheDataHelperImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * SIP 域模糊匹配必须唯一候选才接受。
 *
 * <p>SIP 域是行政区划码加行业编码，同城两个租户天然会配出相同的十位域。
 * 原实现命中第一个就返回，会按 Hash 的迭代顺序把设备路由到任意一个租户。
 */
@DisplayName("SIP 域模糊匹配")
@ExtendWith(MockitoExtension.class)
class SipDomainFuzzyMatchTest {

    private static final String DEVICE = "34010200491320000001";
    private static final String SHARED_DOMAIN = "3401020049";

    @Test
    @DisplayName("两个租户共用同一 SIP 域时拒绝路由，不任选一个")
    void rejectsWhenTwoTenantsShareTheSameDomain() {
        Map<Object, CacheResult<Object>> entries = new LinkedHashMap<>();
        entries.put("tenant-a-config", entry(config(11L, "34010200492000000001", SHARED_DOMAIN)));
        entries.put("tenant-b-config", entry(config(22L, "34010200492000000002", SHARED_DOMAIN)));

        Optional<TenantSipConfigCacheVO> resolved = helper(entries)
                .resolveSipConfigByFuzzyMatch("34010200492000000009", DEVICE);

        assertTrue(resolved.isEmpty(),
                "同域多候选必须拒绝，否则设备会被路由到 Hash 迭代顺序里的第一个租户");
    }

    @Test
    @DisplayName("域候选唯一时照常命中")
    void resolvesWhenExactlyOneDomainCandidate() {
        Map<Object, CacheResult<Object>> entries = new LinkedHashMap<>();
        entries.put("tenant-a-config", entry(config(11L, "34010200492000000001", SHARED_DOMAIN)));
        entries.put("tenant-b-config", entry(config(22L, "44010200492000000002", "4401020049")));

        Optional<TenantSipConfigCacheVO> resolved = helper(entries)
                .resolveSipConfigByFuzzyMatch("34010200492000000009", DEVICE);

        assertTrue(resolved.isPresent(), "唯一候选应命中");
        assertEquals(11L, resolved.get().getTenantId());
    }

    @Test
    @DisplayName("域冲突时不退回单配置策略")
    void domainConflictDoesNotFallThroughToOtherStrategies() {
        Map<Object, CacheResult<Object>> entries = new LinkedHashMap<>();
        entries.put("tenant-a-config", entry(config(11L, "34010200492000000001", SHARED_DOMAIN)));
        entries.put("tenant-b-config", entry(config(22L, "34010200492000000002", SHARED_DOMAIN)));

        assertTrue(helper(entries).resolveSipConfigByFuzzyMatch(null, DEVICE).isEmpty(),
                "已经确认存在歧义，任何兜底策略都不该再给出结果");
    }

    @Test
    @DisplayName("无域候选但全局只有一个配置时，单配置策略仍然生效")
    void singleConfigStrategyStillApplies() {
        Map<Object, CacheResult<Object>> entries = new LinkedHashMap<>();
        entries.put("tenant-a-config", entry(config(11L, "44010200492000000001", "4401020049")));

        Optional<TenantSipConfigCacheVO> resolved = helper(entries)
                .resolveSipConfigByFuzzyMatch("34010200492000000009", DEVICE);

        assertTrue(resolved.isPresent(), "全局唯一配置不存在跨租户歧义，行为不应被本次改动影响");
        assertEquals(11L, resolved.get().getTenantId());
    }

    @Test
    @DisplayName("缓存为空时返回 empty")
    void emptyCacheResolvesToEmpty() {
        assertTrue(helper(new LinkedHashMap<>())
                .resolveSipConfigByFuzzyMatch("34010200492000000009", DEVICE).isEmpty());
    }

    /** 本用例只走全局 Hash，设备与通道缓存服务不参与，故传 null。 */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static VideoCacheDataHelperImpl helper(Map<Object, CacheResult<Object>> entries) {
        CachePlusOps ops = mock(CachePlusOps.class);
        when(ops.hGetAll(any(CacheKey.class))).thenReturn((Map) entries);
        return new VideoCacheDataHelperImpl(ops, null, null, null);
    }

    private static CacheResult<Object> entry(TenantSipConfigCacheVO vo) {
        return new CacheResult<>("video:sip:tenant-config", vo);
    }

    private static TenantSipConfigCacheVO config(long tenantId, String sipId, String sipDomain) {
        return TenantSipConfigCacheVO.builder()
                .tenantId(tenantId)
                .sipId(sipId)
                .sipDomain(sipDomain)
                .build();
    }
}
