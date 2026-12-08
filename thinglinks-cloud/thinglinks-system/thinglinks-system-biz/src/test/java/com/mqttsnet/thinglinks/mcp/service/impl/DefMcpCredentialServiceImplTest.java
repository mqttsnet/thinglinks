package com.mqttsnet.thinglinks.mcp.service.impl;

import cn.hutool.crypto.digest.DigestUtil;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.cache.repository.CacheOps;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.thinglinks.common.cache.tenant.system.McpCredentialIdentityCacheKeyBuilder;
import com.mqttsnet.thinglinks.common.constant.McpConstant;
import com.mqttsnet.thinglinks.mcp.entity.DefMcpCredential;
import com.mqttsnet.thinglinks.mcp.manager.DefMcpCredentialManager;
import com.mqttsnet.thinglinks.mcp.vo.result.DefMcpCredentialIdentityResultVO;
import com.mqttsnet.thinglinks.model.enumeration.base.UserStatusEnum;
import com.mqttsnet.thinglinks.model.vo.result.LoginIdentityResultVO;
import com.mqttsnet.thinglinks.oauth.facade.LoginIdentityFacade;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 凭证校验与身份解析的分支覆盖。
 *
 * <p>这两个方法是网关放行 MCP 请求的唯一依据，且失败分支全部以返回 {@code null} 表达——
 * 少判一个条件不会报错，只会让本该失效的凭证继续可用，因此逐条固定住。
 *
 * @author mqttsnet
 * @date 2026-08-15
 */
class DefMcpCredentialServiceImplTest {

    private static final Long USER_ID = 1452186486253289472L;
    private static final Long TENANT_ID = 1L;
    private static final String PLAIN = McpConstant.CREDENTIAL_PREFIX + "1fqTdkYPYsywrTHMgFlsb9uqDR98";

    private DefMcpCredentialManager manager;
    private LoginIdentityFacade loginIdentityFacade;
    private CacheOps cacheOps;
    private DefMcpCredentialServiceImpl service;

    /**
     * superManager 是 SuperServiceImpl 上的 protected 字段，靠子类赋值注入，省掉反射
     */
    private static final class TestableService extends DefMcpCredentialServiceImpl {
        TestableService(LoginIdentityFacade facade, CacheOps cacheOps, DefMcpCredentialManager manager) {
            super(facade, cacheOps);
            this.superManager = manager;
        }
    }

    @BeforeEach
    void setUp() {
        manager = mock(DefMcpCredentialManager.class);
        loginIdentityFacade = mock(LoginIdentityFacade.class);
        cacheOps = mock(CacheOps.class);
        service = new TestableService(loginIdentityFacade, cacheOps, manager);
    }

    private static DefMcpCredential credential() {
        return DefMcpCredential.builder()
                .userId(USER_ID)
                .tenantId(TENANT_ID)
                .credentialHash(DigestUtil.sha256Hex(PLAIN))
                .credentialCipher(PLAIN)
                .status(Boolean.TRUE)
                .build();
    }

    // ---------- verify ----------

    @Test
    void verifyReturnsCredentialWhenEnabledAndNotExpired() {
        DefMcpCredential expected = credential().setExpireTime(LocalDateTime.now().plusDays(1));
        when(manager.getByHash(DigestUtil.sha256Hex(PLAIN))).thenReturn(expected);

        assertEquals(expected, service.verify(PLAIN));
    }

    @Test
    void verifyTreatsNullExpireTimeAsNeverExpiring() {
        DefMcpCredential expected = credential().setExpireTime(null);
        when(manager.getByHash(anyString())).thenReturn(expected);

        assertNotNull(service.verify(PLAIN));
    }

    @Test
    void verifyRejectsBlankCredentialWithoutTouchingDatabase() {
        assertNull(service.verify(null));
        assertNull(service.verify("  "));
        // 空值不该产生一次哈希查询
        verify(manager, never()).getByHash(anyString());
    }

    /**
     * 前缀不符的一律当作「不是 MCP 凭证」而非「无效凭证」：
     * Authorization 头同时承载前端的 Base64(clientId:clientSecret)，不能拿去查库。
     */
    @Test
    void verifyRejectsForeignPrefixWithoutTouchingDatabase() {
        assertNull(service.verify("Bearer abc123"));
        assertNull(service.verify("sk-1fqTdkYPYsywrTHMgFlsb9uqDR98"));
        verify(manager, never()).getByHash(anyString());
    }

    @Test
    void verifyRejectsUnknownHash() {
        when(manager.getByHash(anyString())).thenReturn(null);

        assertNull(service.verify(PLAIN));
    }

    @Test
    void verifyRejectsDisabledCredential() {
        when(manager.getByHash(anyString())).thenReturn(credential().setStatus(Boolean.FALSE));

        assertNull(service.verify(PLAIN));
    }

