package com.mqttsnet.thinglinks.oauth.granter;

import cn.dev33.satoken.config.SaTokenConfig;
import com.mqttsnet.thinglinks.common.utils.UserSessionVersion;
import cn.dev33.satoken.context.mock.SaTokenContextMockUtil;
import cn.dev33.satoken.stp.StpUtil;
import com.mqttsnet.basic.cache.repository.impl.CaffeineOpsImpl;
import com.mqttsnet.basic.exception.UnauthorizedException;
import com.mqttsnet.thinglinks.model.enumeration.base.UserStatusEnum;
import com.mqttsnet.thinglinks.model.vo.result.LoginIdentityResultVO;
import com.mqttsnet.thinglinks.oauth.service.LoginIdentityService;
import com.mqttsnet.thinglinks.oauth.vo.result.LoginResultVO;
import com.mqttsnet.thinglinks.system.service.tenant.UserSessionService;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RefreshTokenGranterTest {
    @Test
    void renewsOneDeviceAndPreservesAnotherDeviceOfTheSameAccount() {
        var sessions = new UserSessionService(new CaffeineOpsImpl());
        var granter = new RefreshTokenGranter();
        granter.saTokenConfig = new SaTokenConfig().setTimeout(300);
        granter.userSessions = sessions;
        granter.loginIdentityService = mock(LoginIdentityService.class);
        var identity = LoginIdentityResultVO.builder().userId(9811L).tenantId(15L).employeeId(12L).employeeVersion("0")
                .currentCompanyId(27L).userStatus(UserStatusEnum.NORMAL.getValue()).build();
        when(granter.loginIdentityService.resolveForRefresh(9811L, 15L, 27L, null)).thenReturn(identity);

        LoginResultVO first = login(identity, sessions);
        LoginResultVO second = login(identity, sessions);
        assertNotEquals(first.getToken(), second.getToken());
        try {
            var renewed = SaTokenContextMockUtil.setMockContext(() -> granter.refresh(first.getRefreshToken()));
            assertNotEquals(first.getToken(), renewed.getToken());
            assertEquals(15L, renewed.getTenantId());
            assertNull(StpUtil.getLoginIdByToken(first.getToken()));
            assertEquals("9811", StpUtil.getLoginIdByToken(renewed.getToken()));
            assertEquals("9811", StpUtil.getLoginIdByToken(second.getToken()));

            SaTokenContextMockUtil.setMockContext(() -> sessions.revokeToken(renewed.getToken(), false));
            SaTokenContextMockUtil.setMockContext(() -> {
                assertThrows(UnauthorizedException.class, () -> granter.refresh(renewed.getRefreshToken()));
            });
            assertEquals("9811", StpUtil.getLoginIdByToken(second.getToken()));
        } finally {
            SaTokenContextMockUtil.setMockContext(() -> sessions.revokeUser(9811L, false));
        }
    }

    @Test
    void refreshGrantStaysRevokedWhenTheSameEmployeeIsEnabledAgain() {
        var sessions = new UserSessionService(new CaffeineOpsImpl());
        var granter = new RefreshTokenGranter();
        granter.saTokenConfig = new SaTokenConfig().setTimeout(300);
        granter.userSessions = sessions;
        granter.loginIdentityService = mock(LoginIdentityService.class);
        long employeeId = 990218L;
        var identity = LoginIdentityResultVO.builder().userId(9812L).tenantId(16L).employeeId(employeeId)
                .employeeVersion(UserSessionVersion.employee(employeeId)).userStatus(UserStatusEnum.NORMAL.getValue()).build();
        LoginResultVO access = login(identity, sessions);
        try {
            UserSessionVersion.invalidateEmployeesAfterCommit(java.util.List.of(employeeId));
            identity.setEmployeeVersion(UserSessionVersion.employee(employeeId));
            when(granter.loginIdentityService.resolveForRefresh(9812L, 16L, null, null)).thenReturn(identity);
            assertThrows(UnauthorizedException.class, () -> granter.refresh(access.getRefreshToken()));
        } finally {
            SaTokenContextMockUtil.setMockContext(() -> sessions.revokeUser(9812L, false));
        }
    }

    private LoginResultVO login(LoginIdentityResultVO identity, UserSessionService sessions) {
        return SaTokenContextMockUtil.setMockContext(() -> AbstractTokenGranter.issueToken(identity, 300, sessions,
                sessions.accountVersion(identity.getUserId()), UUID.randomUUID().toString()));
    }
}
