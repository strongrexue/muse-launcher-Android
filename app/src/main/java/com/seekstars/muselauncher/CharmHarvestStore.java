package com.seekstars.muselauncher;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * 原装状态卡采集数据的按账号存储 + 桥消息解析 + 媒体挑选（纯 Java，可单测）。
 *
 * 数据由 {@link CharmHarvestHelper} 的只读脚本在主会话页采到，经
 * MuseCharm 桥回传：{name, statusText, videoSrc, imageSrc, poster,
 * candidates[]}。本类按账号落盘（KeyValueStore，键 charm_harvest_<accountId>，
 * JSON 串）：name + byStatus{状态文本 → 条目} + updatedAt。
 *
 * 条目结构（debug19 分槽，debug20 补 imageBlobRef）：{video, blobRef,
 * image, imageBlobRef, poster, candidates, localPath}——
 * - video：http(s) 视频地址（blob: 永远不进此槽，原生层播不了）；
 * - blobRef：最近一次 blob: 视频地址，供宿主触发字节回传兜底；
 * - image：IMG 的 http(s) 地址（真机上先是可直达的 https 静态图）；
 * - imageBlobRef：最近一次 blob: 图片地址（真机上 IMG 的 src 随后会换成
 *   blob: 动图，debug19 时它曾把 https 图冲掉、又被 video-only 闸门丢弃，
 *   是空闲态没媒体的根因）；
 * - localPath：blob 字节回传落盘后的本地文件（{@link CharmBlobAssembler}
 *   组装、MainActivity 写盘后经 setLocalPath 回填；视频/图片统一记此槽）。
 *
 * 合并是「保优」而非整条覆盖：video 与 image 同规则——新快照为 blob:/空
 * 而旧条目有 http(s) 时保留旧 http(s)（新 blob 只更新对应 blobRef 备用
 * 字段）；poster 同理保 https；candidates 不被空值覆盖；localPath 跨
 * 采集上报保留。
 *
 * 旧格式兼容：debug18 及更早落盘的条目只有 {src, poster, candidates}，
 * 读取时 src 按类型归槽——以 .jpg/.png/.webp 结尾归 image、blob: 归
 * blobRef、其余归 video。
 *
 * 挑选口径（供 {@link ThreadStatusCardView} 宿主接线）：
 * - 工作中：状态文本含「努力工作」优先，其次含「工作」，再其次任一
 *   非「空闲」条目（多条目时按状态文本字典序取第一，保证确定性）；
 * - 空闲：状态文本含「空闲」的条目；
 * - 媒体链：localPath 文件 → http(s) video → candidates 逐个 →
 *   poster/image 远程图 → 账号本地头像 → 隐藏。
 */
public final class CharmHarvestStore {

    public static final String PREFS = "charm_harvest";
    private static final String KEY_PREFIX = "charm_harvest_";
    private static final int MAX_STATUSES = 12;
    private static final int MAX_CANDIDATES = 6;

    private final KeyValueStore prefs;

    public CharmHarvestStore(KeyValueStore prefs) {
        this.prefs = prefs;
    }

    static String keyFor(long accountId) {
        return KEY_PREFIX + accountId;
    }

    // ---------- 数据模型 ----------

    public static final class MediaEntry {
        /** http(s) 视频地址（blob: 不进此槽） */
        public final String video;
        /** 最近一次 blob: 视频地址（字节回传兜底用） */
        public final String blobRef;
        /** IMG 的 http(s) 地址（真机为 https 静态图；blob: 不进此槽） */
        public final String image;
        /** 最近一次 blob: 图片地址（字节回传兜底用，debug20 新增） */
        public final String imageBlobRef;
        public final String poster;
        public final List<String> candidates;
        /** blob 字节回传落盘后的本地文件绝对路径（未落盘为空串；视频/图片共用） */
        public final String localPath;
        /** 兼容旧口径：主 src = video 槽 */
        public final String src;

        public MediaEntry(String video, String blobRef, String image, String imageBlobRef,
                          String poster, List<String> candidates, String localPath) {
            this.video = video == null ? "" : video;
            this.blobRef = blobRef == null ? "" : blobRef;
            this.image = image == null ? "" : image;
            this.imageBlobRef = imageBlobRef == null ? "" : imageBlobRef;
            this.poster = poster == null ? "" : poster;
            this.candidates = candidates == null
                    ? Collections.emptyList()
                    : Collections.unmodifiableList(new ArrayList<>(candidates));
            this.localPath = localPath == null ? "" : localPath;
            this.src = this.video;
        }

