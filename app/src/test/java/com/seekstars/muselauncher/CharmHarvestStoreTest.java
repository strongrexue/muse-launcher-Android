package com.seekstars.muselauncher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * CharmHarvestStore：桥消息解析（harvest/activity）、按账号落盘 round-trip、
 * 媒体挑选纯函数（工作中优先级 / 空闲 / 可播地址序列 / poster）。
 */
public class CharmHarvestStoreTest {

    /** 最小 HashMap 键值实现，模拟 SharedPreferences */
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

    private static String harvestJson(String name, String status, String src,
                                      String poster, String candidatesJson) {
        return "{\"__museCharm\":true,\"kind\":\"harvest\","
                + "\"name\":\"" + name + "\",\"statusText\":\"" + status + "\","
                + "\"videoSrc\":\"" + src + "\",\"poster\":\"" + poster + "\","
                + "\"candidates\":" + candidatesJson + ",\"nativeCard\":true,"
                + "\"url\":\"https://muse.ai/\"}";
    }

    // ---------- 解析 ----------

    @Test
    public void parseHarvest_valid() {
        CharmHarvestStore.ParsedHarvest ev = CharmHarvestStore.parseHarvestJson(
                harvestJson("PMO", "空闲中", "https://cdn.example.com/idle.mp4",
                        "https://cdn.example.com/idle.jpg", "[\"https://cdn.example.com/a.webm\"]"));
        assertNotNull(ev);
        assertEquals("PMO", ev.name);
        assertEquals("空闲中", ev.statusText);
        assertEquals("https://cdn.example.com/idle.mp4", ev.videoSrc);
        assertEquals("https://cdn.example.com/idle.jpg", ev.poster);
        assertEquals(Arrays.asList("https://cdn.example.com/a.webm"), ev.candidates);
        assertTrue(ev.nativeCard);
        assertEquals("https://muse.ai/", ev.url);
    }

    @Test
    public void parseHarvest_rejectsWrongKindFlagAndGarbage() {
        assertNull(CharmHarvestStore.parseHarvestJson(
                "{\"__museCharm\":true,\"kind\":\"activity\",\"working\":true}"));
        assertNull(CharmHarvestStore.parseHarvestJson(
                "{\"kind\":\"harvest\",\"name\":\"PMO\"}"));
        assertNull(CharmHarvestStore.parseHarvestJson(
                "{\"__museCharm\":false,\"kind\":\"harvest\"}"));
        assertNull(CharmHarvestStore.parseHarvestJson("not json"));
        assertNull(CharmHarvestStore.parseHarvestJson(""));
        assertNull(CharmHarvestStore.parseHarvestJson(null));
    }

    @Test
    public void parseHarvest_stringWrappedJsonIsUnwrapped() {
        String inner = harvestJson("PMO", "工作中", "blob:https://muse.ai/x", "", "[]");
        String wrapped = "\"" + inner.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
        CharmHarvestStore.ParsedHarvest ev = CharmHarvestStore.parseHarvestJson(wrapped);
        assertNotNull(ev);
        assertEquals("PMO", ev.name);
        assertEquals("blob:https://muse.ai/x", ev.videoSrc);
    }

    @Test
    public void parseActivity_validAndInvalid() {
        CharmHarvestStore.ParsedActivity act = CharmHarvestStore.parseActivityJson(
                "{\"__museCharm\":true,\"kind\":\"activity\",\"working\":true,"
                        + "\"taskText\":\"✈️构建产品\",\"nativeCard\":false,"
                        + "\"url\":\"https://muse.ai/thread/abc\"}");
        assertNotNull(act);
        assertTrue(act.working);
        assertEquals("✈️构建产品", act.taskText);
        assertFalse(act.nativeCard);
        assertEquals("https://muse.ai/thread/abc", act.url);

        // working 缺失/非布尔 → 拒绝（避免把坏消息当空闲）
        assertNull(CharmHarvestStore.parseActivityJson(
                "{\"__museCharm\":true,\"kind\":\"activity\",\"taskText\":\"x\"}"));
        assertNull(CharmHarvestStore.parseActivityJson(
                "{\"__museCharm\":true,\"kind\":\"activity\",\"working\":\"yes\"}"));
        assertNull(CharmHarvestStore.parseActivityJson(
                harvestJson("PMO", "空闲中", "", "", "[]")));
        assertNull(CharmHarvestStore.parseActivityJson(null));
    }

