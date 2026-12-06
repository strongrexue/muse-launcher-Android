package com.seekstars.muselauncher;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 原装状态卡采集数据的按账号存储 + 桥消息解析 + 媒体挑选（纯 Java，可单测）。
 *
 * 数据由 {@link CharmHarvestHelper} 的只读脚本在主会话页采到，经
 * MuseCharm 桥回传：{name, statusText, videoSrc, poster, candidates[]}。
 * 本类按账号落盘（KeyValueStore，键 charm_harvest_<accountId>，JSON 串）：
 * name + byStatus{状态文本 → {src, poster, candidates}} + updatedAt。
 * 同状态再报新值整条覆盖旧值（视频地址会轮换/过期，永远以最新为准）。
 *
 * 挑选口径（供 {@link ThreadStatusCardView} 宿主接线）：
 * - 工作中：状态文本含「努力工作」优先，其次含「工作」，再其次任一
 *   非「空闲」条目（多条目时按状态文本字典序取第一，保证确定性）；
 * - 空闲：状态文本含「空闲」的条目；
 * - 可播地址：条目 src 是 http(s) 才算（blob: 在原生层播不了），其次
 *   candidates 里的 http(s) 地址按序试播。
 */
public final class CharmHarvestStore {

    public static final String PREFS = "charm_harvest";
    private static final String KEY_PREFIX = "charm_harvest_";
    private static final int MAX_STATUSES = 12;
    private static final int MAX_CANDIDATES = 5;

    private final KeyValueStore prefs;

    public CharmHarvestStore(KeyValueStore prefs) {
        this.prefs = prefs;
    }

    static String keyFor(long accountId) {
        return KEY_PREFIX + accountId;
    }

    // ---------- 数据模型 ----------

    public static final class MediaEntry {
        public final String src;
        public final String poster;
        public final List<String> candidates;

        public MediaEntry(String src, String poster, List<String> candidates) {
            this.src = src == null ? "" : src;
            this.poster = poster == null ? "" : poster;
            this.candidates = candidates == null
                    ? Collections.emptyList()
                    : Collections.unmodifiableList(new ArrayList<>(candidates));
        }
    }

    public static final class Harvest {
        public final String name;
        /** 状态文本 → 媒体条目；迭代顺序为状态文本字典序（确定性挑选） */
        public final Map<String, MediaEntry> byStatus;
        public final long updatedAt;

        public Harvest(String name, Map<String, MediaEntry> byStatus, long updatedAt) {
            this.name = name == null ? "" : name;
            TreeMap<String, MediaEntry> sorted = new TreeMap<>();
            if (byStatus != null) sorted.putAll(byStatus);
            this.byStatus = Collections.unmodifiableMap(sorted);
            this.updatedAt = updatedAt;
        }
    }

    /** 挑选结果：命中的状态文本 + 条目（展示状态文案与媒体同源） */
    public static final class PickedMedia {
        public final String statusText;
        public final MediaEntry entry;

        public PickedMedia(String statusText, MediaEntry entry) {
            this.statusText = statusText;
            this.entry = entry;
        }
    }

    public static final class ParsedHarvest {
        public final String name;
        public final String statusText;
        public final String videoSrc;
        public final String poster;
        public final List<String> candidates;
        public final boolean nativeCard;
        public final String url;

        ParsedHarvest(String name, String statusText, String videoSrc, String poster,
                      List<String> candidates, boolean nativeCard, String url) {
            this.name = name;
            this.statusText = statusText;
            this.videoSrc = videoSrc;
            this.poster = poster;
            this.candidates = candidates;
            this.nativeCard = nativeCard;
            this.url = url;
        }
    }

    public static final class ParsedActivity {
        public final boolean working;
        /** 任务胶囊文本（working 且胶囊可见时有值，否则空串） */
        public final String taskText;
        public final boolean nativeCard;
        public final String url;

        ParsedActivity(boolean working, String taskText, boolean nativeCard, String url) {
            this.working = working;
            this.taskText = taskText == null ? "" : taskText;
            this.nativeCard = nativeCard;
            this.url = url == null ? "" : url;
        }
    }

    // ---------- 桥消息解析 ----------

