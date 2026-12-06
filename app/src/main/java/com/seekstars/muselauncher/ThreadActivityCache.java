package com.seekstars.muselauncher;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 旁聊活动缓存（debug21）：按「账号|threadId」存每个旁聊的最近活动。
 *
 * debug20 及以前只按账号存单值，后台 WebView 的活动事件、或在多个
 * 旁聊间切换时，后到的事件会把当前旁聊的活动覆盖掉，宿主刷新时又
 * 因 threadId 对不上而误判 no-activity，表现为悬浮卡时有时无。改为
 * 按线程分存后，每个旁聊只读自己的最近活动，互不干扰。
 *
 * 容量上限 {@link #MAX_ENTRIES} 条：同一线程重复上报会先摘除再放回
 * 尾部（刷新其新旧位置），新线程使总量超限时淘汰最旧的一条。
 */
public final class ThreadActivityCache {

    public static final int MAX_ENTRIES = 50;

    private final LinkedHashMap<String, CharmHarvestStore.ParsedActivity> byKey =
            new LinkedHashMap<String, CharmHarvestStore.ParsedActivity>(16, 0.75f, false) {
                @Override
                protected boolean removeEldestEntry(
                        Map.Entry<String, CharmHarvestStore.ParsedActivity> eldest) {
                    return size() > MAX_ENTRIES;
                }
            };

    public ThreadActivityCache() {
    }

    /** 缓存键：accountId|threadId */
    public static String key(long accountId, String threadId) {
        return accountId + "|" + (threadId == null ? "" : threadId);
    }

    private static boolean usableThreadId(String threadId) {
        return threadId != null && !threadId.isEmpty() && !"new".equals(threadId);
    }

    /**
     * 存入某旁聊的最近活动，返回该线程先前的活动（无则 null）。
     * threadId 不可用（null/空/"new"）或事件为 null 时不存，返回 null。
     */
    public CharmHarvestStore.ParsedActivity put(long accountId, String threadId,
                                                  CharmHarvestStore.ParsedActivity ev) {
        if (ev == null || !usableThreadId(threadId)) return null;
        String k = key(accountId, threadId);
        CharmHarvestStore.ParsedActivity prev = byKey.remove(k);
        byKey.put(k, ev);
        return prev;
    }

    /** 取某旁聊的最近活动（无则 null） */
    public CharmHarvestStore.ParsedActivity get(long accountId, String threadId) {
        if (!usableThreadId(threadId)) return null;
        return byKey.get(key(accountId, threadId));
    }

    /** 当前缓存条数 */
    public int size() {
        return byKey.size();
    }

    public void clear() {
        byKey.clear();
    }
}
