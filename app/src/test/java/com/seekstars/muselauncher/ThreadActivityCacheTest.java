package com.seekstars.muselauncher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import org.junit.Test;

/**
 * ThreadActivityCache（debug21）：活动按「账号|threadId」分存、互不
 * 覆盖，容量上限 50 条淘汰最旧——修 debug20 单值缓存下悬浮卡时有时无。
 */
public class ThreadActivityCacheTest {

    private static CharmHarvestStore.ParsedActivity act(String tid, boolean working) {
        return new CharmHarvestStore.ParsedActivity(
                working, working ? "干活中" : "", false,
                "https://muse.ai/thread/" + tid);
    }

    @Test
    public void key_isAccountPipeThread() {
        assertEquals("7|abc-123", ThreadActivityCache.key(7L, "abc-123"));
        assertEquals("7|", ThreadActivityCache.key(7L, null));
    }

    @Test
    public void activitiesAreIsolatedByThreadAndAccount() {
        ThreadActivityCache cache = new ThreadActivityCache();
        CharmHarvestStore.ParsedActivity a1 = act("t1", true);
        CharmHarvestStore.ParsedActivity a2 = act("t2", false);
        CharmHarvestStore.ParsedActivity otherAcct = act("t1", false);

        assertNull(cache.put(1L, "t1", a1));
        // 同账号另一个旁聊的事件不得覆盖 t1（debug20 单值缓存的病根）
        assertNull(cache.put(1L, "t2", a2));
        // 同 threadId 不同账号同样隔离
        assertNull(cache.put(2L, "t1", otherAcct));

        assertSame(a1, cache.get(1L, "t1"));
        assertSame(a2, cache.get(1L, "t2"));
        assertSame(otherAcct, cache.get(2L, "t1"));
        assertEquals(3, cache.size());
        assertNull(cache.get(1L, "missing"));
        assertNull(cache.get(3L, "t1"));
    }

    @Test
    public void putSameThreadReturnsPreviousAndDoesNotGrow() {
        ThreadActivityCache cache = new ThreadActivityCache();
        CharmHarvestStore.ParsedActivity first = act("t1", false);
        CharmHarvestStore.ParsedActivity second = act("t1", true);

        assertNull(cache.put(9L, "t1", first));
        assertSame(first, cache.put(9L, "t1", second));
        assertSame(second, cache.get(9L, "t1"));
        assertEquals(1, cache.size());
    }

    @Test
    public void unusableThreadIdsAreNotStored() {
        ThreadActivityCache cache = new ThreadActivityCache();
        assertNull(cache.put(1L, null, act("x", true)));
        assertNull(cache.put(1L, "", act("x", true)));
        assertNull(cache.put(1L, "new", act("new", true)));
        assertNull(cache.put(1L, "t1", null));
        assertEquals(0, cache.size());
        assertNull(cache.get(1L, null));
        assertNull(cache.get(1L, "new"));
    }

    @Test
    public void capacityEvictsOldestAndUpdateRefreshesRecency() {
        ThreadActivityCache cache = new ThreadActivityCache();
        for (int i = 0; i < ThreadActivityCache.MAX_ENTRIES + 5; i++) {
            cache.put(1L, "t" + i, act("t" + i, false));
        }
        assertEquals(ThreadActivityCache.MAX_ENTRIES, cache.size());
        // 最旧的 5 条被淘汰，其余都在
        for (int i = 0; i < 5; i++) {
            assertNull("t" + i + " 应已被淘汰", cache.get(1L, "t" + i));
        }
        assertNotNull(cache.get(1L, "t5"));
        assertNotNull(cache.get(1L, "t" + (ThreadActivityCache.MAX_ENTRIES + 4)));

        // 刷新 t5 的活动后它成为最新：再插入一条时淘汰的是 t6 而非 t5
        cache.put(1L, "t5", act("t5", true));
        assertEquals(ThreadActivityCache.MAX_ENTRIES, cache.size());
        cache.put(1L, "t-new", act("t-new", false));
        assertEquals(ThreadActivityCache.MAX_ENTRIES, cache.size());
        assertNull(cache.get(1L, "t6"));
        assertNotNull(cache.get(1L, "t5"));
        assertNotNull(cache.get(1L, "t-new"));
    }
}
