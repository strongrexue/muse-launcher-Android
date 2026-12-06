package com.seekstars.muselauncher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

/** 额度快照缓存：持久化往返、未读到不落盘、30 分钟过期判定 */
public class QuotaStoreTest {

    /** 最小 HashMap 键值实现（与 AccountsStoreTest 同款） */
    static class FakeKv implements KeyValueStore {
        final Map<String, Object> m = new HashMap<>();

        @Override
        public String getString(String key, String defValue) {
            Object v = m.get(key);
            return v instanceof String ? (String) v : defValue;
        }

        @Override
        public long getLong(String key, long defValue) {
            Object v = m.get(key);
            return v instanceof Long ? (Long) v : defValue;
        }

        @Override
        public boolean getBoolean(String key, boolean defValue) {
            Object v = m.get(key);
            return v instanceof Boolean ? (Boolean) v : defValue;
        }

        @Override
        public void putAll(Map<String, Object> values) {
            m.putAll(values);
        }

        @Override
        public void putString(String key, String value) {
            m.put(key, value);
        }

        @Override
        public void putLong(String key, long value) {
            m.put(key, value);
        }

        @Override
        public void putBoolean(String key, boolean value) {
            m.put(key, value);
        }
    }

    private static QuotaHelper.Snapshot sample() {
        return new QuotaHelper.Snapshot(
                "Power plan", 62, 3, "31B tokens left", "Oct 5", true);
    }

    @Test
    public void putGetRoundTripAcrossInstances() {
        FakeKv kv = new FakeKv();
        QuotaStore store = new QuotaStore(kv);
        store.put(7L, sample(), 1_700_000_000_000L);

        QuotaStore.Entry e = store.get(7L);
        assertEquals(62, e.snapshot.weeklyUsedPct, 0.001);
        assertEquals(3, e.snapshot.extraUsedPct, 0.001);
        assertEquals("Power plan", e.snapshot.plan);
        assertEquals("31B tokens left", e.snapshot.extraLeft);
        assertEquals("Oct 5", e.snapshot.resetsAt);
        assertEquals(1_700_000_000_000L, e.fetchedAtMs);

        // 新实例从 KV 恢复（模拟重启）
        QuotaStore reopened = new QuotaStore(kv);
        QuotaStore.Entry e2 = reopened.get(7L);
        assertEquals(62, e2.snapshot.weeklyUsedPct, 0.001);
        assertEquals(1_700_000_000_000L, e2.fetchedAtMs);
        assertNull(reopened.get(8L));
    }

    @Test
    public void putNotFoundSnapshotIgnored() {
        FakeKv kv = new FakeKv();
        QuotaStore store = new QuotaStore(kv);
        store.put(7L, QuotaHelper.Snapshot.notFound(), 123L);
        assertNull(store.get(7L));
        assertTrue(kv.m.isEmpty());
    }

    @Test
    public void removeClearsCacheAndPersistence() {
        FakeKv kv = new FakeKv();
        QuotaStore store = new QuotaStore(kv);
        store.put(7L, sample(), 1000L);
        store.remove(7L);
        assertNull(store.get(7L));
        assertNull(new QuotaStore(kv).get(7L));
    }

    @Test
    public void staleBoundary() {
        long t0 = 1_000_000L;
        assertTrue(QuotaStore.isStale(0, t0));
        assertTrue(QuotaStore.isStale(-5, t0));
        assertFalse(QuotaStore.isStale(t0, t0 + QuotaStore.TTL_MS - 1));
        assertTrue(QuotaStore.isStale(t0, t0 + QuotaStore.TTL_MS));
        assertTrue(QuotaStore.isStale(t0, t0 + QuotaStore.TTL_MS + 1));
    }

    @Test
    public void corruptPersistedJsonRecoversEmpty() {
        FakeKv kv = new FakeKv();
        kv.putString("quota_cache_v1", "{broken json");
        QuotaStore store = new QuotaStore(kv);
        assertNull(store.get(7L));
        // 损坏后仍可正常写入
        store.put(7L, sample(), 1000L);
        assertEquals(62, store.get(7L).snapshot.weeklyUsedPct, 0.001);
    }
}