    // ---------- 落盘 round-trip ----------

    @Test
    public void reportAndLoad_roundTrip() {
        CharmHarvestStore store = new CharmHarvestStore(new FakeKv());
        assertNull(store.load(7L));
        assertTrue(store.reportHarvest(7L, CharmHarvestStore.parseHarvestJson(
                harvestJson("PMO", "空闲中", "https://cdn/idle.mp4", "https://cdn/idle.jpg",
                        "[\"https://cdn/c1.webm\"]")), 1000L));
        assertTrue(store.reportHarvest(7L, CharmHarvestStore.parseHarvestJson(
                harvestJson("PMO", "努力工作中", "https://cdn/work.mp4", "", "[]")), 2000L));

        CharmHarvestStore.Harvest h = store.load(7L);
        assertNotNull(h);
        assertEquals("PMO", h.name);
        assertEquals(2000L, h.updatedAt);
        assertEquals(2, h.byStatus.size());
        CharmHarvestStore.MediaEntry idle = h.byStatus.get("空闲中");
        assertNotNull(idle);
        assertEquals("https://cdn/idle.mp4", idle.src);
        assertEquals("https://cdn/idle.jpg", idle.poster);
        assertEquals(Arrays.asList("https://cdn/c1.webm"), idle.candidates);
        assertEquals("https://cdn/work.mp4", h.byStatus.get("努力工作中").src);

        // 账号隔离
        assertNull(store.load(8L));
    }

    @Test
    public void report_sameStatusOverwritesAndEmptyNameKeepsOld() {
        CharmHarvestStore store = new CharmHarvestStore(new FakeKv());
        store.reportHarvest(3L, CharmHarvestStore.parseHarvestJson(
                harvestJson("PMO", "空闲中", "https://cdn/old.mp4", "", "[]")), 1L);
        store.reportHarvest(3L, CharmHarvestStore.parseHarvestJson(
                harvestJson("", "空闲中", "https://cdn/new.mp4", "", "[]")), 2L);
        CharmHarvestStore.Harvest h = store.load(3L);
        assertNotNull(h);
        assertEquals("PMO", h.name);
        assertEquals(1, h.byStatus.size());
        assertEquals("https://cdn/new.mp4", h.byStatus.get("空闲中").src);
    }

    @Test
    public void report_emptyStatusDoesNotCreateEntry() {
        CharmHarvestStore store = new CharmHarvestStore(new FakeKv());
        store.reportHarvest(4L, CharmHarvestStore.parseHarvestJson(
                harvestJson("PMO", "", "https://cdn/x.mp4", "", "[]")), 1L);
        CharmHarvestStore.Harvest h = store.load(4L);
        assertNotNull(h);
        assertEquals("PMO", h.name);
        assertTrue(h.byStatus.isEmpty());
    }

    // ---------- 挑选纯函数 ----------

    private static CharmHarvestStore.Harvest harvestOf(String... statusSrcPairs) {
        Map<String, CharmHarvestStore.MediaEntry> map = new HashMap<>();
        for (int i = 0; i < statusSrcPairs.length; i += 2) {
            map.put(statusSrcPairs[i],
                    new CharmHarvestStore.MediaEntry(statusSrcPairs[i + 1], "", null));
        }
        return new CharmHarvestStore.Harvest("PMO", map, 0L);
    }

    @Test
    public void pickWorking_prefersEffortOverGenericWork() {
        CharmHarvestStore.Harvest h = harvestOf(
                "工作中", "https://cdn/generic.mp4",
                "努力工作中", "https://cdn/effort.mp4",
                "空闲中", "https://cdn/idle.mp4");
        CharmHarvestStore.PickedMedia p = CharmHarvestStore.pickWorking(h);
        assertNotNull(p);
        assertEquals("努力工作中", p.statusText);
        assertEquals("https://cdn/effort.mp4", p.entry.src);
    }

