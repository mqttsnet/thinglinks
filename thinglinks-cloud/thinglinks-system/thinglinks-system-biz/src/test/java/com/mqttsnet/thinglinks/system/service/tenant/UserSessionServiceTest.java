package com.mqttsnet.thinglinks.system.service.tenant;

import com.mqttsnet.basic.cache.repository.impl.CaffeineOpsImpl;
import com.mqttsnet.basic.exception.UnauthorizedException;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.*;

class UserSessionServiceTest {
    private final UserSessionService sessions = new UserSessionService(new CaffeineOpsImpl());

    @Test
    void refreshAndTenantSwitchShareOneRotation() throws Exception {
        String access = UUID.randomUUID().toString();
        String grant = sessions.saveGrant("payload", access, UUID.randomUUID().toString(), 300);
        assertEquals("payload", sessions.inspect(grant));
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            Callable<Boolean> refresh = () -> attempt(start, () -> sessions.consume(grant));
            Callable<Boolean> switchTenant = () -> attempt(start, () -> sessions.rotateForSwitch(access));
            var first = executor.submit(refresh);
            var second = executor.submit(switchTenant);
            start.countDown();
            assertNotEquals(first.get(), second.get());
        }
        assertThrows(UnauthorizedException.class, () -> sessions.inspect(grant));
    }

    private boolean attempt(CountDownLatch start, Runnable rotation) throws InterruptedException {
        start.await();
        try {
            rotation.run();
            return true;
        } catch (UnauthorizedException e) {
            return false;
        }
    }

    @Test
    void revocationFollowsOneDeviceAcrossRotation() {
        Long user = 1234567L;
        String version = sessions.accountVersion(user);
        String family = UUID.randomUUID().toString();
        String other = UUID.randomUUID().toString();
        String first = UUID.randomUUID().toString();
        sessions.saveGrant("first", first, family, 300);
        sessions.saveGrant("next", UUID.randomUUID().toString(), family, 300);
        sessions.revokeToken(first, false);
        assertFalse(sessions.isCurrent(user, version, family));
        assertTrue(sessions.isCurrent(user, version, other));

        sessions.revokeUser(user, true);
        assertFalse(sessions.isCurrent(user, version, other));
    }

    @Test
    void frameworkDeviceLimitDiscardsOnlyTheReplacedDevicesGrant() {
        String access = UUID.randomUUID().toString();
        String grant = sessions.saveGrant("old", access, UUID.randomUUID().toString(), 300);
        String other = sessions.saveGrant("other", UUID.randomUUID().toString(), UUID.randomUUID().toString(), 300);
        sessions.doReplaced(cn.dev33.satoken.stp.StpUtil.TYPE, 5L, access);
        assertThrows(UnauthorizedException.class, () -> sessions.inspect(grant));
        assertEquals("other", sessions.inspect(other));
    }

    @Test
    void expiredAndPreMigrationGrantsRequireLogin() {
        for (String invalid : List.of("old-grant", UUID.randomUUID().toString())) {
            assertThrows(UnauthorizedException.class, () -> sessions.inspect(invalid));
        }
    }
}
