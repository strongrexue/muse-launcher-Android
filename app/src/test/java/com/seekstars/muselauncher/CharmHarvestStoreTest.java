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
        // 旧脚本不带 iw → innerWidth 缺省 0
        assertEquals(0, act.innerWidth);

        // debug25：带 iw 时解析进 innerWidth（验宽布局用）
        CharmHarvestStore.ParsedActivity wide = CharmHarvestStore.parseActivityJson(
                "{\"__museCharm\":true,\"kind\":\"activity\",\"working\":false,"
                        + "\"taskText\":\"\",\"nativeCard\":true,\"iw\":768,"
                        + "\"url\":\"https://muse.ai/thread/abc\"}");
        assertNotNull(wide);
        assertEquals(768, wide.innerWidth);
        assertTrue(wide.nativeCard);
        // 旧脚本不带面板字段 → panelOpen 缺省 false、rect 全 0
        assertFalse(wide.panelOpen);
        assertEquals(0, wide.panelRectL);
        assertEquals(0, wide.panelRectW);

        // debug29：面板打开 + rect（取景放大用）完整解析
        CharmHarvestStore.ParsedActivity panel = CharmHarvestStore.parseActivityJson(
                "{\"__museCharm\":true,\"kind\":\"activity\",\"working\":false,"
                        + "\"taskText\":\"\",\"nativeCard\":true,\"iw\":1280,"
                        + "\"panelOpen\":true,\"panelRectL\":880,\"panelRectT\":0,"
                        + "\"panelRectW\":400,\"panelRectH\":866,"
                        + "\"panelTabs\":5,\"panelTabL\":900,\"panelTabT\":120,"
                        + "\"panelTabW\":64,\"panelTabH\":40,"
                        + "\"panelScrollBefore\":640,\"panelScrollAfter\":0,"
                        + "\"url\":\"https://muse.ai/thread/abc\"}");
        assertNotNull(panel);
        assertTrue(panel.panelOpen);
        assertEquals(880, panel.panelRectL);
        assertEquals(0, panel.panelRectT);
        assertEquals(400, panel.panelRectW);
        assertEquals(866, panel.panelRectH);
        // debug31：页签检出 + 首个页签 rect + 滚顶前后完整解析
        assertEquals(5, panel.panelTabs);
        assertEquals(900, panel.panelTabL);
        assertEquals(120, panel.panelTabT);
        assertEquals(64, panel.panelTabW);
        assertEquals(40, panel.panelTabH);
        assertEquals(640, panel.panelScrollBefore);
        assertEquals(0, panel.panelScrollAfter);
        // 旧脚本不带 debug31 字段 → 缺省全 0
        assertEquals(0, wide.panelTabs);
        assertEquals(0, wide.panelScrollBefore);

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

    // ---------- debug19：分槽 / 保优 / 旧格式兼容 ----------

    private static String harvestJson2(String name, String status, String videoSrc,
                                       String imageSrc, String poster, String candidatesJson) {
        return "{\"__museCharm\":true,\"kind\":\"harvest\","
                + "\"name\":\"" + name + "\",\"statusText\":\"" + status + "\","
                + "\"videoSrc\":\"" + videoSrc + "\",\"imageSrc\":\"" + imageSrc + "\","
                + "\"poster\":\"" + poster + "\","
                + "\"candidates\":" + candidatesJson + ",\"nativeCard\":true,"
                + "\"url\":\"https://muse.ai/\"}";
    }

    @Test
    public void parseHarvest_imageSrcAndCandidateCap6() {
        CharmHarvestStore.ParsedHarvest ev = CharmHarvestStore.parseHarvestJson(
                harvestJson2("PMO", "空闲中", "blob:https://muse.ai/v",
                        "https://muse.ai/images/avatars/hatch.jpg", "",
                        "[\"https://cdn/1.mp4\",\"https://cdn/2.mp4\",\"https://cdn/3.mp4\","
                                + "\"https://cdn/4.mp4\",\"https://cdn/5.mp4\",\"https://cdn/6.mp4\","
                                + "\"https://cdn/7.mp4\"]"));
        assertNotNull(ev);
        assertEquals("https://muse.ai/images/avatars/hatch.jpg", ev.imageSrc);
        assertEquals(6, ev.candidates.size());
        // 旧消息没有 imageSrc 字段 → 解析为空串不报错
        CharmHarvestStore.ParsedHarvest old = CharmHarvestStore.parseHarvestJson(
                harvestJson("PMO", "空闲中", "https://cdn/x.mp4", "", "[]"));
        assertNotNull(old);
        assertEquals("", old.imageSrc);
    }

    @Test
    public void report_slotsVideoBlobAndImageSeparately() {
        CharmHarvestStore store = new CharmHarvestStore(new FakeKv());
        store.reportHarvest(1L, CharmHarvestStore.parseHarvestJson(
                harvestJson2("PMO", "空闲中", "blob:https://muse.ai/v1",
                        "https://muse.ai/images/avatars/hatch.jpg",
                        "https://cdn/poster.jpg", "[]")), 1L);
        CharmHarvestStore.MediaEntry e = store.load(1L).byStatus.get("空闲中");
        assertNotNull(e);
        assertEquals("", e.video); // blob 不进 video 槽
        assertEquals("blob:https://muse.ai/v1", e.blobRef);
        assertEquals("https://muse.ai/images/avatars/hatch.jpg", e.image);
        assertEquals("https://cdn/poster.jpg", e.poster);
    }

    @Test
    public void report_preservesHttpVideoAndImageAgainstLaterBlobSnapshots() {
        CharmHarvestStore store = new CharmHarvestStore(new FakeKv());
        // 先采到 https 图（IMG）+ blob 视频
        store.reportHarvest(1L, CharmHarvestStore.parseHarvestJson(
                harvestJson2("PMO", "空闲中", "blob:https://muse.ai/v1",
                        "https://muse.ai/images/avatars/hatch.jpg", "", "[]")), 1L);
        // 后续快照 video 换成新 blob、image 为空 → 图保留、blobRef 更新
        store.reportHarvest(1L, CharmHarvestStore.parseHarvestJson(
                harvestJson2("PMO", "空闲中", "blob:https://muse.ai/v2", "", "", "[]")), 2L);
        CharmHarvestStore.MediaEntry e = store.load(1L).byStatus.get("空闲中");
        assertEquals("https://muse.ai/images/avatars/hatch.jpg", e.image);
        assertEquals("blob:https://muse.ai/v2", e.blobRef);

        // https video 到手后，后续 blob 快照不得冲掉 video 槽
        store.reportHarvest(1L, CharmHarvestStore.parseHarvestJson(
                harvestJson2("PMO", "努力工作中", "https://cdn/work.mp4", "", "", "[]")), 3L);
        store.reportHarvest(1L, CharmHarvestStore.parseHarvestJson(
                harvestJson2("PMO", "努力工作中", "blob:https://muse.ai/v3", "", "", "[]")), 4L);
        CharmHarvestStore.MediaEntry w = store.load(1L).byStatus.get("努力工作中");
        assertEquals("https://cdn/work.mp4", w.video);
        assertEquals("https://cdn/work.mp4", w.src);
        assertEquals("blob:https://muse.ai/v3", w.blobRef);
    }

    // ---------- debug20：image 槽保优 / imageBlobRef / poster 保 https ----------

    @Test
    public void report_blobImageDoesNotOverwriteHttpsImage_landsInImageBlobRef() {
        CharmHarvestStore store = new CharmHarvestStore(new FakeKv());
        // 先采到 https 静态图（真机空闲态第一帧）
        store.reportHarvest(1L, CharmHarvestStore.parseHarvestJson(
                harvestJson2("PMO", "空闲中", "",
                        "https://muse.ai/images/avatars/hatch.jpg", "", "[]")), 1L);
        // 随后 IMG 的 src 换成 blob 动图 → https 图必须保留，blob 只进 imageBlobRef
        store.reportHarvest(1L, CharmHarvestStore.parseHarvestJson(
                harvestJson2("PMO", "空闲中", "", "blob:https://muse.ai/anim1", "", "[]")), 2L);
        CharmHarvestStore.MediaEntry e = store.load(1L).byStatus.get("空闲中");
        assertNotNull(e);
        assertEquals("https://muse.ai/images/avatars/hatch.jpg", e.image);
        assertEquals("blob:https://muse.ai/anim1", e.imageBlobRef);
        // 新 blob 再来 → imageBlobRef 更新为最新，https 图仍在
        store.reportHarvest(1L, CharmHarvestStore.parseHarvestJson(
                harvestJson2("PMO", "空闲中", "", "blob:https://muse.ai/anim2", "", "[]")), 3L);
        e = store.load(1L).byStatus.get("空闲中");
        assertEquals("https://muse.ai/images/avatars/hatch.jpg", e.image);
        assertEquals("blob:https://muse.ai/anim2", e.imageBlobRef);
        // https 图更新（新地址）→ 换图且 imageBlobRef 清空
        store.reportHarvest(1L, CharmHarvestStore.parseHarvestJson(
                harvestJson2("PMO", "空闲中", "",
                        "https://muse.ai/images/avatars/hatch2.jpg", "", "[]")), 4L);
        e = store.load(1L).byStatus.get("空闲中");
        assertEquals("https://muse.ai/images/avatars/hatch2.jpg", e.image);
        assertEquals("", e.imageBlobRef);
    }

    @Test
    public void load_legacyBlobInImageSlotMovedToImageBlobRef() {
        FakeKv kv = new FakeKv();
        kv.putString(CharmHarvestStore.keyFor(11L),
                "{\"name\":\"PMO\",\"updatedAt\":5,\"byStatus\":{"
                        + "\"空闲中\":{\"video\":\"\",\"blobRef\":\"\","
                        + "\"image\":\"blob:https://muse.ai/legacy-anim\","
                        + "\"poster\":\"\",\"candidates\":[],\"localPath\":\"\"}}}");
        CharmHarvestStore.MediaEntry e =
                new CharmHarvestStore(kv).load(11L).byStatus.get("空闲中");
        assertNotNull(e);
        assertEquals("", e.image);
        assertEquals("blob:https://muse.ai/legacy-anim", e.imageBlobRef);
    }

    @Test
    public void report_posterKeepsHttpsAgainstBlobAndEmpty() {
        CharmHarvestStore store = new CharmHarvestStore(new FakeKv());
        store.reportHarvest(1L, CharmHarvestStore.parseHarvestJson(
                harvestJson2("PMO", "空闲中", "blob:https://muse.ai/v", "",
                        "https://cdn/poster.jpg", "[]")), 1L);
        // 后续快照 poster 是 blob → 不得冲掉 https poster
        store.reportHarvest(1L, CharmHarvestStore.parseHarvestJson(
                harvestJson2("PMO", "空闲中", "blob:https://muse.ai/v", "",
                        "blob:https://muse.ai/p", "[]")), 2L);
        assertEquals("https://cdn/poster.jpg",
                store.load(1L).byStatus.get("空闲中").poster);
        // 空 poster 同样不覆盖；新的 https poster 才换
        store.reportHarvest(1L, CharmHarvestStore.parseHarvestJson(
                harvestJson2("PMO", "空闲中", "blob:https://muse.ai/v", "", "", "[]")), 3L);
        assertEquals("https://cdn/poster.jpg",
                store.load(1L).byStatus.get("空闲中").poster);
        store.reportHarvest(1L, CharmHarvestStore.parseHarvestJson(
                harvestJson2("PMO", "空闲中", "blob:https://muse.ai/v", "",
                        "https://cdn/poster2.jpg", "[]")), 4L);
        assertEquals("https://cdn/poster2.jpg",
                store.load(1L).byStatus.get("空闲中").poster);
    }

    @Test
    public void needsBlobFetch_debug20ImageSlotAndDisplayableMedia() {
        // 只有 imageBlobRef（空闲态动图在 IMG 槽）→ 需要回传
        assertTrue(CharmHarvestStore.needsBlobFetch(new CharmHarvestStore.MediaEntry(
                "", "", "", "blob:https://muse.ai/anim", "", null, "")));
        // 有 video blobRef 但已有 https 静态图可显 → 不触发（静态图先顶上）
        assertFalse(CharmHarvestStore.needsBlobFetch(new CharmHarvestStore.MediaEntry(
                "", "blob:https://muse.ai/v", "https://cdn/still.jpg", "", "", null, "")));
        // 有 imageBlobRef 但已有 https poster 可显 → 不触发
        assertFalse(CharmHarvestStore.needsBlobFetch(new CharmHarvestStore.MediaEntry(
                "", "", "", "blob:https://muse.ai/anim", "https://cdn/p.jpg", null, "")));
        // imageBlobRef + 已落盘 → 不触发
        assertFalse(CharmHarvestStore.needsBlobFetch(new CharmHarvestStore.MediaEntry(
                "", "", "", "blob:https://muse.ai/anim", "", null, "/data/charm/空闲中.webp")));
    }

    @Test
    public void blobCooldownKey_changesWithBlobRefs() {
        CharmHarvestStore.MediaEntry e1 = new CharmHarvestStore.MediaEntry(
                "", "blob:https://muse.ai/v1", "", "", "", null, "");
        CharmHarvestStore.MediaEntry e1Copy = new CharmHarvestStore.MediaEntry(
                "", "blob:https://muse.ai/v1", "", "", "", null, "");
        CharmHarvestStore.MediaEntry e2 = new CharmHarvestStore.MediaEntry(
                "", "blob:https://muse.ai/v2", "", "", "", null, "");
        CharmHarvestStore.MediaEntry eImg = new CharmHarvestStore.MediaEntry(
                "", "", "", "blob:https://muse.ai/a1", "", null, "");
        String k1 = CharmHarvestStore.blobCooldownKey(5L, "空闲中", e1);
        // 同一组 ref → 同键（冷却生效）
        assertEquals(k1, CharmHarvestStore.blobCooldownKey(5L, "空闲中", e1Copy));
        // video blobRef 变了 → 新键（可立即再请求，防饥饿）
        assertFalse(k1.equals(CharmHarvestStore.blobCooldownKey(5L, "空闲中", e2)));
        // imageBlobRef 不同 → 键也不同；账号/状态不同 → 键不同；null 条目不炸
        assertFalse(k1.equals(CharmHarvestStore.blobCooldownKey(5L, "空闲中", eImg)));
        assertFalse(k1.equals(CharmHarvestStore.blobCooldownKey(6L, "空闲中", e1)));
        assertFalse(k1.equals(CharmHarvestStore.blobCooldownKey(5L, "工作中", e1)));
        assertEquals("5|空闲中||", CharmHarvestStore.blobCooldownKey(5L, "空闲中", null));
    }

    @Test
    public void parseHarvest_tapFieldsAndTapStep() {
        CharmHarvestStore.ParsedHarvest ev = CharmHarvestStore.parseHarvestJson(
                "{\"__museCharm\":true,\"kind\":\"harvest\",\"name\":\"PMO\","
                        + "\"statusText\":\"空闲中\",\"videoSrc\":\"\",\"imageSrc\":\"\","
                        + "\"poster\":\"\",\"candidates\":[],\"nativeCard\":true,"
                        + "\"tapHref\":\"/approvals\","
                        + "\"tapInfo\":\"BUTTON|status-avatar-btn|审批\","
                        + "\"url\":\"https://muse.ai/\"}");
        assertNotNull(ev);
        assertEquals("/approvals", ev.tapHref);
        assertEquals("BUTTON|status-avatar-btn|审批", ev.tapInfo);

        CharmHarvestStore.ParsedTapStep st = CharmHarvestStore.parseTapStepJson(
                "{\"__museCharm\":true,\"kind\":\"tapStep\",\"step\":2,\"ok\":true,"
                        + "\"detail\":\"BUTTON|tab|审批\"}");
        assertNotNull(st);
        assertEquals(2, st.step);
        assertTrue(st.ok);
        assertEquals("BUTTON|tab|审批", st.detail);
        // step/ok 类型不对或 kind 不对 → 拒绝
        assertNull(CharmHarvestStore.parseTapStepJson(
                "{\"__museCharm\":true,\"kind\":\"tapStep\",\"step\":\"2\",\"ok\":true}"));
        assertNull(CharmHarvestStore.parseTapStepJson(
                "{\"__museCharm\":true,\"kind\":\"tapStep\",\"step\":1}"));
        assertNull(CharmHarvestStore.parseTapStepJson(
                "{\"__museCharm\":true,\"kind\":\"harvest\",\"step\":1,\"ok\":true}"));
        assertNull(CharmHarvestStore.parseTapStepJson(null));
    }

    @Test
    public void load_legacySrcFieldClassifiedIntoSlots() {
        FakeKv kv = new FakeKv();
        kv.putString(CharmHarvestStore.keyFor(9L),
                "{\"name\":\"PMO\",\"updatedAt\":5,\"byStatus\":{"
                        + "\"空闲中\":{\"src\":\"https://muse.ai/images/avatars/hatch.jpg\","
                        + "\"poster\":\"\",\"candidates\":[]},"
                        + "\"努力工作中\":{\"src\":\"https://cdn/work.mp4\","
                        + "\"poster\":\"\",\"candidates\":[]},"
                        + "\"思考中\":{\"src\":\"blob:https://muse.ai/old\","
                        + "\"poster\":\"\",\"candidates\":[]}}}");
        CharmHarvestStore.Harvest h = new CharmHarvestStore(kv).load(9L);
        assertNotNull(h);
        assertEquals("https://muse.ai/images/avatars/hatch.jpg",
                h.byStatus.get("空闲中").image);
        assertEquals("", h.byStatus.get("空闲中").video);
        assertEquals("https://cdn/work.mp4", h.byStatus.get("努力工作中").video);
        assertEquals("blob:https://muse.ai/old", h.byStatus.get("思考中").blobRef);
        assertEquals("", h.byStatus.get("思考中").video);
    }

    @Test
    public void needsBlobFetch_truthTable() {
        // 只有 blobRef、无 http 视频/候选、无本地文件 → 需要
        assertTrue(CharmHarvestStore.needsBlobFetch(new CharmHarvestStore.MediaEntry(
                "", "blob:https://muse.ai/v", "", "", null, "")));
        // 已有 http 候选 → 不需要
        assertFalse(CharmHarvestStore.needsBlobFetch(new CharmHarvestStore.MediaEntry(
                "", "blob:https://muse.ai/v", "", "",
                Arrays.asList("https://cdn/c.mp4"), "")));
        // 已有 http video → 不需要
        assertFalse(CharmHarvestStore.needsBlobFetch(new CharmHarvestStore.MediaEntry(
                "https://cdn/v.mp4", "blob:https://muse.ai/v", "", "", null, "")));
        // 已落盘 → 不需要
        assertFalse(CharmHarvestStore.needsBlobFetch(new CharmHarvestStore.MediaEntry(
                "", "blob:https://muse.ai/v", "", "", null, "/data/charm/空闲中.mp4")));
        // 无 blobRef / null → 不需要
        assertFalse(CharmHarvestStore.needsBlobFetch(new CharmHarvestStore.MediaEntry(
                "", "", "", "", null, "")));
        assertFalse(CharmHarvestStore.needsBlobFetch(null));
    }

    @Test
    public void setLocalPath_roundTripAndRejectsUnknownStatus() {
        CharmHarvestStore store = new CharmHarvestStore(new FakeKv());
        store.reportHarvest(2L, CharmHarvestStore.parseHarvestJson(
                harvestJson2("PMO", "空闲中", "blob:https://muse.ai/v", "", "", "[]")), 1L);
        assertTrue(store.setLocalPath(2L, "空闲中", "/data/charm/1/空闲中.mp4"));
        CharmHarvestStore.MediaEntry e = store.load(2L).byStatus.get("空闲中");
        assertEquals("/data/charm/1/空闲中.mp4", e.localPath);
        // localPath 跨后续采集上报保留
        store.reportHarvest(2L, CharmHarvestStore.parseHarvestJson(
                harvestJson2("PMO", "空闲中", "blob:https://muse.ai/v2", "", "", "[]")), 2L);
        assertEquals("/data/charm/1/空闲中.mp4",
                store.load(2L).byStatus.get("空闲中").localPath);
        assertFalse(store.setLocalPath(2L, "不存在的状态", "/x.mp4"));
        assertFalse(store.setLocalPath(2L, "空闲中", ""));
        assertFalse(store.setLocalPath(404L, "空闲中", "/x.mp4"));
    }

    @Test
    public void pickStillImage_prefersPosterThenImageAcrossEntries() {
        Map<String, CharmHarvestStore.MediaEntry> map = new HashMap<>();
        map.put("空闲中", new CharmHarvestStore.MediaEntry(
                "", "blob:https://muse.ai/v", "https://cdn/idle.png", "", null, ""));
        map.put("努力工作中", new CharmHarvestStore.MediaEntry(
                "", "", "", "https://cdn/work.jpg", null, ""));
        CharmHarvestStore.Harvest h = new CharmHarvestStore.Harvest("PMO", map, 0L);
        // 首选条目（空闲）无 poster → 用自己的 image
        assertEquals("https://cdn/idle.png",
                CharmHarvestStore.pickStillImage(h, CharmHarvestStore.pickIdle(h)));
        // 首选条目（工作）有 poster → 用 poster
        assertEquals("https://cdn/work.jpg",
                CharmHarvestStore.pickStillImage(h, CharmHarvestStore.pickWorking(h)));
        assertTrue(CharmHarvestStore.hasUsableMedia(h));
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
