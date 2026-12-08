package com.mqttsnet.thinglinks.mqs.transform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Collections;

import com.mqttsnet.basic.cache.repository.CachePlusOps;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.thinglinks.cache.helper.LinkCacheDataHelper;
import com.mqttsnet.thinglinks.cache.vo.device.DeviceCacheVO;
import com.mqttsnet.thinglinks.entity.device.CommonDeviceEvent;
import com.mqttsnet.thinglinks.product.enumeration.ProtocolTypeEnum;
import com.mqttsnet.thinglinks.rule.facade.RuleOpenInnerFacade;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

@DisplayName("MQS 设备上行前置转换")
class InboundScriptTransformerTest {

    private final CachePlusOps cachePlusOps = org.mockito.Mockito.mock(CachePlusOps.class);
    private final LinkCacheDataHelper linkCacheDataHelper = org.mockito.Mockito.mock(LinkCacheDataHelper.class);
    private final RuleOpenInnerFacade ruleOpenInnerFacade = org.mockito.Mockito.mock(RuleOpenInnerFacade.class);
    private final ScriptBindingAssembler bindingAssembler = org.mockito.Mockito.mock(ScriptBindingAssembler.class);

    private InboundScriptTransformer transformer;

    @BeforeEach
    void setUp() {
        transformer = new InboundScriptTransformer(
            cachePlusOps, linkCacheDataHelper, ruleOpenInnerFacade, bindingAssembler);
        when(cachePlusOps.hGetAll(any(CacheKey.class))).thenReturn(Collections.emptyMap());
    }

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
    }

    @Test
    @DisplayName("空脚本桶在 TTL 内只查询一次 Redis")
    void emptyScriptBucketIsCachedWithinTtl() {
        ContextUtil.setTenantId(1L);
        CommonDeviceEvent event = event();

        transformer.resolveEventSource(event);
        transformer.resolveEventSource(event);

        verify(cachePlusOps, times(1)).hGetAll(any(CacheKey.class));
    }

    @Test
    @DisplayName("空脚本桶缓存按租户隔离")
    void emptyScriptBucketCacheIsTenantScoped() {
        CommonDeviceEvent event = event();

        ContextUtil.setTenantId(1L);
        transformer.resolveEventSource(event);
        ContextUtil.remove();
        ContextUtil.setTenantId(2L);
        transformer.resolveEventSource(event);

        ArgumentCaptor<CacheKey> keyCaptor = ArgumentCaptor.forClass(CacheKey.class);
        verify(cachePlusOps, times(2)).hGetAll(keyCaptor.capture());
        assertThat(keyCaptor.getAllValues())
            .extracting(CacheKey::getKey)
            .doesNotHaveDuplicates();
    }

    private static CommonDeviceEvent event() {
        DeviceCacheVO device = DeviceCacheVO.builder()
            .boundProductVersionNo("v1")
            .build();
        return CommonDeviceEvent.builder()
            .protocolType(ProtocolTypeEnum.MQTT)
            .clientId("client-1")
            .deviceIdentification("device-1")
            .productIdentification("product-1")
            .topic("/v1/devices/device-1/datas")
            .deviceCache(device)
            .build();
    }
}
