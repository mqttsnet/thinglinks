package com.mqttsnet.thinglinks.cache.helper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;

import com.mqttsnet.basic.cache.repository.CachePlusOps;
import com.mqttsnet.basic.cache.utils.CachePlusUtil;
import com.mqttsnet.thinglinks.cache.device.DeviceAclRuleCacheService;
import com.mqttsnet.thinglinks.cache.device.DeviceCacheService;
import com.mqttsnet.thinglinks.cache.product.ProductCacheService;
import com.mqttsnet.thinglinks.cache.product.ProductModelCacheService;
import com.mqttsnet.thinglinks.cache.vo.product.ProductModelCacheVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("物模型一级本地缓存")
class LinkCacheDataHelperProductModelL1Test {

    private static final String PRODUCT = "product-1";
    private static final String VERSION = "v1";

    private final CachePlusOps cachePlusOps = mock(CachePlusOps.class);
    private final CachePlusUtil cachePlusOpsUtil = mock(CachePlusUtil.class);
    private final ProductModelCacheService productModelCacheService = mock(ProductModelCacheService.class);

    private final LinkCacheDataHelper helper = new LinkCacheDataHelper(
        cachePlusOps,
        cachePlusOpsUtil,
        mock(DeviceCacheService.class),
        productModelCacheService,
        mock(ProductCacheService.class),
        mock(DeviceAclRuleCacheService.class));

    @Test
    @DisplayName("命中本地缓存后不再读 Redis")
    void repeatedResolveReadsRedisOnce() {
        ProductModelCacheVO model = model();
        stubRedis(Optional.of(model));

        assertThat(helper.resolveProductModelByVersionNo(PRODUCT, VERSION)).contains(model);
        assertThat(helper.resolveProductModelByVersionNo(PRODUCT, VERSION)).contains(model);
        assertThat(helper.resolveProductModelByVersionNo(PRODUCT, VERSION)).contains(model);

        // 三次调用只回源一次:这正是本层要消除的每条上报一次 Redis 往返 + 完整对象图反序列化
        verify(cachePlusOpsUtil, times(1))
            .getOrLoad(any(), any(), eq(ProductModelCacheVO.class), anyBoolean());
        assertThat(helper.productModelL1Stats().hitCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("空结果不写入本地缓存，随后发布的快照能立即被读到")
    void emptyResultIsNotCached() {
        when(cachePlusOpsUtil.getOrLoad(any(), any(), eq(ProductModelCacheVO.class), anyBoolean()))
            .thenReturn(Optional.empty());

        assertThat(helper.resolveProductModelByVersionNo(PRODUCT, VERSION)).isEmpty();

        // 模型随后发布:若上一次的空值被缓存，这里就会一直读不到
        ProductModelCacheVO published = model();
        stubRedis(Optional.of(published));
        assertThat(helper.resolveProductModelByVersionNo(PRODUCT, VERSION)).contains(published);

        verify(cachePlusOpsUtil, times(2))
            .getOrLoad(any(), any(), eq(ProductModelCacheVO.class), anyBoolean());
    }

    @Test
    @DisplayName("删除版本缓存会同步失效本地缓存")
    void deleteInvalidatesLocalCache() {
        stubRedis(Optional.of(model()));
        helper.resolveProductModelByVersionNo(PRODUCT, VERSION);

        helper.deleteProductModelCacheVOByVersionNo(PRODUCT, VERSION);

        helper.resolveProductModelByVersionNo(PRODUCT, VERSION);
        verify(cachePlusOpsUtil, times(2))
            .getOrLoad(any(), any(), eq(ProductModelCacheVO.class), anyBoolean());
    }

    @Test
    @DisplayName("不同版本各自独立缓存，不会串版本")
    void differentVersionsAreCachedSeparately() {
        ProductModelCacheVO v1 = model();
        ProductModelCacheVO v2 = model();
        when(cachePlusOpsUtil.getOrLoad(any(), any(), eq(ProductModelCacheVO.class), anyBoolean()))
            .thenReturn(Optional.of(v1), Optional.of(v2));

        assertThat(helper.resolveProductModelByVersionNo(PRODUCT, "v1")).contains(v1);
        assertThat(helper.resolveProductModelByVersionNo(PRODUCT, "v2")).contains(v2);
        // 灰度场景下同一产品会同时在用多个版本，key 必须带版本号
        assertThat(helper.resolveProductModelByVersionNo(PRODUCT, "v1")).contains(v1);
        assertThat(helper.resolveProductModelByVersionNo(PRODUCT, "v2")).contains(v2);

        verify(cachePlusOpsUtil, times(2))
            .getOrLoad(any(), any(), eq(ProductModelCacheVO.class), anyBoolean());
    }

    private void stubRedis(Optional<ProductModelCacheVO> result) {
        when(cachePlusOpsUtil.getOrLoad(any(), any(), eq(ProductModelCacheVO.class), anyBoolean()))
            .thenReturn(result);
    }

    private static ProductModelCacheVO model() {
        ProductModelCacheVO vo = new ProductModelCacheVO();
        vo.setProductIdentification(PRODUCT);
        vo.setActiveVersionNo(VERSION);
        return vo;
    }
}
