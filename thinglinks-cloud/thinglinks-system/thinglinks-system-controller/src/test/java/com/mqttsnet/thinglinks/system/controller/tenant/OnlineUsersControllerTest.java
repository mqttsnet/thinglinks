package com.mqttsnet.thinglinks.system.controller.tenant;

import com.mqttsnet.thinglinks.oauth.support.OperationsAccess;
import cn.dev33.satoken.context.mock.SaTokenContextMockUtil;
import cn.dev33.satoken.stp.StpUtil;
import cn.dev33.satoken.stp.parameter.SaLoginParameter;
import com.alibaba.fastjson2.JSON;
import com.mqttsnet.basic.base.request.PageParams;
import com.mqttsnet.basic.cache.repository.impl.CaffeineOpsImpl;
import com.mqttsnet.thinglinks.system.service.tenant.DefUserService;
import com.mqttsnet.thinglinks.system.service.tenant.UserSessionService;
import com.mqttsnet.thinglinks.system.vo.query.system.OnlineUsersPageQuery;
import org.junit.jupiter.api.Test;
import org.springframework.beans.DirectFieldAccessor;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

class OnlineUsersControllerTest {
    @Test
    void onlineListAndDetailsReturnOnlyManagementHandlesThatRevokeOneDevice() {
        long userId = 17822L;
        var sessions = new UserSessionService(new CaffeineOpsImpl());
        var controller = new DefUserController(null, sessions, mock(OperationsAccess.class));
        new DirectFieldAccessor(controller).setPropertyValue("superService", mock(DefUserService.class));
        var query = new PageParams<OnlineUsersPageQuery>();
        query.setModel(new OnlineUsersPageQuery());
        String first = login(userId);
        String second = login(userId);
        try {
            var account = StpUtil.getSessionByLoginId(userId, false);
            account.set("extra", "private-account-value");
            account.getTerminalList().get(0).setExtraData(Map.of("extra", "private-terminal-value"));
            account.update();
            var list = controller.onlineUsersPage(query).getData();
            var user = list.getRecords().stream().filter(item -> item.getLoginId() == userId).findFirst().orElseThrow();
            query.getModel().setSessionId(user.getId());
            var devices = controller.getTokenSignList(query).getData();
            assertEquals(2, user.getTerminalList().size());
            assertEquals(2, devices.getRecords().size());

            for (String json : java.util.List.of(JSON.toJSONString(user), JSON.toJSONString(devices))) {
                assertFalse(json.contains(first));
                assertFalse(json.contains(second));
                assertFalse(json.contains("private-"));
                assertFalse(json.contains("dataMap"));
                assertFalse(json.contains("extraData"));
            }
            String handle = UserSessionService.deviceHandle(userId, first);
            var device = devices.getRecords().stream().filter(item -> item.getTokenValue().equals(handle))
                    .findFirst().orElseThrow();
            assertEquals(handle, device.getValue());
            assertEquals("PC", device.getDevice());
            assertNotNull(sessions.findOnlineAccount(account.getId()));
            assertNull(sessions.findOnlineAccount(StpUtil.getStpLogic().splicingKeyTokenSession(second)));

            controller.kickout(null, device.getValue());
            assertNull(StpUtil.getLoginIdByToken(first));
            assertEquals(Long.toString(userId), StpUtil.getLoginIdByToken(second));
        } finally {
            StpUtil.logout(userId);
        }
    }

    @Test
    void legacyTokenParameterRequiresTheSameOperationsPermissionBeforeRevocation() {
        var access = mock(OperationsAccess.class);
        var sessions = mock(UserSessionService.class);
        var controller = new DefUserController(null, sessions, access);
        org.mockito.Mockito.doThrow(com.mqttsnet.basic.exception.ForbiddenException.wrap("无权操作"))
                .when(access).require("tenant:system:online:logout");
        assertThrows(com.mqttsnet.basic.exception.ForbiddenException.class, () -> controller.logout(null, "legacy-token"));
        org.mockito.Mockito.verifyNoInteractions(sessions);
    }

    @Test
    void displayedHandleRevokesTheSameDeviceAfterRefresh() {
        long userId = 17823L;
        var sessions = new UserSessionService(new CaffeineOpsImpl());
        String version = sessions.accountVersion(userId);
        String original = login(userId);
        String family = UUID.randomUUID().toString();
        sessions.saveGrant("previous", original, family, 300);
        String displayedHandle = UserSessionService.deviceHandle(userId, original);
        StpUtil.logoutByTokenValue(original);
        String current = login(userId);
        try {
            sessions.saveGrant("current", current, family, 300);
            sessions.revokeDevice(displayedHandle, false);
            assertNull(StpUtil.getLoginIdByToken(current));
            assertFalse(sessions.isCurrent(userId, version, family));
        } finally {
            StpUtil.logout(userId);
        }
    }

    private String login(long userId) {
        return SaTokenContextMockUtil.setMockContext(() -> {
            StpUtil.login(userId, new SaLoginParameter().setDeviceType("PC").setIsShare(false));
            StpUtil.getTokenSession();
            return StpUtil.getTokenValue();
        });
    }
}