    @Test
    void verifyRejectsExpiredCredential() {
        when(manager.getByHash(anyString()))
                .thenReturn(credential().setExpireTime(LocalDateTime.now().minusSeconds(1)));

        assertNull(service.verify(PLAIN));
    }

    // ---------- resolveIdentity ----------

    private static LoginIdentityResultVO normalIdentity() {
        return LoginIdentityResultVO.builder()
                .userId(USER_ID)
                .tenantId(TENANT_ID)
                .employeeId(339843960220418056L)
                .userStatus(UserStatusEnum.NORMAL.getValue())
                .build();
    }

    @Test
    void resolveIdentityMapsAllFieldsWhenStatusNormal() {
        LoginIdentityResultVO identity = normalIdentity()
                .setCurrentCompanyId(11L)
                .setCurrentTopCompanyId(22L)
                .setCurrentDeptId(33L);
        when(loginIdentityFacade.resolve(USER_ID, TENANT_ID)).thenReturn(R.success(identity));

        DefMcpCredentialIdentityResultVO result = service.resolveIdentity(credential());

        assertNotNull(result);
        assertEquals(USER_ID, result.getUserId());
        assertEquals(TENANT_ID, result.getTenantId());
        assertEquals(339843960220418056L, result.getEmployeeId());
        assertEquals(11L, result.getCompanyId());
        assertEquals(22L, result.getTopCompanyId());
        assertEquals(33L, result.getDeptId());
    }

    /**
     * 员工未挂任何组织是常规状态（租户管理员即如此），不能因此拒绝放行。
     */
    @Test
    void resolveIdentityAllowsEmployeeWithoutOrg() {
        when(loginIdentityFacade.resolve(USER_ID, TENANT_ID)).thenReturn(R.success(normalIdentity()));

        DefMcpCredentialIdentityResultVO result = service.resolveIdentity(credential());

        assertNotNull(result);
        assertNull(result.getCompanyId());
        assertNull(result.getDeptId());
    }

    @Test
    void resolveIdentityRejectsWhenRemoteCallFails() {
        when(loginIdentityFacade.resolve(USER_ID, TENANT_ID)).thenReturn(R.timeout());

        assertNull(service.resolveIdentity(credential()));
    }

    /**
     * 降级返回的是「成功但无数据」，若只判 isSuccess 会把它当成合法身份放行
     */
    @Test
    void resolveIdentityRejectsSuccessfulResponseWithoutData() {
        when(loginIdentityFacade.resolve(USER_ID, TENANT_ID)).thenReturn(R.success(null));

        assertNull(service.resolveIdentity(credential()));
    }

    @Test
    void resolveIdentityRejectsAbnormalUserStatus() {
        for (UserStatusEnum status : new UserStatusEnum[]{
                UserStatusEnum.UNBIND_TENANT, UserStatusEnum.TENANT_DISABLE,
                UserStatusEnum.EMPLOYEE_DISABLE, UserStatusEnum.USER_DISABLE}) {
            LoginIdentityResultVO identity = normalIdentity().setUserStatus(status.getValue());
            when(loginIdentityFacade.resolve(USER_ID, TENANT_ID)).thenReturn(R.success(identity));

            assertNull(service.resolveIdentity(credential()), () -> "状态 " + status + " 不应放行");
        }
    }

    /**
     * 禁用要立即生效。只更新库不清缓存的话，被禁用的凭证还能在网关侧继续通行满一个 TTL——
     * 而管理员点「禁用」时的预期就是「现在断」。这条失败时不会有任何异常，只会晚生效，
     * 所以必须由用例钉住。
     */
    @Test
    void updateStatusEvictsIdentityCache() {
        DefMcpCredential credential = credential();
        credential.setId(1L);
        when(manager.getById(1L)).thenReturn(credential);
        when(manager.updateById(credential)).thenReturn(true);
        ContextUtil.setUserId(USER_ID);
        ContextUtil.setTenantId(TENANT_ID);

        try {
            service.updateStatus(1L, Boolean.FALSE);
        } finally {
            ContextUtil.remove();
        }

        ArgumentCaptor<CacheKey> captor = ArgumentCaptor.captor();
        verify(cacheOps).del(captor.capture());
        assertEquals(McpCredentialIdentityCacheKeyBuilder.builder(credential.getCredentialHash()).getKey(),
                captor.getValue().getKey());
    }

    /**
     * 缓存键必须由凭证摘要构成，且明文不得出现在键里——键会进 KEYS、慢日志和监控。
     */
    @Test
    void identityCacheKeyCarriesDigestNotPlaintext() {
        String key = McpCredentialIdentityCacheKeyBuilder.builder(DigestUtil.sha256Hex(PLAIN)).getKey();

        assertTrue(key.contains(DigestUtil.sha256Hex(PLAIN)));
        assertFalse(key.contains(PLAIN), () -> "明文凭证进了缓存键：" + key);
    }
}
