package com.seekstars.muselauncher;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** 账号列表 JSON 编解码（纯 Java，可单元测试）。读取对损坏数据有容错。 */
final class AccountJsonCodec {

    private AccountJsonCodec() {
    }

    /** 序列化失败（理论上不会发生）返回 null，调用方应跳过本次写盘以保留旧数据 */
    static String toJson(List<Account> accounts) {
        try {
            JSONArray arr = new JSONArray();
            for (Account a : accounts) {
                JSONObject o = new JSONObject();
                o.put("id", a.id);
                o.put("name", a.name);
                o.put("avatar", a.avatar);
                o.put("hasImage", a.hasImage);
                o.put("has_background", a.hasBackground);
                if (a.shortcutToken != null) o.put("shortcut_token", a.shortcutToken);
                o.put("proxy_home", a.proxyHome);
                o.put("proxy_outside", a.proxyOutside);
                o.put("proxy_mode", ProxyResolver.normalizeMode(a.proxyMode));
                // 旧版兼容镜像：回退到旧版本时仍能用上一个代理（家里优先）
                String mirror = !a.proxyHome.isEmpty() ? a.proxyHome
                        : !a.proxyOutside.isEmpty() ? a.proxyOutside
                        : (a.proxy != null ? a.proxy : "");
                o.put("proxy", mirror);
                JSONArray tagArr = new JSONArray();
                for (String t : a.tags) tagArr.put(t);
                o.put("tags", tagArr);
                if (a.syncId != null && !a.syncId.isEmpty()) o.put("sync_id", a.syncId);
                o.put("updated_at", a.updatedAt);
                o.put("ck_updated_at", a.ckUpdatedAt);
                o.put("bg_updated_at", a.bgUpdatedAt);
                o.put("avatar_updated_at", a.avatarUpdatedAt);
                arr.put(o);
            }
            return arr.toString();
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 解析账号列表。
     *
     * @return 顶层不是合法 JSON 数组时返回 null（由调用方走备份恢复）；
     *         数组合法但某一条目字段损坏时跳过该条目，其余照常返回。
     */
    static List<Account> fromJsonOrNull(String raw) {
        if (raw == null) return null;
        JSONArray arr;
        try {
            arr = new JSONArray(raw);
        } catch (Exception e) {
            return null;
        }
        List<Account> out = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            try {
                JSONObject o = arr.getJSONObject(i);
                Account a = new Account(o.getLong("id"), o.getString("name"));
                a.avatar = o.optString("avatar", "m");
                a.hasImage = o.optBoolean("hasImage", false);
                a.hasBackground = o.optBoolean("has_background", false);
                Object token = o.opt("shortcut_token");
                a.shortcutToken = token instanceof String && !((String) token).isEmpty()
                        ? (String) token : null;
                a.proxy = o.optString("proxy", "");
                a.proxyHome = o.optString("proxy_home", "");
                a.proxyOutside = o.optString("proxy_outside", "");
                a.proxyMode = ProxyResolver.normalizeMode(o.optString("proxy_mode", ""));
                // 旧数据只有单 proxy 字段：按 host 私有判定迁入家里/外面
                ProxyResolver.migrateLegacy(a);
                // proxy 字段收敛为生效镜像（家里优先），供仍读它的旧路径使用
                a.proxy = !a.proxyHome.isEmpty() ? a.proxyHome
                        : !a.proxyOutside.isEmpty() ? a.proxyOutside : a.proxy;
                JSONArray tagArr = o.optJSONArray("tags");
                if (tagArr != null) {
                    for (int j = 0; j < tagArr.length(); j++) {
                        String t = tagArr.optString(j);
                        if (!t.isEmpty()) a.tags.add(t);
                    }
                }
                a.syncId = o.optString("sync_id", "");
                a.updatedAt = o.optLong("updated_at", 0L);
                a.ckUpdatedAt = o.optLong("ck_updated_at", 0L);
                a.bgUpdatedAt = o.optLong("bg_updated_at", 0L);
                a.avatarUpdatedAt = o.optLong("avatar_updated_at", 0L);
                out.add(a);
            } catch (Exception ignoredEntry) {
                // 单条损坏不影响其余条目
            }
        }
        return out;
    }
}