    public static ParsedHarvest parseHarvestJson(String json) {
        JSONObject obj = parseCharmObject(json, "harvest");
        if (obj == null) return null;
        List<String> candidates = new ArrayList<>();
        Object rawArr = obj.opt("candidates");
        if (rawArr instanceof JSONArray arr) {
            for (int i = 0; i < arr.length() && candidates.size() < MAX_CANDIDATES; i++) {
                Object v = arr.opt(i);
                if (v instanceof String s && !s.isEmpty()) candidates.add(s);
            }
        }
        return new ParsedHarvest(
                optStringStrict(obj, "name"),
                optStringStrict(obj, "statusText"),
                optStringStrict(obj, "videoSrc"),
                optStringStrict(obj, "poster"),
                candidates,
                Boolean.TRUE.equals(obj.opt("nativeCard")),
                optStringStrict(obj, "url"));
    }

    public static ParsedActivity parseActivityJson(String json) {
        JSONObject obj = parseCharmObject(json, "activity");
        if (obj == null) return null;
        Object working = obj.opt("working");
        if (!(working instanceof Boolean)) return null;
        return new ParsedActivity(
                (Boolean) working,
                optStringStrict(obj, "taskText"),
                Boolean.TRUE.equals(obj.opt("nativeCard")),
                optStringStrict(obj, "url"));
    }

