package com.seekstars.muselauncher;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * NAS 同步协议里的单账号记录（与 Windows 端同一套 JSON 结构，双端互通）。
 *
 * 与本地 {@link Account} 的对应关系：
 * - id 是协议层字符串 id（本地 Account.syncId），不是本地 long id；
 * - tags 在协议里是逗号拼接的字符串（本地是 List），互转在本类完成；
 * - ck / ckUpdatedAt 独立于账号字段合并；bgSha256 / bgUpdatedAt 独立描述背景图；
 * - avatarSha256 / avatarUpdatedAt 独立描述头像图片（avatar 字段本身只是文字头像，
 *   图片本体走独立文件 av_<id>.png 传输，与背景图的 bg_<id>.jpg 同机制）；
 * - deleted=true 是删除墓碑：账号本体已删，但记录要留在同步文件里让对端知道。
 *
 * 本类纯 Java（仅 org.json），可单元测试。
 */
final class SyncAccount {
    String id = "";
    String name = "";
    /** 协议格式：逗号拼接的标签字符串 */
    String tags = "";
    String avatar = "";
    String proxyHome = "";
    String proxyOutside = "";
    String proxyMode = ProxyResolver.MODE_AUTO;
    boolean hasBackground;
    String bgSha256 = "";
    long bgUpdatedAt;
    boolean hasAvatar;
    String avatarSha256 = "";
    long avatarUpdatedAt;
    String ck = "";
    long ckUpdatedAt;
    long updatedAt;
    boolean deleted;

    /** 运行时标记（不序列化）：false = 本地 CK 读不到（档案未创建），ck 值未知、不可作为合并来源 */
    boolean ckKnown = true;

    SyncAccount() {
    }

    SyncAccount copy() {
        SyncAccount c = new SyncAccount();
        c.id = id;
        c.name = name;
        c.tags = tags;
        c.avatar = avatar;
        c.proxyHome = proxyHome;
        c.proxyOutside = proxyOutside;
        c.proxyMode = proxyMode;
        c.hasBackground = hasBackground;
        c.bgSha256 = bgSha256;
        c.bgUpdatedAt = bgUpdatedAt;
        c.hasAvatar = hasAvatar;
        c.avatarSha256 = avatarSha256;
        c.avatarUpdatedAt = avatarUpdatedAt;
        c.ck = ck;
        c.ckUpdatedAt = ckUpdatedAt;
        c.updatedAt = updatedAt;
        c.deleted = deleted;
        c.ckKnown = ckKnown;
        return c;
    }

    /** 全字段内容比较（不含运行时标记 ckKnown），供合并器判断合并结果是否改变了远端文档 */
    boolean sameContentAs(SyncAccount o) {
        if (o == null) return false;
        return id.equals(o.id) && name.equals(o.name) && tags.equals(o.tags)
                && avatar.equals(o.avatar) && proxyHome.equals(o.proxyHome)
                && proxyOutside.equals(o.proxyOutside) && proxyMode.equals(o.proxyMode)
                && hasBackground == o.hasBackground && bgSha256.equals(o.bgSha256)
                && bgUpdatedAt == o.bgUpdatedAt
                && hasAvatar == o.hasAvatar && avatarSha256.equals(o.avatarSha256)
                && avatarUpdatedAt == o.avatarUpdatedAt && ck.equals(o.ck)
                && ckUpdatedAt == o.ckUpdatedAt && updatedAt == o.updatedAt
                && deleted == o.deleted;
    }

    JSONObject toJson() throws Exception {
        JSONObject o = new JSONObject();
        o.put("id", id);
        o.put("name", name);
        o.put("tags", tags);
        o.put("avatar", avatar);
        o.put("proxyHome", proxyHome);
        o.put("proxyOutside", proxyOutside);
        o.put("proxyMode", ProxyResolver.normalizeMode(proxyMode));
        o.put("hasBackground", hasBackground);
        o.put("bgSha256", bgSha256);
        o.put("bgUpdatedAt", bgUpdatedAt);
        o.put("hasAvatar", hasAvatar);
        o.put("avatarSha256", avatarSha256);
        o.put("avatarUpdatedAt", avatarUpdatedAt);
        o.put("ck", ck);
        o.put("ckUpdatedAt", ckUpdatedAt);
        o.put("updatedAt", updatedAt);
        o.put("deleted", deleted);
        return o;
    }