    @Test
    public void pickWorking_fallsBackToWorkThenNonIdle() {
        CharmHarvestStore.PickedMedia p = CharmHarvestStore.pickWorking(harvestOf(
                "工作中", "https://cdn/w.mp4", "空闲中", "https://cdn/i.mp4"));
        assertNotNull(p);
        assertEquals("工作中", p.statusText);

        // 无「工作」字样时取任一非空闲（思考中），且绝不误选空闲
        p = CharmHarvestStore.pickWorking(harvestOf(
                "思考中", "https://cdn/t.mp4", "空闲中", "https://cdn/i.mp4"));
        assertNotNull(p);
        assertEquals("思考中", p.statusText);

        // 只有空闲 → 工作中无可挑
        assertNull(CharmHarvestStore.pickWorking(harvestOf("空闲中", "https://cdn/i.mp4")));
        assertNull(CharmHarvestStore.pickWorking(null));
    }

    @Test
    public void pickIdle_andPickAny() {
        CharmHarvestStore.Harvest h = harvestOf(
                "空闲中", "https://cdn/i.mp4", "努力工作中", "https://cdn/w.mp4");
        assertEquals("空闲中", CharmHarvestStore.pickIdle(h).statusText);
        assertEquals("努力工作中", CharmHarvestStore.pickAny(h).statusText);
        assertNull(CharmHarvestStore.pickIdle(harvestOf("工作中", "https://cdn/w.mp4")));
        assertNull(CharmHarvestStore.pickAny(null));
        assertNull(CharmHarvestStore.pickAny(harvestOf()));
    }

    @Test
    public void playableUrls_srcFirstThenCandidatesHttpOnlyDeduped() {
        CharmHarvestStore.MediaEntry e = new CharmHarvestStore.MediaEntry(
                "https://cdn/main.mp4", "",
                Arrays.asList("blob:https://muse.ai/x", "https://cdn/c1.webm",
                        "https://cdn/main.mp4", "https://cdn/c2.mp4"));
        assertEquals(Arrays.asList("https://cdn/main.mp4", "https://cdn/c1.webm", "https://cdn/c2.mp4"),
                CharmHarvestStore.playableUrls(e));

        // blob src 不可播，只剩候选
        CharmHarvestStore.MediaEntry blob = new CharmHarvestStore.MediaEntry(
                "blob:https://muse.ai/x", "", Arrays.asList("https://cdn/c1.webm"));
        assertEquals(Arrays.asList("https://cdn/c1.webm"), CharmHarvestStore.playableUrls(blob));
        assertTrue(CharmHarvestStore.playableUrls(null).isEmpty());
    }

    @Test
    public void pickPosterAndHasUsableMedia() {
        Map<String, CharmHarvestStore.MediaEntry> map = new HashMap<>();
        map.put("空闲中", new CharmHarvestStore.MediaEntry(
                "blob:https://muse.ai/x", "", Arrays.asList("https://cdn/c1.webm")));
        map.put("努力工作中", new CharmHarvestStore.MediaEntry(
                "", "https://cdn/work.jpg", null));
        CharmHarvestStore.Harvest h = new CharmHarvestStore.Harvest("PMO", map, 0L);
        assertTrue(CharmHarvestStore.hasUsableMedia(h));
        // 首选条目（空闲）无 poster → 跨条目拿到工作的 poster
        assertEquals("https://cdn/work.jpg",
                CharmHarvestStore.pickPoster(h, CharmHarvestStore.pickIdle(h)));
        // 首选条目自带 poster → 用自己的
        assertEquals("https://cdn/work.jpg",
                CharmHarvestStore.pickPoster(h, CharmHarvestStore.pickWorking(h)));

        CharmHarvestStore.Harvest dead = harvestOf("空闲中", "blob:https://muse.ai/only");
        assertFalse(CharmHarvestStore.hasUsableMedia(dead));
        assertNull(CharmHarvestStore.pickPoster(dead, CharmHarvestStore.pickIdle(dead)));
        assertFalse(CharmHarvestStore.hasUsableMedia(null));
    }
}