    private static JSONObject parseCharmObject(String json, String kind) {
        if (json == null || json.trim().isEmpty()) return null;
        try {
            Object parsed = new JSONTokener(json.trim()).nextValue();
            if (parsed instanceof String inner) {
                String trimmedInner = inner.trim();
                if (trimmedInner.isEmpty()) return null;
                parsed = new JSONTokener(trimmedInner).nextValue();
            }
            if (!(parsed instanceof JSONObject obj)) return null;
            if (!Boolean.TRUE.equals(obj.opt("__museCharm"))) return null;
            if (!kind.equals(optStringStrict(obj, "kind"))) return null;
            return obj;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String optStringStrict(JSONObject obj, String key) {
        if (obj.isNull(key)) return "";
        Object val = obj.opt(key);
        return (val instanceof String s) ? s : "";
    }

    // ---------- 落盘 / 读取 ----------

    /** 合并一条采集上报：name 空则沿用旧值；statusText 非空才更新对应条目（整条覆盖）。 */
    public synchronized boolean reportHarvest(long accountId, ParsedHarvest ev, long nowMs) {
        if (ev == null) return false;
        Harvest old = load(accountId);
        String name = !ev.name.isEmpty() ? ev.name : (old != null ? old.name : "");
        Map<String, MediaEntry> map = new LinkedHashMap<>();
        if (old != null) map.putAll(old.byStatus);
        if (!ev.statusText.isEmpty()) {
            map.put(ev.statusText, new MediaEntry(ev.videoSrc, ev.poster, ev.candidates));
            while (map.size() > MAX_STATUSES) {
                String eldest = map.keySet().iterator().next();
                map.remove(eldest);
            }
        }
        Harvest merged = new Harvest(name, map, nowMs);
        prefs.putString(keyFor(accountId), toJson(merged));
        return true;
    }

    public synchronized Harvest load(long accountId) {
        String raw = prefs.getString(keyFor(accountId), null);
        if (raw == null || raw.trim().isEmpty()) return null;
        try {
            Object parsed = new JSONTokener(raw.trim()).nextValue();
            if (!(parsed instanceof JSONObject obj)) return null;
            Map<String, MediaEntry> map = new LinkedHashMap<>();
            Object rawMap = obj.opt("byStatus");
            if (rawMap instanceof JSONObject byStatus) {
                JSONArray names = byStatus.names();
                if (names != null) {
                    for (int i = 0; i < names.length(); i++) {
                        String status = names.optString(i, "");
                        Object rawEntry = byStatus.opt(status);
                        if (status.isEmpty() || !(rawEntry instanceof JSONObject e)) continue;
                        List<String> candidates = new ArrayList<>();
                        Object rawArr = e.opt("candidates");
                        if (rawArr instanceof JSONArray arr) {
                            for (int j = 0; j < arr.length(); j++) {
                                Object v = arr.opt(j);
                                if (v instanceof String s && !s.isEmpty()) candidates.add(s);
                            }
                        }
                        map.put(status, new MediaEntry(
                                optStringStrict(e, "src"),
                                optStringStrict(e, "poster"),
                                candidates));
                    }
                }
            }
            return new Harvest(optStringStrict(obj, "name"), map, obj.optLong("updatedAt", 0L));
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String toJson(Harvest h) {
        try {
            JSONObject obj = new JSONObject();
            obj.put("name", h.name);
            obj.put("updatedAt", h.updatedAt);
            JSONObject byStatus = new JSONObject();
            for (Map.Entry<String, MediaEntry> e : h.byStatus.entrySet()) {
                JSONObject entry = new JSONObject();
                entry.put("src", e.getValue().src);
                entry.put("poster", e.getValue().poster);
                JSONArray arr = new JSONArray();
                for (String c : e.getValue().candidates) arr.put(c);
                entry.put("candidates", arr);
                byStatus.put(e.getKey(), entry);
            }
            obj.put("byStatus", byStatus);
            return obj.toString();
        } catch (Exception ignored) {
            return "";
        }
    }

    // ---------- 媒体挑选（纯函数） ----------

    public static boolean isHttpUrl(String u) {
        return u != null && (u.startsWith("https://") || u.startsWith("http://"));
    }

    /** 工作中媒体：努力工作 > 含「工作」 > 任一非「空闲」条目（字典序第一） */
    public static PickedMedia pickWorking(Harvest h) {
        if (h == null) return null;
        PickedMedia p = firstKeyContaining(h, "努力工作");
        if (p != null) return p;
        p = firstKeyContaining(h, "工作");
        if (p != null) return p;
        for (Map.Entry<String, MediaEntry> e : h.byStatus.entrySet()) {
            if (!e.getKey().contains("空闲")) return new PickedMedia(e.getKey(), e.getValue());
        }
        return null;
    }

    /** 空闲媒体：状态文本含「空闲」的条目 */
    public static PickedMedia pickIdle(Harvest h) {
        if (h == null) return null;
        return firstKeyContaining(h, "空闲");
    }

    /** 任一媒体：工作中优先，其次空闲，再其次字典序第一条 */
    public static PickedMedia pickAny(Harvest h) {
        if (h == null) return null;
        PickedMedia p = pickWorking(h);
        if (p != null) return p;
        p = pickIdle(h);
        if (p != null) return p;
        for (Map.Entry<String, MediaEntry> e : h.byStatus.entrySet()) {
            return new PickedMedia(e.getKey(), e.getValue());
        }
        return null;
    }

    private static PickedMedia firstKeyContaining(Harvest h, String needle) {
        for (Map.Entry<String, MediaEntry> e : h.byStatus.entrySet()) {
            if (e.getKey().contains(needle)) return new PickedMedia(e.getKey(), e.getValue());
        }
        return null;
    }

    /** 条目的可播地址序列：http(s) src 在前，其后 candidates 里的 http(s)，去重保序 */
    public static List<String> playableUrls(MediaEntry entry) {
        List<String> out = new ArrayList<>();
        if (entry == null) return out;
        if (isHttpUrl(entry.src)) out.add(entry.src);
        for (String c : entry.candidates) {
            if (isHttpUrl(c) && !out.contains(c)) out.add(c);
        }
        return out;
    }

    /** poster 挑选：优先指定条目的 http(s) poster，其次任一条目的（字典序） */
    public static String pickPoster(Harvest h, PickedMedia preferred) {
        if (h == null) return null;
        if (preferred != null && isHttpUrl(preferred.entry.poster)) return preferred.entry.poster;
        for (MediaEntry e : h.byStatus.values()) {
            if (isHttpUrl(e.poster)) return e.poster;
        }
        return null;
    }

    /** 是否有任一可直接用的远程媒体（http 视频地址/候选/poster） */
    public static boolean hasUsableMedia(Harvest h) {
        if (h == null) return false;
        for (MediaEntry e : h.byStatus.values()) {
            if (isHttpUrl(e.src) || isHttpUrl(e.poster)) return true;
            for (String c : e.candidates) {
                if (isHttpUrl(c)) return true;
            }
        }
        return false;
    }
}
