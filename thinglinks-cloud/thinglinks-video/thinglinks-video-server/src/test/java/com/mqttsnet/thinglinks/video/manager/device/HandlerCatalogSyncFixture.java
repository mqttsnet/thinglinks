package com.mqttsnet.thinglinks.video.manager.device;

import com.mqttsnet.basic.context.ContextUtil;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;

/** Minimal real-manager fixture for handler contract tests. */
public final class HandlerCatalogSyncFixture {

    private HandlerCatalogSyncFixture() {
    }

    public static Fixture create(long initialSequence, BooleanSupplier dbCompleted) {
        Store store = new Store(initialSequence, dbCompleted);
        return new Fixture(new CatalogSyncManager(store), store);
    }

    public static final class Fixture {
        private static final long TENANT_ID = 77L;

        private final CatalogSyncManager manager;
        private final Store store;

        private Fixture(CatalogSyncManager manager, Store store) {
            this.manager = manager;
            this.store = store;
        }

        public CatalogSyncManager manager() {
            return manager;
        }

        public String begin(String deviceIdentification) {
            return withTenant(() -> manager.withNewGeneration(
                    deviceIdentification, CatalogSyncManager.Generation::sn));
        }

        public CatalogSyncManager.Metadata metadata(String deviceIdentification) {
            return withTenant(() -> manager.getMetadata(deviceIdentification));
        }

        public void runWithTenant(Runnable action) {
            withTenant(() -> {
                action.run();
                return null;
            });
        }

        public Map<String, Object> persistedFields() {
            return Map.copyOf(store.lastPersistedFields);
        }

        private <T> T withTenant(java.util.function.Supplier<T> action) {
            ContextUtil.setTenantId(TENANT_ID);
            try {
                return action.get();
            } finally {
                ContextUtil.remove();
            }
        }
    }

    private static final class Store implements CatalogSyncManager.Store {
        private final Map<String, CatalogSyncManager.Metadata> metadata = new LinkedHashMap<>();
        private final Map<String, Map<String, Object>> hashes = new LinkedHashMap<>();
        private final Map<String, String> scalars = new LinkedHashMap<>();
        private final BooleanSupplier dbCompleted;
        private final Map<String, Object> lastPersistedFields = new LinkedHashMap<>();
        private long sequence;

        private Store(long initialSequence, BooleanSupplier dbCompleted) {
            this.sequence = initialSequence;
            this.dbCompleted = dbCompleted;
        }

        @Override
        public long incrementPersistent(String key) {
            return ++sequence;
        }

        @Override
        public void putMetadata(String key, CatalogSyncManager.Metadata value, Duration ttl) {
            metadata.put(key, copy(value));
        }

        @Override
        public CatalogSyncManager.Metadata getMetadata(String key) {
            CatalogSyncManager.Metadata value = metadata.get(key);
            return value == null ? null : copy(value);
        }

        @Override
        public CatalogSyncManager.SumNumFreeze freezeSumNum(String key, String expectedSn, int sumNum) {
            CatalogSyncManager.Metadata current = metadata.get(key);
            if (current == null || !expectedSn.equals(current.getCurrentSn())) {
                return CatalogSyncManager.SumNumFreeze.STALE;
            }
            if (current.getSumNum() == null) {
                current.setSumNum(sumNum);
                return CatalogSyncManager.SumNumFreeze.FIRST;
            }
            return current.getSumNum() == sumNum
                    ? CatalogSyncManager.SumNumFreeze.SAME
                    : CatalogSyncManager.SumNumFreeze.CONFLICT;
        }

        @Override
        public boolean tryAcquireGuard(String key, String token, Duration ttl) {
            if (scalars.containsKey(key)) {
                return false;
            }
            scalars.put(key, token);
            return true;
        }

        @Override
        public boolean compareAndRenew(String key, String token, Duration ttl) {
            return token.equals(scalars.get(key));
        }

        @Override
        public boolean compareAndRelease(String key, String token) {
            if (!token.equals(scalars.get(key))) {
                return false;
            }
            scalars.remove(key);
            return true;
        }

        @Override
        public long hashPutBatchAndRefreshAndCount(String key, Map<String, ?> values, Duration ttl) {
            if (!dbCompleted.getAsBoolean()) {
                throw new AssertionError("Catalog Hash was written before DB callback completed");
            }
            Map<String, Object> hash = hashes.computeIfAbsent(key, ignored -> new LinkedHashMap<>());
            values.forEach(hash::put);
            lastPersistedFields.clear();
            lastPersistedFields.putAll(hash);
            return hash.size();
        }

        @Override
        public long hashLength(String key) {
            return hashes.getOrDefault(key, Map.of()).size();
        }

        @Override
        public Set<String> hashFields(String key) {
            return new LinkedHashSet<>(hashes.getOrDefault(key, Map.of()).keySet());
        }

        @Override
        public boolean putIfAbsent(String key, String value, Duration ttl) {
            if (scalars.containsKey(key)) {
                return false;
            }
            scalars.put(key, value);
            return true;
        }

        @Override
        public String getString(String key) {
            return scalars.get(key);
        }

        @Override
        public void putString(String key, String value, Duration ttl) {
            scalars.put(key, value);
        }

        @Override
        public void delete(String key) {
            hashes.remove(key);
            metadata.remove(key);
            scalars.remove(key);
        }

        private static CatalogSyncManager.Metadata copy(CatalogSyncManager.Metadata value) {
            return new CatalogSyncManager.Metadata(
                    value.getCurrentSn(), value.getSumNum(), value.getStartedAt());
        }
    }
}