        /** debug19 六参构造：无 imageBlobRef/tapHref（委托七参，备用字段为空） */
        public MediaEntry(String video, String blobRef, String image, String poster,
                          List<String> candidates, String localPath) {
            this(video, blobRef, image, "", poster, candidates, localPath);
        }

        /** 旧三参构造：src 按类型归槽（图片后缀→image、blob:→blobRef、其余→video） */
        public MediaEntry(String src, String poster, List<String> candidates) {
            this(isBlob(src) || isImageUrl(src) ? "" : (src == null ? "" : src),
                    isBlob(src) ? src : "",
                    isImageUrl(src) ? src : "",
                    poster, candidates, "");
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
        public final String imageSrc;
        public final String poster;
        public final List<String> candidates;
        public final boolean nativeCard;
        public final String url;
        /** 最近的 a[href]（仅日志参考；点击是页内开面板，不做网址跳转） */
        public final String tapHref;
        /**
         * 可点击祖先的识别信息（debug20，仅日志）：tag|class 前 80 字|
         * aria-label/文本前 20 字——供真机判读原装卡点的是哪个元素；
         * 向上 12 层找不到可点击祖先时为祖先链（debug21）：chain: 前缀，
         * 每层 tag|class 前 40 字|role。
         */
        public final String tapInfo;

        ParsedHarvest(String name, String statusText, String videoSrc, String imageSrc,
                      String poster, List<String> candidates, boolean nativeCard, String url,
                      String tapHref, String tapInfo) {
            this.name = name;
            this.statusText = statusText;
            this.videoSrc = videoSrc;
            this.imageSrc = imageSrc;
            this.poster = poster;
            this.candidates = candidates;
            this.nativeCard = nativeCard;
            this.url = url;
            this.tapHref = tapHref == null ? "" : tapHref;
            this.tapInfo = tapInfo == null ? "" : tapInfo;
        }
    }

    public static final class ParsedActivity {
        public final boolean working;
        /** 任务胶囊文本（working 且胶囊可见时有值，否则空串） */
        public final String taskText;
        public final boolean nativeCard;
        public final String url;
        /** 页面 window.innerWidth（debug25：验宽布局是否真生效；旧脚本不带此字段时为 0） */
        public final int innerWidth;
        /** 状态屏面板是否打开（debug29：探针检测页内弹层；旧脚本不带此字段时为 false） */
        public final boolean panelOpen;
        /** 面板容器 rect（CSS px，debug29 取景放大用；面板未开或旧脚本时全 0） */
        public final int panelRectL;
        public final int panelRectT;
        public final int panelRectW;
        public final int panelRectH;
        /** 面板内检出的页签个数与首个页签 rect（debug31 诊断；旧脚本时全 0） */
        public final int panelTabs;
        public final int panelTabL;
        public final int panelTabT;
        public final int panelTabW;
        public final int panelTabH;
        /** 面板打开滚顶前/后最大 scrollTop（debug31 诊断；旧脚本时全 0） */
        public final int panelScrollBefore;
        public final int panelScrollAfter;

        ParsedActivity(boolean working, String taskText, boolean nativeCard, String url) {
            this(working, taskText, nativeCard, url, 0);
        }

        ParsedActivity(boolean working, String taskText, boolean nativeCard, String url,
                       int innerWidth) {
            this(working, taskText, nativeCard, url, innerWidth, false, 0, 0, 0, 0);
        }

        ParsedActivity(boolean working, String taskText, boolean nativeCard, String url,
                       int innerWidth, boolean panelOpen,
                       int panelRectL, int panelRectT, int panelRectW, int panelRectH) {
            this(working, taskText, nativeCard, url, innerWidth, panelOpen,
                    panelRectL, panelRectT, panelRectW, panelRectH,
                    0, 0, 0, 0, 0, 0, 0);
        }

        ParsedActivity(boolean working, String taskText, boolean nativeCard, String url,
                       int innerWidth, boolean panelOpen,
                       int panelRectL, int panelRectT, int panelRectW, int panelRectH,
                       int panelTabs, int panelTabL, int panelTabT,
                       int panelTabW, int panelTabH,
                       int panelScrollBefore, int panelScrollAfter) {
            this.working = working;
            this.taskText = taskText == null ? "" : taskText;
            this.nativeCard = nativeCard;
            this.url = url == null ? "" : url;
            this.innerWidth = innerWidth;
            this.panelOpen = panelOpen;
            this.panelRectL = panelRectL;
            this.panelRectT = panelRectT;
            this.panelRectW = panelRectW;
            this.panelRectH = panelRectH;
            this.panelTabs = panelTabs;
            this.panelTabL = panelTabL;
            this.panelTabT = panelTabT;
            this.panelTabW = panelTabW;
            this.panelTabH = panelTabH;
            this.panelScrollBefore = panelScrollBefore;
            this.panelScrollAfter = panelScrollAfter;
        }
    }

