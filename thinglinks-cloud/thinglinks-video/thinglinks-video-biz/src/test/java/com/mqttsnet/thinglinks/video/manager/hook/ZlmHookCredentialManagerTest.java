package com.mqttsnet.thinglinks.video.manager.hook;

import com.mqttsnet.thinglinks.video.cache.ZlmHookCredentialCacheVO;
import com.mqttsnet.thinglinks.video.enumeration.hook.ZlmHookCredentialStatus;
import com.mqttsnet.thinglinks.video.service.support.ZlmHookTokenService;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ZlmHookCredentialManagerTest {

    private static final String MEDIA = "zlm-a@41";
    private static final long TENANT = 41L;
    private static final long ORG = 4101L;
    private static final String TOKEN_A =
            "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    private static final String TOKEN_B =
            "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";

    @Test
    void pendingRejectsAuthenticationAndActivationMakesTheExactOwnerActive() {
        InMemoryStore store = new InMemoryStore();
        ZlmHookCredentialManager manager = manager(store);

        ZlmHookCredentialCacheVO pending = manager.putPending(MEDIA, TENANT, ORG, TOKEN_A);
        assertEquals(ZlmHookCredentialStatus.PENDING, pending.getStatus());
        assertTrue(manager.authenticateActive(MEDIA, TOKEN_A).isEmpty());

        assertTrue(manager.activate(MEDIA, TENANT, ORG, TOKEN_A));
        ZlmHookCredentialCacheVO active = manager.authenticateActive(MEDIA, TOKEN_A).orElseThrow();
        assertEquals(ZlmHookCredentialStatus.ACTIVE, active.getStatus());
        assertEquals(TENANT, active.getTenantId());
        assertEquals(ORG, active.getCreatedOrgId());
        assertEquals(2000L, active.getUpdatedAt());
        assertTrue(manager.authenticateActive(MEDIA, TOKEN_B).isEmpty());
        assertTrue(manager.authenticateActive("zlm-other@41", TOKEN_A).isEmpty());
    }

    @Test
    void activationRejectsWrongNodeTenantAndTokenWithoutMutation() {
        InMemoryStore store = new InMemoryStore();
        ZlmHookCredentialManager manager = manager(store);
        manager.putPending(MEDIA, TENANT, ORG, TOKEN_A);

        assertFalse(manager.activate("zlm-b@41", TENANT, ORG, TOKEN_A));
        assertThrows(IllegalArgumentException.class,
                () -> manager.activate(MEDIA, TENANT + 1, ORG, TOKEN_A));
        assertFalse(manager.activate(MEDIA, TENANT, ORG + 1, TOKEN_A));
        assertFalse(manager.activate(MEDIA, TENANT, ORG, TOKEN_B));

        assertEquals(ZlmHookCredentialStatus.PENDING, manager.get(MEDIA).getStatus());
    }

    @Test
    void rotatingTheTokenImmediatelyInvalidatesTheOldTokenAndOldActivationOwner() {
        InMemoryStore store = new InMemoryStore();
        ZlmHookCredentialManager manager = manager(store);
        manager.putPending(MEDIA, TENANT, ORG, TOKEN_A);
        assertTrue(manager.activate(MEDIA, TENANT, ORG, TOKEN_A));
        assertTrue(manager.authenticateActive(MEDIA, TOKEN_A).isPresent());

        manager.putPending(MEDIA, TENANT, ORG, TOKEN_B);

        assertTrue(manager.authenticateActive(MEDIA, TOKEN_A).isEmpty());
        assertTrue(manager.authenticateActive(MEDIA, TOKEN_B).isEmpty(),
                "the new token stays rejected until configuration activation");
        assertFalse(manager.activate(MEDIA, TENANT, ORG, TOKEN_A));
        assertTrue(manager.activate(MEDIA, TENANT, ORG, TOKEN_B));
        assertTrue(manager.authenticateActive(MEDIA, TOKEN_B).isPresent());
    }

    @Test
    void concurrentRotationWinsTheActivationCasAndCannotBeResurrectedByTheOldOwner() {
        RotatingCasStore store = new RotatingCasStore();
        ZlmHookCredentialManager manager = manager(store);
        manager.putPending(MEDIA, TENANT, ORG, TOKEN_A);

        assertFalse(manager.activate(MEDIA, TENANT, ORG, TOKEN_A));

        ZlmHookCredentialCacheVO current = manager.get(MEDIA);
        assertEquals(new ZlmHookTokenService().deriveVerifier(TOKEN_B),
                current.getHookTokenVerifier());
        assertEquals(ZlmHookCredentialStatus.PENDING, current.getStatus());
    }

    @Test
    void revokeRequiresTheExactOwnerAndIsIdempotentAfterDeletion() {
        InMemoryStore store = new InMemoryStore();
        ZlmHookCredentialManager manager = manager(store);
        manager.putPending(MEDIA, TENANT, ORG, TOKEN_A);

        assertThrows(IllegalArgumentException.class,
                () -> manager.revoke(MEDIA, TENANT + 1, ORG, TOKEN_A));
        assertFalse(manager.revoke(MEDIA, TENANT, ORG, TOKEN_B));
        assertTrue(manager.revoke(MEDIA, TENANT, ORG, TOKEN_A));
        assertTrue(manager.revoke(MEDIA, TENANT, ORG, TOKEN_A));
        assertNull(manager.get(MEDIA));
    }

    @Test
    void getStrictlyRejectsCorruptUnexpectedAndFieldMismatchedPayloads() {
        InMemoryStore store = new InMemoryStore();
        ZlmHookCredentialManager manager = manager(store);

        store.forcePutRaw(MEDIA, "not-json");
        assertThrows(IllegalStateException.class, () -> manager.get(MEDIA));

        store.forcePutRaw(MEDIA, validJson("other-media@41", TOKEN_A)
                .replace("}", ",\"secret\":\"must-not-be-here\"}"));
        assertThrows(IllegalStateException.class, () -> manager.get(MEDIA));

        store.forcePutRaw(MEDIA, validJson("other-media@41", TOKEN_A));
        assertThrows(IllegalStateException.class, () -> manager.get(MEDIA));

        for (String invalid : new String[]{
                validJson(MEDIA, TOKEN_A).replace("\"tenantId\":41", "\"tenantId\":\"41\""),
                validJson(MEDIA, TOKEN_A).replace(
                        verifier(TOKEN_A), verifier(TOKEN_A).toUpperCase()),
                validJson(MEDIA, TOKEN_A).replace("\"PENDING\"", "\"UNKNOWN\""),
                validJson(MEDIA, TOKEN_A).replace("\"updatedAt\":1000", "\"updatedAt\":0")}) {
            store.forcePutRaw(MEDIA, invalid);
            assertThrows(IllegalStateException.class, () -> manager.get(MEDIA));
        }

        // createdOrgId 不参与任何判断：0 与缺省都是合法取值。
        // 早期从空上下文写入的凭据存的就是 0，按正数校验会把它判成"缓存损坏"，
        // 表现为心跳每轮抛 IllegalStateException、hook 配置永远下发不下去。
        store.forcePutRaw(MEDIA,
                validJson(MEDIA, TOKEN_A).replace("\"createdOrgId\":4101", "\"createdOrgId\":0"));
        assertEquals(0L, manager.get(MEDIA).getCreatedOrgId());

        store.forcePutRaw(MEDIA,
                validJson(MEDIA, TOKEN_A).replace("\"createdOrgId\":4101", "\"createdOrgId\":null"));
        assertNull(manager.get(MEDIA).getCreatedOrgId());
    }

    @Test
    void redisFailuresPropagateInsteadOfBecomingAuthenticationOrSuccessResults() {
        ZlmHookCredentialManager manager = manager(new ThrowingStore());

        assertThrows(IllegalStateException.class, () -> manager.putPending(MEDIA, TENANT, ORG, TOKEN_A));
        assertThrows(IllegalStateException.class, () -> manager.get(MEDIA));
        assertThrows(IllegalStateException.class, () -> manager.activate(MEDIA, TENANT, ORG, TOKEN_A));
        assertThrows(IllegalStateException.class, () -> manager.revoke(MEDIA, TENANT, ORG, TOKEN_A));
    }

    @Test
    void pendingWritePreservesTheExistingTenantOwner() {
        InMemoryStore store = new InMemoryStore();
        ZlmHookCredentialManager manager = manager(store);
        manager.putPending(MEDIA, TENANT, ORG, TOKEN_A);

        assertThrows(IllegalArgumentException.class,
                () -> manager.putPending(MEDIA, TENANT + 1, ORG, TOKEN_B));

        ZlmHookCredentialCacheVO current = manager.get(MEDIA);
        assertEquals(TENANT, current.getTenantId());
        assertEquals(ORG, current.getCreatedOrgId());
        assertEquals(verifier(TOKEN_A), current.getHookTokenVerifier());
    }

    @Test
    void pendingWriteFromAnotherOrganizationCannotTakeOverTheMediaField() {
        // 同租户的另一个组织不能顶掉别人的凭据。tenantId 已被 media 后缀锁死，只比到租户的话
        // 这一步会成功，覆盖者就能用自己的 token 接管该节点的 Hook 鉴权。
        InMemoryStore store = new InMemoryStore();
        ZlmHookCredentialManager manager = manager(store);
        manager.putPending(MEDIA, TENANT, ORG, TOKEN_A);

        assertThrows(IllegalStateException.class,
                () -> manager.putPending(MEDIA, TENANT, ORG + 1, TOKEN_B));
        assertFalse(manager.activate(MEDIA, TENANT, ORG + 1, TOKEN_A));
        assertFalse(manager.revoke(MEDIA, TENANT, ORG + 1, TOKEN_A));

        ZlmHookCredentialCacheVO current = manager.get(MEDIA);
        assertEquals(ORG, current.getCreatedOrgId());
        assertEquals(verifier(TOKEN_A), current.getHookTokenVerifier());
        assertEquals(ZlmHookCredentialStatus.PENDING, current.getStatus());
    }

    @Test
    void missingAndNonPositiveOrganizationAreOneEmptyOwnerButNeverAWildcard() {
        // 无组织账号建的节点 createdOrgId 为 null，历史数据里可能是 0：两者必须算同一个属主，
        // 否则轮换会误判 owner mismatch。但空属主不是通配符——匹配了真实组织就等于
        // 让一个无组织的调用方接管任何节点。
        InMemoryStore store = new InMemoryStore();
        ZlmHookCredentialManager manager = manager(store);
        manager.putPending(MEDIA, TENANT, null, TOKEN_A);

        assertTrue(manager.activate(MEDIA, TENANT, 0L, TOKEN_A));
        manager.putPending(MEDIA, TENANT, 0L, TOKEN_B);
        assertTrue(manager.activate(MEDIA, TENANT, null, TOKEN_B));

        assertThrows(IllegalStateException.class,
                () -> manager.putPending(MEDIA, TENANT, ORG, TOKEN_A));
        assertFalse(manager.activate(MEDIA, TENANT, ORG, TOKEN_B));
        assertTrue(manager.revoke(MEDIA, TENANT, null, TOKEN_B));
    }

    @Test
    void appliedThenTimedOutPendingWriteIsConfirmedByReread() {
        AppliedThenTimeoutStore store = new AppliedThenTimeoutStore();
        ZlmHookCredentialManager manager = manager(store);

        ZlmHookCredentialCacheVO pending = manager.putPending(MEDIA, TENANT, ORG, TOKEN_A);

        assertEquals(verifier(TOKEN_A), pending.getHookTokenVerifier());
        assertEquals(verifier(TOKEN_A), manager.get(MEDIA).getHookTokenVerifier());
    }

    @Test
    void nullCreatedOrgIdIsAcceptedAndRoundTrips() {
        // 没有组织归属的账号（如内置超管）建的节点，createdOrgId 就是空的，不应卡住凭据写入
        InMemoryStore store = new InMemoryStore();
        ZlmHookCredentialManager manager = manager(store);

        ZlmHookCredentialCacheVO pending = manager.putPending(MEDIA, TENANT, null, TOKEN_A);

        assertNull(pending.getCreatedOrgId());
        assertNull(manager.get(MEDIA).getCreatedOrgId());
        assertTrue(manager.activate(MEDIA, TENANT, null, TOKEN_A));
        assertTrue(manager.revoke(MEDIA, TENANT, null, TOKEN_A));
    }

    @Test
    void allPublicWriteInputsFailBeforeStoreAccessWhenIdentityIsInvalid() {
        InMemoryStore store = new InMemoryStore();
        ZlmHookCredentialManager manager = manager(store);

        assertThrows(IllegalArgumentException.class,
                () -> manager.putPending(" zlm-a", TENANT, ORG, TOKEN_A));
        assertThrows(IllegalArgumentException.class,
                () -> manager.putPending(MEDIA, 0L, ORG, TOKEN_A));
        assertThrows(IllegalArgumentException.class,
                () -> manager.putPending(MEDIA, TENANT, ORG, TOKEN_A.toUpperCase()));
        assertThrows(IllegalArgumentException.class,
                () -> manager.putPending("x".repeat(253) + "@41", TENANT, ORG, TOKEN_A));
        assertThrows(IllegalArgumentException.class,
                () -> manager.putPending("节点@41", TENANT, ORG, TOKEN_A));
        assertThrows(IllegalArgumentException.class,
                () -> manager.putPending("zlm-a@42", TENANT, ORG, TOKEN_A));
        assertThrows(IllegalArgumentException.class,
                () -> manager.authenticateActive("zlm-a@01", TOKEN_A));
        assertThrows(IllegalArgumentException.class,
                () -> manager.get("zlm a@41"));
        assertEquals(0, store.calls);
    }

    private static ZlmHookCredentialManager manager(ZlmHookCredentialManager.Store store) {
        return new ZlmHookCredentialManager(store, new ZlmHookTokenService(), new SequenceClock());
    }

    private static String validJson(String media, String token) {
        return "{\"mediaIdentification\":\"" + media + "\","
                + "\"tenantId\":41,\"createdOrgId\":4101,"
                + "\"hookTokenVerifier\":\"" + verifier(token) + "\","
                + "\"status\":\"PENDING\",\"updatedAt\":1000}";
    }

    private static String verifier(String token) {
        return new ZlmHookTokenService().deriveVerifier(token);
    }

    private static final class SequenceClock implements ZlmHookCredentialManager.Clock {
        private long now;

        @Override
        public long millis() {
            now += 1000L;
            return now;
        }
    }

    private static class InMemoryStore implements ZlmHookCredentialManager.Store {
        private final Map<String, String> entries = new LinkedHashMap<>();
        private int calls;

        @Override
        public synchronized String getRaw(String mediaIdentification) {
            calls++;
            return entries.get(mediaIdentification);
        }

        synchronized void forcePutRaw(String mediaIdentification, String value) {
            entries.put(mediaIdentification, value);
        }

        @Override
        public synchronized boolean compareAndSetRaw(String mediaIdentification,
                                                     String expected, String replacement) {
            calls++;
            if (!java.util.Objects.equals(expected, entries.get(mediaIdentification))) {
                return false;
            }
            entries.put(mediaIdentification, replacement);
            return true;
        }

        @Override
        public synchronized boolean compareAndDeleteRaw(String mediaIdentification, String expected) {
            calls++;
            if (!java.util.Objects.equals(expected, entries.get(mediaIdentification))) {
                return false;
            }
            entries.remove(mediaIdentification);
            return true;
        }

    }

    private static final class ThrowingStore implements ZlmHookCredentialManager.Store {
        private IllegalStateException failure() {
            return new IllegalStateException("redis unavailable");
        }

        @Override
        public String getRaw(String mediaIdentification) {
            throw failure();
        }

        @Override
        public boolean compareAndSetRaw(String mediaIdentification,
                                       String expected, String replacement) {
            throw failure();
        }

        @Override
        public boolean compareAndDeleteRaw(String mediaIdentification, String expected) {
            throw failure();
        }

    }

    private static final class RotatingCasStore extends InMemoryStore {
        private boolean rotated;

        @Override
        public synchronized boolean compareAndSetRaw(String mediaIdentification,
                                                     String expected,
                                                     String replacement) {
            if (!rotated && replacement.contains("\"status\":\"ACTIVE\"")) {
                rotated = true;
                forcePutRaw(mediaIdentification, validJson(mediaIdentification, TOKEN_B));
                return false;
            }
            return super.compareAndSetRaw(mediaIdentification, expected, replacement);
        }
    }

    private static final class AppliedThenTimeoutStore extends InMemoryStore {
        private boolean first = true;

        @Override
        public synchronized boolean compareAndSetRaw(String mediaIdentification,
                                                     String expected,
                                                     String replacement) {
            boolean applied = super.compareAndSetRaw(mediaIdentification, expected, replacement);
            if (first && applied) {
                first = false;
                throw new IllegalStateException("synthetic timeout after apply");
            }
            return applied;
        }
    }
}