    static SyncAccount fromJson(JSONObject o) {
        if (o == null) return null;
        String id = o.optString("id", "");
        if (id.isEmpty()) return null;
        SyncAccount a = new SyncAccount();
        a.id = id;
        a.name = o.optString("name", "");
        a.tags = o.optString("tags", "");
        a.avatar = o.optString("avatar", "");
        a.proxyHome = o.optString("proxyHome", "");
        a.proxyOutside = o.optString("proxyOutside", "");
        a.proxyMode = ProxyResolver.normalizeMode(o.optString("proxyMode", ""));
        a.hasBackground = o.optBoolean("hasBackground", false);
        a.bgSha256 = o.optString("bgSha256", "");
        a.bgUpdatedAt = o.optLong("bgUpdatedAt", 0L);
        // 旧文档没有头像图片字段：opt 默认即「无头像」，向后兼容
        a.hasAvatar = o.optBoolean("hasAvatar", false);
        a.avatarSha256 = o.optString("avatarSha256", "");
        a.avatarUpdatedAt = o.optLong("avatarUpdatedAt", 0L);
        a.ck = o.optString("ck", "");
        a.ckUpdatedAt = o.optLong("ckUpdatedAt", 0L);
        a.updatedAt = o.optLong("updatedAt", 0L);
        a.deleted = o.optBoolean("deleted", false);
        return a;
    }

    // ---------- 标签互转 ----------

    /** 本地标签列表 → 协议字符串（英文逗号拼接，与配置页输入格式一致） */
    static String tagsToString(List<String> tags) {
        if (tags == null || tags.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (String t : tags) {
            if (t == null || t.isEmpty()) continue;
            if (sb.length() > 0) sb.append(',');
            sb.append(t);
        }
        return sb.toString();
    }

    /** 协议字符串 → 本地标签列表（中英文逗号都认，单标签截断 8 字，与配置页规则一致） */
    static List<String> tagsFromString(String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null || raw.isEmpty()) return out;
        for (String part : raw.split("[,，]")) {
            String t = part.trim();
            if (t.isEmpty()) continue;
            out.add(t.length() > 8 ? t.substring(0, 8) : t);
        }
        return out;
    }

    // ---------- 整份同步文档 ----------

    /**
     * 同步文件明文文档：{version, deviceId, updatedAt, accounts[]}，
     * 可选 accountOrder（syncId 数组）+ orderUpdatedAt（ms）描述账号列表顺序，
     * 仅在某端真正提供顺序时才写出（旧端解析时天然忽略未知字段）。
     */
    static final class Doc {
        String deviceId = "";
        long updatedAt;
        final List<SyncAccount> accounts = new ArrayList<>();
        /** 账号顺序（syncId 列表）；null = 本文档未提供顺序 */
        List<String> accountOrder;
        long orderUpdatedAt;
    }

    static String docToJson(Doc doc) throws Exception {
        JSONObject root = new JSONObject();
        root.put("version", 1);
        root.put("deviceId", doc.deviceId != null ? doc.deviceId : "");
        root.put("updatedAt", doc.updatedAt);
        JSONArray arr = new JSONArray();
        for (SyncAccount a : doc.accounts) arr.put(a.toJson());
        root.put("accounts", arr);
        if (doc.accountOrder != null) {
            JSONArray order = new JSONArray();
            for (String id : doc.accountOrder) order.put(id);
            root.put("accountOrder", order);
            root.put("orderUpdatedAt", doc.orderUpdatedAt);
        }
        return root.toString();
    }

    /** 解析同步文档；顶层结构损坏返回 null，单条账号损坏跳过该条 */
    static Doc docFromJson(String raw) {
        if (raw == null) return null;
        JSONObject root;
        try {
            root = new JSONObject(raw);
        } catch (Exception e) {
            return null;
        }
        if (root.optInt("version", 0) != 1) return null;
        Doc doc = new Doc();
        doc.deviceId = root.optString("deviceId", "");
        doc.updatedAt = root.optLong("updatedAt", 0L);
        JSONArray arr = root.optJSONArray("accounts");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                SyncAccount a = fromJson(arr.optJSONObject(i));
                if (a != null) doc.accounts.add(a);
            }
        }
        // 可选顺序字段：缺失/类型不对 = 未提供（accountOrder 保持 null），不影响其余解析
        JSONArray order = root.optJSONArray("accountOrder");
        if (order != null) {
            List<String> ids = new ArrayList<>();
            for (int i = 0; i < order.length(); i++) {
                String id = order.optString(i, "");
                if (!id.isEmpty()) ids.add(id);
            }
            doc.accountOrder = ids;
            doc.orderUpdatedAt = root.optLong("orderUpdatedAt", 0L);
        }
        return doc;
    }

    /** 墓碑列表的本地持久化（JSON 数组，无文档头） */
    static String listToJson(List<SyncAccount> accounts) throws Exception {
        JSONArray arr = new JSONArray();
        for (SyncAccount a : accounts) arr.put(a.toJson());
        return arr.toString();
    }

    static List<SyncAccount> listFromJson(String raw) {
        List<SyncAccount> out = new ArrayList<>();
        if (raw == null || raw.isEmpty()) return out;
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                SyncAccount a = fromJson(arr.optJSONObject(i));
                if (a != null) out.add(a);
            }
        } catch (Exception ignored) {
        }
        return out;
    }
}