    // ---------- 地址分类 ----------

    public static boolean isHttpUrl(String u) {
        return u != null && (u.startsWith("https://") || u.startsWith("http://"));
    }

    public static boolean isBlob(String u) {
        return u != null && u.startsWith("blob:");
    }

    /** 以 .jpg/.png/.webp 结尾（query/hash 不算）视为图片地址 */
    public static boolean isImageUrl(String u) {
        if (u == null || u.isEmpty()) return false;
        String p = u;
        int q = p.indexOf('?');
        if (q >= 0) p = p.substring(0, q);
        int h = p.indexOf('#');
        if (h >= 0) p = p.substring(0, h);
        String low = p.toLowerCase(Locale.ROOT);
        return low.endsWith(".jpg") || low.endsWith(".png") || low.endsWith(".webp");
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
                optStringStrict(obj, "imageSrc"),
                optStringStrict(obj, "poster"),
                candidates,
                Boolean.TRUE.equals(obj.opt("nativeCard")),
                optStringStrict(obj, "url"),
                optStringStrict(obj, "tapHref"),
                optStringStrict(obj, "tapInfo"));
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
                optStringStrict(obj, "url"),
                optInt(obj, "iw"),
                Boolean.TRUE.equals(obj.opt("panelOpen")),
                optInt(obj, "panelRectL"),
                optInt(obj, "panelRectT"),
                optInt(obj, "panelRectW"),
                optInt(obj, "panelRectH"),
                optInt(obj, "panelTabs"),
                optInt(obj, "panelTabL"),
                optInt(obj, "panelTabT"),
                optInt(obj, "panelTabW"),
                optInt(obj, "panelTabH"),
                optInt(obj, "panelScrollBefore"),
                optInt(obj, "panelScrollAfter"));
    }

    private static int optInt(JSONObject obj, String key) {
        Object v = obj.opt(key);
        return v instanceof Number ? ((Number) v).intValue() : 0;
    }

    static JSONObject parseCharmObject(String json, String kind) {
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

    static String optStringStrict(JSONObject obj, String key) {
        if (obj.isNull(key)) return "";
        Object val = obj.opt(key);
        return (val instanceof String s) ? s : "";
    }

    // ---------- 落盘 / 读取 ----------

    /** 合并一条采集上报：name 空则沿用旧值；statusText 非空才更新对应条目（保优合并）。 */
    public synchronized boolean reportHarvest(long accountId, ParsedHarvest ev, long nowMs) {
        if (ev == null) return false;
        Harvest old = load(accountId);
        String name = !ev.name.isEmpty() ? ev.name : (old != null ? old.name : "");
        Map<String, MediaEntry> map = new LinkedHashMap<>();
        if (old != null) map.putAll(old.byStatus);
        if (!ev.statusText.isEmpty()) {
            map.put(ev.statusText, mergeEntry(map.get(ev.statusText), ev));
            while (map.size() > MAX_STATUSES) {
                String eldest = map.keySet().iterator().next();
                map.remove(eldest);
            }
        }
        Harvest merged = new Harvest(name, map, nowMs);
        prefs.putString(keyFor(accountId), toJson(merged));
        return true;
    }

    /**
     * 保优合并：video 与 image 同规则——http(s) 一旦到手不被后续 blob/空
     * 快照冲掉（新 blob 只更新对应 blobRef/imageBlobRef 备用字段）；poster
     * 同理保 https（新值是 https 才换，旧值是 https 时 blob/空不覆盖）；
     * candidates 不被空值覆盖；localPath 是落盘成果，跨采集上报保留。
     */
    static MediaEntry mergeEntry(MediaEntry oldE, ParsedHarvest ev) {
        String evHttpVideo = isHttpUrl(ev.videoSrc) ? ev.videoSrc : "";
        String evBlob = isBlob(ev.videoSrc) ? ev.videoSrc : "";
        String video;
        String blobRef;
        if (!evHttpVideo.isEmpty()) {
            video = evHttpVideo;
            blobRef = "";
        } else {
            video = oldE != null ? oldE.video : "";
            blobRef = !evBlob.isEmpty() ? evBlob : (oldE != null ? oldE.blobRef : "");
        }
        String evHttpImage = isHttpUrl(ev.imageSrc) ? ev.imageSrc : "";
        String evImageBlob = isBlob(ev.imageSrc) ? ev.imageSrc : "";
        String image;
        String imageBlobRef;
        if (!evHttpImage.isEmpty()) {
            image = evHttpImage;
            imageBlobRef = "";
        } else {
            image = oldE != null ? oldE.image : "";
            imageBlobRef = !evImageBlob.isEmpty() ? evImageBlob
                    : (oldE != null ? oldE.imageBlobRef : "");
        }
        String poster;
        if (isHttpUrl(ev.poster)) {
            poster = ev.poster;
        } else if (oldE != null && isHttpUrl(oldE.poster)) {
            poster = oldE.poster;
        } else if (!ev.poster.isEmpty()) {
            poster = ev.poster;
        } else {
            poster = oldE != null ? oldE.poster : "";
        }
        List<String> candidates = !ev.candidates.isEmpty() ? ev.candidates
                : (oldE != null ? oldE.candidates : Collections.emptyList());
        String localPath = oldE != null ? oldE.localPath : "";
        return new MediaEntry(video, blobRef, image, imageBlobRef,
                poster, candidates, localPath);
    }

    /** blob 字节回传落盘后回填本地路径；状态条目不存在则拒绝（不凭空造条目） */
    public synchronized boolean setLocalPath(long accountId, String statusText, String path) {
        if (statusText == null || statusText.isEmpty() || path == null || path.isEmpty()) {
            return false;
        }
        Harvest old = load(accountId);
        if (old == null) return false;
        MediaEntry e = old.byStatus.get(statusText);
        if (e == null) return false;
        Map<String, MediaEntry> map = new LinkedHashMap<>(old.byStatus);
        map.put(statusText, new MediaEntry(
                e.video, e.blobRef, e.image, e.imageBlobRef,
                e.poster, e.candidates, path));
        prefs.putString(keyFor(accountId), toJson(new Harvest(old.name, map, old.updatedAt)));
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
                        map.put(status, entryFromJson(e, candidates));
                    }
                }
            }
            return new Harvest(optStringStrict(obj, "name"), map, obj.optLong("updatedAt", 0L));
        } catch (Exception ignored) {
            return null;
        }
    }

    /** 条目解析：新格式直接读分槽字段；旧格式只有 src，按类型归槽 */
    private static MediaEntry entryFromJson(JSONObject e, List<String> candidates) {
        String video = optStringStrict(e, "video");
        String blobRef = optStringStrict(e, "blobRef");
        String image = optStringStrict(e, "image");
        String imageBlobRef = optStringStrict(e, "imageBlobRef");
        String localPath = optStringStrict(e, "localPath");
        if (e.has("src")) {
            String oldSrc = optStringStrict(e, "src");
            if (isImageUrl(oldSrc)) {
                if (image.isEmpty()) image = oldSrc;
            } else if (isBlob(oldSrc)) {
                if (blobRef.isEmpty()) blobRef = oldSrc;
            } else if (!oldSrc.isEmpty() && video.isEmpty()) {
                video = oldSrc;
            }
        }
        if (isBlob(video)) { // 防御：video 槽若混进 blob，挪回 blobRef
            if (blobRef.isEmpty()) blobRef = video;
            video = "";
        }
        if (isBlob(image)) { // 防御：debug19 落盘的 image 槽可能混进 blob，挪到 imageBlobRef
            if (imageBlobRef.isEmpty()) imageBlobRef = image;
            image = "";
        }
        return new MediaEntry(video, blobRef, image, imageBlobRef,
                optStringStrict(e, "poster"), candidates, localPath);
    }

    private static String toJson(Harvest h) {
        try {
            JSONObject obj = new JSONObject();
            obj.put("name", h.name);
            obj.put("updatedAt", h.updatedAt);
            JSONObject byStatus = new JSONObject();
            for (Map.Entry<String, MediaEntry> e : h.byStatus.entrySet()) {
                JSONObject entry = new JSONObject();
                entry.put("video", e.getValue().video);
                entry.put("blobRef", e.getValue().blobRef);
                entry.put("image", e.getValue().image);
                entry.put("imageBlobRef", e.getValue().imageBlobRef);
                entry.put("poster", e.getValue().poster);
                JSONArray arr = new JSONArray();
                for (String c : e.getValue().candidates) arr.put(c);
                entry.put("candidates", arr);
                entry.put("localPath", e.getValue().localPath);
                byStatus.put(e.getKey(), entry);
            }
            obj.put("byStatus", byStatus);
            return obj.toString();
        } catch (Exception ignored) {
            return "";
        }
    }

    // ---------- 媒体挑选（纯函数） ----------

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

    /** 悬浮卡点击的步进回传（debug20）：页内触发脚本经桥报 step/ok/detail */
    public static final class ParsedTapStep {
        public final int step;
        public final boolean ok;
        public final String detail;

        ParsedTapStep(int step, boolean ok, String detail) {
            this.step = step;
            this.ok = ok;
            this.detail = detail == null ? "" : detail;
        }
    }

    public static ParsedTapStep parseTapStepJson(String json) {
        JSONObject obj = parseCharmObject(json, "tapStep");
        if (obj == null) return null;
        Object step = obj.opt("step");
        Object ok = obj.opt("ok");
        if (!(step instanceof Number) || !(ok instanceof Boolean)) return null;
        return new ParsedTapStep(((Number) step).intValue(), (Boolean) ok,
                optStringStrict(obj, "detail"));
    }

    private static PickedMedia firstKeyContaining(Harvest h, String needle) {
        for (Map.Entry<String, MediaEntry> e : h.byStatus.entrySet()) {
            if (e.getKey().contains(needle)) return new PickedMedia(e.getKey(), e.getValue());
        }
        return null;
    }

    /** 条目的可播地址序列：http(s) video 在前，其后 candidates 里的 http(s)，去重保序 */
    public static List<String> playableUrls(MediaEntry entry) {
        List<String> out = new ArrayList<>();
        if (entry == null) return out;
        if (isHttpUrl(entry.video)) out.add(entry.video);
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

    /**
     * 静帧图挑选（媒体链里 poster/image 同一路）：指定条目的 poster →
     * image，其次任一条目的 poster → image（字典序）。
     */
    public static String pickStillImage(Harvest h, PickedMedia preferred) {
        if (h == null) return null;
        if (preferred != null) {
            if (isHttpUrl(preferred.entry.poster)) return preferred.entry.poster;
            if (isHttpUrl(preferred.entry.image)) return preferred.entry.image;
        }
        for (MediaEntry e : h.byStatus.values()) {
            if (isHttpUrl(e.poster)) return e.poster;
            if (isHttpUrl(e.image)) return e.image;
        }
        return null;
    }

    /**
     * 是否需要触发 blob 字节回传（debug20 防饥饿口径）：video blobRef 与
     * imageBlobRef 任一存在、本地尚无落盘文件、且无任何 http(s) 可播
     * （video/candidates）或可显（image/poster）媒体时才触发。
     */
    public static boolean needsBlobFetch(MediaEntry e) {
        if (e == null) return false;
        if (e.blobRef.isEmpty() && e.imageBlobRef.isEmpty()) return false;
        if (!e.localPath.isEmpty()) return false;
        if (isHttpUrl(e.video) || isHttpUrl(e.image) || isHttpUrl(e.poster)) return false;
        for (String c : e.candidates) {
            if (isHttpUrl(c)) return false;
        }
        return true;
    }

    /**
     * blob 请求冷却键（debug20）：(账号|状态|video blobRef|image blobRef)
     * ——blobRef 变了就是新键、可立即再请求（修 debug19「同状态换了新
     * blobRef 仍被 60 秒冷却饿死」）；同一组 ref 不变时宿主侧仍按 60 秒
     * 冷却防重复触发。纯函数供单测与 MainActivity 共用。
     */
    public static String blobCooldownKey(long accountId, String statusText, MediaEntry e) {
        return accountId + "|" + (statusText == null ? "" : statusText)
                + "|" + (e == null ? "" : e.blobRef)
                + "|" + (e == null ? "" : e.imageBlobRef);
    }

    /** 是否有任一可直接用的媒体（本地文件 / http 视频/候选 / poster / image） */
    public static boolean hasUsableMedia(Harvest h) {
        if (h == null) return false;
        for (MediaEntry e : h.byStatus.values()) {
            if (!e.localPath.isEmpty()) return true;
            if (isHttpUrl(e.video) || isHttpUrl(e.poster) || isHttpUrl(e.image)) return true;
            for (String c : e.candidates) {
                if (isHttpUrl(c)) return true;
            }
        }
        return false;
    }
}
