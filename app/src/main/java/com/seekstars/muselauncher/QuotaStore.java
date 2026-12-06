package com.seekstars.muselauncher;

import org.json.JSONObject;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * 账号额度快照缓存：内存 + KeyValueStore 持久化（JSON，按账号 id 分键）。
 * 刷新策略与 muse2api 对齐：单个账号的快照 30 分钟内视为新鲜，过期才允许
 * 再次进页面读取；读取失败不写缓存，旧值保留展示。
 */
public final class QuotaStore {

    /** 快照有效期：30 分钟（与 muse2api 的 MUSE2API_QUOTA_CACHE_S=1800 一致） */
    public static final long TTL_MS = 30L * 60L * 1000L;

    private static final String KEY = "quota_cache_v1";

    private final KeyValueStore kv;
    private final Map<Long, Entry> cache = new HashMap<>();
    private boolean loaded;

    public static final class Entry {
        public final QuotaHelper.Snapshot snapshot;
        public final long fetchedAtMs;

        public Entry(QuotaHelper.Snapshot snapshot, long fetchedAtMs) {
            this.snapshot = snapshot;
            this.fetchedAtMs = fetchedAtMs;
        }
    }

    public QuotaStore(KeyValueStore kv) {
        this.kv = kv;
    }

    /** 过期判定：从未成功读取（fetchedAt<=0）或距今达到 TTL 即过期 */
    public static boolean isStale(long fetchedAtMs, long nowMs) {
        return fetchedAtMs <= 0 || nowMs - fetchedAtMs >= TTL_MS;
    }

    public synchronized Entry get(long accountId) {
        ensureLoaded();
        return cache.get(accountId);
    }

    public synchronized void put(long accountId, QuotaHelper.Snapshot snapshot, long fetchedAtMs) {
        if (snapshot == null || !snapshot.found) return;
        ensureLoaded();
        cache.put(accountId, new Entry(snapshot, fetchedAtMs));
        persist();
    }

    public synchronized void remove(long accountId) {
        ensureLoaded();
        if (cache.remove(accountId) != null) persist();
    }

    private void ensureLoaded() {
        if (loaded) return;
        loaded = true;
        try {
            String raw = kv.getString(KEY, "");
            if (raw == null || raw.isEmpty()) return;
            JSONObject root = new JSONObject(raw);
            Iterator<String> keys = root.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                try {
                    long id = Long.parseLong(k);
                    JSONObject o = root.getJSONObject(k);
                    QuotaHelper.Snapshot s = new QuotaHelper.Snapshot(
                            o.has("plan") ? o.getString("plan") : null,
                            o.optDouble("weekly", QuotaHelper.UNKNOWN),
                            o.optDouble("extra", QuotaHelper.UNKNOWN),
                            o.has("extraLeft") ? o.getString("extraLeft") : null,
                            o.has("resetsAt") ? o.getString("resetsAt") : null,
                            true);
                    cache.put(id, new Entry(s, o.optLong("at", 0)));
                } catch (Exception ignored) {
                    // 单条损坏不拖垮整表
                }
            }
        } catch (Exception ignored) {
            cache.clear();
        }
    }

    private void persist() {
        try {
            JSONObject root = new JSONObject();
            for (Map.Entry<Long, Entry> e : cache.entrySet()) {
                QuotaHelper.Snapshot s = e.getValue().snapshot;
                JSONObject o = new JSONObject();
                if (s.plan != null) o.put("plan", s.plan);
                o.put("weekly", s.weeklyUsedPct);
                o.put("extra", s.extraUsedPct);
                if (s.extraLeft != null) o.put("extraLeft", s.extraLeft);
                if (s.resetsAt != null) o.put("resetsAt", s.resetsAt);
                o.put("at", e.getValue().fetchedAtMs);
                root.put(String.valueOf(e.getKey()), o);
            }
            kv.putString(KEY, root.toString());
        } catch (Exception ignored) {
            // 持久化失败只影响重启后的展示，不影响内存缓存
        }
    }
}
