package com.mqttsnet.thinglinks.system.facade.impl;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.cache.redis2.CacheResult;
import com.mqttsnet.basic.cache.repository.CacheOps;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.thinglinks.common.constant.McpConstant;
import com.mqttsnet.thinglinks.common.utils.McpCredentialHasher;
import com.mqttsnet.thinglinks.mcp.vo.param.DefMcpCredentialVerifyParamVO;
import com.mqttsnet.thinglinks.mcp.vo.result.DefMcpCredentialIdentityResultVO;
import com.mqttsnet.thinglinks.system.api.DefMcpCredentialApi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 网关侧凭证缓存的行为。
 *
 * <p>这里的每一条失败都不会抛异常，只会安静地退化：缓存键带上 ip 就永远不命中、
 * 远程故障被当成凭证无效就是一串 401、Redis 挂了就整条 MCP 链路瘫掉。
 * 单测是唯一能提前看见这些的地方——运行时它们都只表现为「慢」或「偶发鉴权失败」。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
class DefMcpCredentialFacadeImplTest {

    private static final String PLAIN = McpConstant.CREDENTIAL_PREFIX + "1fqTdkYPYsywrTHMgFlsb9uqDR98";

    private CacheOps cacheOps;
    private DefMcpCredentialApi api;
    private DefMcpCredentialFacadeImpl facade;

    @BeforeEach
    void setUp() throws Exception {
        cacheOps = mock(CacheOps.class);
        api = mock(DefMcpCredentialApi.class);
        facade = new DefMcpCredentialFacadeImpl(cacheOps);
        // defMcpCredentialApi 是 @Lazy 字段注入（网关启动顺序要求），测试里直接写字段
        var field = DefMcpCredentialFacadeImpl.class.getDeclaredField("defMcpCredentialApi");
        field.setAccessible(true);
        field.set(facade, api);
    }

    private static DefMcpCredentialVerifyParamVO param(String ip) {
        return DefMcpCredentialVerifyParamVO.builder().credential(PLAIN).ip(ip).build();
    }

    private static DefMcpCredentialIdentityResultVO identity() {
        return DefMcpCredentialIdentityResultVO.builder()
                .credentialId(1L).userId(2L).tenantId(3L).employeeId(4L).employeeVersion("0").accountVersion("0").build();
    }

    /** 让 cacheOps 表现成「未命中」：直接执行 loader 并把结果原样返回 */
    @SuppressWarnings("unchecked")
    private void cacheMiss() {
        when(cacheOps.get(any(CacheKey.class), any(Function.class), anyBoolean()))
                .thenAnswer(invocation -> {
                    CacheKey key = invocation.getArgument(0);
                    Function<CacheKey, Object> loader = invocation.getArgument(1);
                    return new CacheResult<>(key, loader.apply(key));
                });
    }

    /** 让 cacheOps 表现成「命中」：不执行 loader */
    @SuppressWarnings("unchecked")
    private void cacheHit(DefMcpCredentialIdentityResultVO value) {
        when(cacheOps.get(any(CacheKey.class), any(Function.class), anyBoolean()))
                .thenAnswer(invocation -> new CacheResult<>(invocation.<CacheKey>getArgument(0), value));
    }

    @Test
    void 命中缓存时不再调用远程() {
        cacheHit(identity());

        R<DefMcpCredentialIdentityResultVO> result = facade.verify(param("10.0.0.1"));

        assertNotNull(result.getData());
        assertEquals(3L, result.getData().getTenantId());
        verify(api, never()).verify(any());
    }

    @Test
    void 旧版本缓存会重新校验账号状态() {
        cacheHit(identity().setAccountVersion("previous"));
        when(api.verify(any())).thenReturn(R.success(null));

        assertNull(facade.verify(param(null)).getData());
        verify(api).verify(any());
    }

    @Test
    void changedEmployeeVersionRechecksTheCachedCredential() {
        cacheHit(identity().setEmployeeVersion("previous"));
        when(api.verify(any())).thenReturn(R.success(null));
        assertNull(facade.verify(param(null)).getData());
        verify(api).verify(any());
    }

    @Test
    void 未命中时回源远程并把结果交给缓存写回() {
        cacheMiss();
        when(api.verify(any())).thenReturn(R.success(identity()));

        R<DefMcpCredentialIdentityResultVO> result = facade.verify(param("10.0.0.1"));

        assertNotNull(result.getData());
        verify(api).verify(any());
    }

    /**
     * 缓存键只由凭证摘要决定。带上 ip 的话每个出口 IP 各占一份，而 MCP 客户端的出口 IP
     * 随网络切换变动——缓存看着配好了，命中率却接近 0，表现只是「还是慢」。
     */
    @Test
    void 缓存键不随ip变化且不含明文() {
        cacheHit(identity());
        ArgumentCaptor<CacheKey> captor = ArgumentCaptor.captor();

        facade.verify(param("10.0.0.1"));
        facade.verify(param("192.168.1.1"));
        facade.verify(param(null));

        verify(cacheOps, org.mockito.Mockito.times(3))
                .get(captor.capture(), any(Function.class), anyBoolean());
        String first = captor.getAllValues().get(0).getKey();
        captor.getAllValues().forEach(key ->
                assertEquals(first, key.getKey(), "缓存键随 ip 变了，等于没有缓存"));
        assertFalse(first.contains(PLAIN), () -> "明文凭证进了缓存键：" + first);
        assertEquals(true, first.contains(McpCredentialHasher.hash(PLAIN)));
    }

    /**
     * 远程校验失败必须上抛，由过滤器转成 503。返回 data=null 的话过滤器会报 401，
     * 用户看到的是「凭证失效」，然后去重置一把其实完全有效的凭证。
     */
    @Test
    void 远程校验失败时上抛而不是当成凭证无效() {
        cacheMiss();
        when(api.verify(any())).thenReturn(R.timeout());

        assertThrows(RuntimeException.class, () -> facade.verify(param("10.0.0.1")));
    }

    @Test
    void 远程返回空身份表示凭证无效不抛异常() {
        cacheMiss();
        when(api.verify(any())).thenReturn(R.success(null));

        R<DefMcpCredentialIdentityResultVO> result = facade.verify(param("10.0.0.1"));

        assertNull(result.getData());
    }

    /**
     * Redis 挂了只该让请求变慢，不该让整条 MCP 链路瘫掉——凭证本身还是能校验的。
     */
    @Test
    void 缓存不可用时降级为直连远程() {
        doThrow(new IllegalStateException("redis down"))
                .when(cacheOps).get(any(CacheKey.class), any(Function.class), anyBoolean());
        when(api.verify(any())).thenReturn(R.success(identity()));

        R<DefMcpCredentialIdentityResultVO> result = facade.verify(param("10.0.0.1"));

        assertNotNull(result.getData());
        verify(api).verify(any());
    }

    @Test
    void 空凭证直接判无效不碰缓存也不出网() {
        R<DefMcpCredentialIdentityResultVO> result =
                facade.verify(DefMcpCredentialVerifyParamVO.builder().credential("").build());

        assertNull(result.getData());
        verify(cacheOps, never()).get(any(CacheKey.class), any(Function.class), anyBoolean());
        verify(api, never()).verify(any());
    }
}
