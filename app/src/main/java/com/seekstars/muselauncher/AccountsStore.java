package com.seekstars.muselauncher;

import android.content.Context;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 账号元数据持久化。各账号的登录数据由 WebView Profile 负责持久化。
 *
 * 防损设计（M3）：
 * - 每次成功保存前，把上一次的 list 值滚动备份到 list_prev；
 * - list 解析失败时：原始值留底到 list_corrupt（可人工找回），并尝试从 list_prev 自愈；
 * - 单条账号数据损坏只跳过该条，不影响其余；
 * - loadNotice 通过 takeLoadNotice() 上抛给 UI 提示用户。
 */
public class AccountsStore {
    private static final String PREFS = "accounts";
    private static final String KEY_FULLSCREEN = "fullscreen";
    private static final String KEY_THEME = "theme_mode";
    private static final String KEY_DOWNLOAD_TREE_URI = "download_tree_uri";
    private static final String KEY_LAST_UPDATE_CHECK = "last_update_check_ms";
    private static final String KEY_SKIPPED_UPDATE_TAG = "skipped_update_tag";
    private static final String KEY_AUTO_APPROVE = "auto_approve";
    private static final String KEY_AUTO_APPROVE_LEVEL = "auto_approve_level";
    private static final String KEY_TASK_BOARD_ENABLED = "task_board_enabled";
    private static final String KEY_COMPLETION_SOUND = "completion_sound_enabled";
    private static final String KEY_LANGUAGE = "app_language";
    private static final String KEY_SYNC_ENABLED = "nas_sync_enabled";
    private static final String KEY_SYNC_KEY = "nas_sync_key";
    private static final String KEY_SYNC_USER = "nas_sync_user";
    private static final String KEY_SYNC_BASES = "nas_sync_bases";
    private static final String KEY_UPDATE_PROXY = "update_proxy";
    private static final String KEY_UPDATE_POPUP_MUTED_TAG = "update_popup_muted_tag";
    private static final String KEY_UPDATE_POPUP_MUTED_UNTIL = "update_popup_muted_until";
    private static final String KEY_SYNC_DEVICE_ID = "nas_sync_device_id";
    private static final String KEY_SYNC_LAST_AT = "nas_sync_last_at";
    private static final String KEY_SYNC_LAST_ERROR = "nas_sync_last_error";
    private static final String KEY_SYNC_LAST_NOTE = "nas_sync_last_note";
    private static final String KEY_SYNC_TOMBSTONES = "nas_sync_tombstones";
    private static final String KEY_SYNC_CK_HASHES = "nas_sync_ck_hashes";
    private static final String KEY_SYNC_STAMPED = "nas_sync_stamped";
    private static final String KEY_SYNC_ORDER_UPDATED_AT = "nas_sync_order_updated_at";
    /**
     * 同步基地址默认值：空。地址属用户个人基础设施信息，安装包不预置任何真实地址，
     * 由用户在设置里填自己的 NAS 地址；老用户本地已存的值不受影响（见 getSyncBases）。
     */
    public static final String DEFAULT_SYNC_BASES = "";

    private final KeyValueStore prefs;
    private final List<Account> accounts = new ArrayList<>();
    private long nextId = 1;
    private long currentId = -1;
    private String loadNotice;

    public AccountsStore(Context ctx) {
        this(new SharedPreferencesStore(ctx, PREFS));
    }

    /** 测试用：注入任意键值实现 */
    public AccountsStore(KeyValueStore store) {
        prefs = store;
        load();
    }

    public synchronized void reload() {
        load();
    }

    private void load() {
        loadNotice = null;
        accounts.clear();
        List<Account> parsed = AccountJsonCodec.fromJsonOrNull(prefs.getString("list", "[]"));
        if (parsed == null) {
            String raw = prefs.getString("list", "");
            if (raw != null && !raw.isEmpty() && !"[]".equals(raw)) {
                // 原始数据留底，避免被后续保存彻底覆盖，人工可找回
                prefs.putString("list_corrupt", raw);
                loadNotice = "corrupt";
            }
            // 尝试从上一次保存前的备份自愈
            List<Account> recovered = AccountJsonCodec.fromJsonOrNull(prefs.getString("list_prev", null));
            if (recovered != null && !recovered.isEmpty()) {
                accounts.addAll(recovered);
                loadNotice = "recovered";
                // 只写回 list 主键。此时 nextId/currentId 还没从磁盘读入，
                // 绝不能走完整 save()（会用字段默认值 nextId=1 覆盖真实值，造成 id 冲突）
                String json = AccountJsonCodec.toJson(accounts);
                if (json != null) prefs.putString("list", json);
            }
        } else {
            accounts.addAll(parsed);
        }
        nextId = prefs.getLong("nextId", 1);
        currentId = prefs.getLong("currentId", -1);
        if (accounts.isEmpty()) {
            currentId = -1;
        } else if (findById(currentId) == null) {
            currentId = accounts.get(0).id;
        }
    }

    public synchronized boolean save() {
        try {
            String json = AccountJsonCodec.toJson(accounts);
            if (json == null) return false;
            Map<String, Object> vals = new HashMap<>();
            String prevList = prefs.getString("list", null);
            if (prevList != null) vals.put("list_prev", prevList);
            vals.put("list", json);
            vals.put("nextId", nextId);
            vals.put("currentId", currentId);
            if (prefs.commitAll(vals)) return true;
        } catch (Exception ignored) {
        }
        load(); // 不发布未保存的账号配置或快捷方式令牌
        return false;
    }

    /**
     * 取走本次加载的结果提示：null=正常，"recovered"=已从备份自愈，"corrupt"=损坏已留底。
     * 取走后清空，避免重复提示。
     */
    public synchronized String takeLoadNotice() {
        String n = loadNotice;
        loadNotice = null;
        return n;
    }

    public synchronized List<Account> all() {
        return accounts;
    }

    public synchronized Account findById(long id) {
        for (Account a : accounts) {
            if (a.id == id) return a;
        }
        return null;
    }

    public synchronized long getCurrentId() {
        return currentId;
    }

    /** 新建账号，默认名 "Muse N"（N 与账号 id 一致）。 */
    public synchronized Account addDefault() {
        Account a = new Account(nextId, "Muse " + nextId);
        a.updatedAt = System.currentTimeMillis();
        nextId++;
        accounts.add(a);
        currentId = a.id;
        save();
        return a;
    }

    /**
     * 同步导入专用：新建账号并指定协议层 syncId（保留远端 id 不变），
     * 其余字段由调用方在返回的 Account 上填好后自行 save()。
     */
    public synchronized Account addWithSyncId(String syncId, String name) {
        Account a = new Account(nextId, name);
        a.syncId = syncId != null ? syncId : "";
        nextId++;
        accounts.add(a);
        if (currentId < 0) currentId = a.id;
        save();
        return a;
    }

    /** 按 syncId 找账号（同步层用）；syncId 为空时不匹配任何账号 */
    public synchronized Account findBySyncId(String syncId) {
        if (syncId == null || syncId.isEmpty()) return null;
        for (Account a : accounts) {
            String sid = a.syncId != null && !a.syncId.isEmpty() ? a.syncId : "acc-" + a.id;
            if (syncId.equals(sid)) return a;
        }
        return null;
    }

    /** 新建账号并继承指定代理（国内直连 muse.ai 不通，新环境沿用可用网络路径），返回新账号。 */
    public synchronized Account addDefault(String inheritProxy) {
        Account a = addDefault();
        if (inheritProxy != null && !inheritProxy.isEmpty()) {
            a.proxy = inheritProxy;
            // 继承的单代理同样按私有判定落到家里/外面，保持双地址语义一致
            ProxyResolver.migrateLegacy(a);
            save();
        }
        return a;
    }

    /** 新建账号并继承指定账号的双地址代理与模式，返回新账号。 */
    public synchronized Account addDefaultInheriting(Account inheritFrom) {
        Account a = addDefault();
        if (inheritFrom != null) {
            a.proxy = inheritFrom.proxy;
            a.proxyHome = inheritFrom.proxyHome;
            a.proxyOutside = inheritFrom.proxyOutside;
            a.proxyMode = ProxyResolver.normalizeMode(inheritFrom.proxyMode);
            ProxyResolver.migrateLegacy(a);
            save();
        }
        return a;
    }

    public synchronized boolean rename(long id, String name) {
        Account a = findById(id);
        if (a == null) return false;
        a.name = name;
        a.updatedAt = System.currentTimeMillis();
        return save();
    }

    /** 拖动排序：把账号从 fromIndex 移到 toIndex 并持久化（列表顺序即存储顺序） */
    public synchronized boolean move(int fromIndex, int toIndex) {
        if (fromIndex == toIndex
                || fromIndex < 0 || fromIndex >= accounts.size()
                || toIndex < 0 || toIndex >= accounts.size()) {
            return false;
        }
        Account a = accounts.remove(fromIndex);
        accounts.add(toIndex, a);
        return save();
    }

    /**
     * 同步层按协议顺序重排：orderedSyncIds 里命中的账号按该次序在前，
     * 未提及的按原相对顺序追加尾部，未知 id 忽略。顺序有变才写盘，返回是否有变化。
     */
    public synchronized boolean reorderBySyncIds(List<String> orderedSyncIds) {
        if (orderedSyncIds == null || orderedSyncIds.isEmpty()) return false;
        Map<String, Account> bySyncId = new HashMap<>();
        for (Account a : accounts) {
            String sid = a.syncId != null && !a.syncId.isEmpty() ? a.syncId : "acc-" + a.id;
            bySyncId.put(sid, a);
        }
        List<Account> reordered = new ArrayList<>(accounts.size());
        for (String sid : orderedSyncIds) {
            Account a = bySyncId.remove(sid);
            if (a != null) reordered.add(a);
        }
        for (Account a : accounts) {
            if (bySyncId.containsValue(a)) reordered.add(a);
        }
        if (reordered.equals(accounts)) return false;
        accounts.clear();
        accounts.addAll(reordered);
        return save();
    }

    public synchronized boolean remove(long id) {
        Account a = findById(id);
        if (a != null) accounts.remove(a);
        if (currentId == id) {
            currentId = accounts.isEmpty() ? -1 : accounts.get(0).id;
        }
        return save();
    }

    public synchronized void setCurrent(long id) {
        if (currentId == id) return; // 无变化不写盘
        currentId = id;
        // M4: 只写 currentId 独立键，不再全量序列化账号列表（账号多时切换零开销）
        prefs.putLong("currentId", id);
    }

    public boolean isFullscreen() {
        return prefs.getBoolean(KEY_FULLSCREEN, false);
    }

    public void setFullscreen(boolean v) {
        prefs.putBoolean(KEY_FULLSCREEN, v);
    }

    /** 默认夜间模式，切到日间存 "light"，切回夜间存 "dark" */
    public boolean isDarkTheme() {
        return !"light".equals(prefs.getString(KEY_THEME, "dark"));
    }

    public void setDarkTheme(boolean dark) {
        prefs.putString(KEY_THEME, dark ? "dark" : "light");
    }

    /** 自定义下载目录（SAF Tree URI）；空串表示使用默认目录（相册 / Download/Muse） */
    public String getDownloadTreeUri() {
        String v = prefs.getString(KEY_DOWNLOAD_TREE_URI, "");
        return v == null ? "" : v;
    }

    public void setDownloadTreeUri(String treeUri) {
        prefs.putString(KEY_DOWNLOAD_TREE_URI, treeUri == null ? "" : treeUri.trim());
    }

    public long getLastUpdateCheckAt() {
        return prefs.getLong(KEY_LAST_UPDATE_CHECK, 0L);
    }

    public void setLastUpdateCheckAt(long timestampMs) {
        prefs.putLong(KEY_LAST_UPDATE_CHECK, Math.max(0L, timestampMs));
    }

    public String getSkippedUpdateTag() {
        String v = prefs.getString(KEY_SKIPPED_UPDATE_TAG, "");
        return v == null ? "" : v;
    }

    public void setSkippedUpdateTag(String tag) {
        prefs.putString(KEY_SKIPPED_UPDATE_TAG, tag == null ? "" : tag.trim());
    }

    /**
     * 更新专用代理（检查更新 + 下载 APK 专用，格式与账号代理一致）：
     * 默认空 = 直连；独立偏好，不与任何账号代理混用。
     */
    public synchronized String getUpdateProxy() {
        String v = prefs.getString(KEY_UPDATE_PROXY, "");
        return v == null ? "" : v;
    }

    public synchronized void setUpdateProxy(String proxy) {
        prefs.putString(KEY_UPDATE_PROXY, proxy == null ? "" : proxy.trim());
    }

    /** 自动更新弹窗被关掉后静音的版本 tag；空 = 没有被静音的版本 */
    public synchronized String getUpdatePopupMutedTag() {
        String v = prefs.getString(KEY_UPDATE_POPUP_MUTED_TAG, "");
        return v == null ? "" : v;
    }

    /** 自动更新弹窗静音截止时间（ms）；与 muted tag 成对使用 */
    public synchronized long getUpdatePopupMutedUntil() {
        return prefs.getLong(KEY_UPDATE_POPUP_MUTED_UNTIL, 0L);
    }

    public synchronized void setUpdatePopupMuted(String tag, long untilMs) {
        prefs.putString(KEY_UPDATE_POPUP_MUTED_TAG, tag == null ? "" : tag.trim());
        prefs.putLong(KEY_UPDATE_POPUP_MUTED_UNTIL, Math.max(0L, untilMs));
    }

    /** 自动审批助手等级（0=关闭，1=仅当前页，2=多账号同步，3=全后台保活；默认 0） */
    public int getAutoApproveLevel() {
        long stored = prefs.getLong(KEY_AUTO_APPROVE_LEVEL, -1L);
        if (stored >= 0L) return AutoApproveHelper.clampLevel((int) stored);
        return prefs.getBoolean(KEY_AUTO_APPROVE, false)
                ? AutoApproveHelper.LEVEL_FOREGROUND
                : AutoApproveHelper.LEVEL_OFF;
    }

    public void setAutoApproveLevel(int level) {
        int clamped = AutoApproveHelper.clampLevel(level);
        prefs.putLong(KEY_AUTO_APPROVE_LEVEL, clamped);
        prefs.putBoolean(KEY_AUTO_APPROVE, clamped > AutoApproveHelper.LEVEL_OFF);
    }

    public boolean isAutoApproveEnabled() {
        return getAutoApproveLevel() > AutoApproveHelper.LEVEL_OFF;
    }

    public void setAutoApproveEnabled(boolean enabled) {
        setAutoApproveLevel(enabled ? AutoApproveHelper.LEVEL_FOREGROUND : AutoApproveHelper.LEVEL_OFF);
    }

    /** 主任务面板是否开启（默认关闭，仅在全局设置主动开启后启用任务探针与面板入口） */
    public synchronized boolean isTaskBoardEnabled() {
        return prefs.getBoolean(KEY_TASK_BOARD_ENABLED, false);
    }

    public synchronized void setTaskBoardEnabled(boolean enabled) {
        prefs.putBoolean(KEY_TASK_BOARD_ENABLED, enabled);
    }

    /** 任务完成提示音是否开启（默认开启；开启时与任务面板共用同一任务探针脚本上报完成事件） */
    public synchronized boolean isCompletionSoundEnabled() {
        return prefs.getBoolean(KEY_COMPLETION_SOUND, true);
    }

    public synchronized void setCompletionSoundEnabled(boolean enabled) {
        prefs.putBoolean(KEY_COMPLETION_SOUND, enabled);
    }

    // ---------- NAS 账号同步设置 ----------

    /** NAS 同步总开关（默认关闭，主动开启后才会在启动/账号变更时自动同步） */
    public synchronized boolean isSyncEnabled() {
        return prefs.getBoolean(KEY_SYNC_ENABLED, false);
    }

    public synchronized void setSyncEnabled(boolean enabled) {
        prefs.putBoolean(KEY_SYNC_ENABLED, enabled);
    }

    /** 同步口令：一物两用，既是同步文件加密口令也是 NAS 传输 Basic Auth 密码 */
    public synchronized String getSyncKey() {
        String v = prefs.getString(KEY_SYNC_KEY, "");
        return v == null ? "" : v;
    }

    public synchronized void setSyncKey(String key) {
        prefs.putString(KEY_SYNC_KEY, key == null ? "" : key);
    }

    /** 同步基地址列表（逗号分隔，按顺序尝试）；从未保存过 = 空（不预置任何地址） */
    public synchronized String getSyncBases() {
        String v = prefs.getString(KEY_SYNC_BASES, "");
        return v == null ? DEFAULT_SYNC_BASES : v;
    }

    public synchronized void setSyncBases(String bases) {
        prefs.putString(KEY_SYNC_BASES, bases == null ? "" : bases.trim());
    }

    /**
     * 同步用 WebDAV 用户名：默认空白。连接时空白回退协议默认用户名
     * （见 SyncHttpClient.resolveAuthUser），老用户无需补填即可继续同步；
     * 用自己 WebDAV 账号的用户填自己的用户名。
     */
    public synchronized String getSyncUser() {
        String v = prefs.getString(KEY_SYNC_USER, "");
        return v == null ? "" : v;
    }

    public synchronized void setSyncUser(String user) {
        prefs.putString(KEY_SYNC_USER, user == null ? "" : user.trim());
    }

    /** 本机同步设备 id（首次同步时生成并固定，写进同步文件供对端识别来源） */
    public synchronized String getSyncDeviceId() {
        String v = prefs.getString(KEY_SYNC_DEVICE_ID, "");
        return v == null ? "" : v;
    }

    public synchronized void setSyncDeviceId(String deviceId) {
        prefs.putString(KEY_SYNC_DEVICE_ID, deviceId == null ? "" : deviceId);
    }

    /** 上次同步成功时间（ms）；0 = 从未成功同步过 */
    public synchronized long getSyncLastAt() {
        return prefs.getLong(KEY_SYNC_LAST_AT, 0L);
    }

    public synchronized void setSyncLastAt(long timestampMs) {
        prefs.putLong(KEY_SYNC_LAST_AT, Math.max(0L, timestampMs));
    }

    /** 上次同步失败原因（成功后清空）；空 = 无失败记录 */
    public synchronized String getSyncLastError() {
        String v = prefs.getString(KEY_SYNC_LAST_ERROR, "");
        return v == null ? "" : v;
    }

    public synchronized void setSyncLastError(String error) {
        prefs.putString(KEY_SYNC_LAST_ERROR, error == null ? "" : error);
    }

    /** 上次同步的一次性提示（如自动合并了重复账号）；无提示为空，每轮同步按本轮结果覆写 */
    public synchronized String getSyncLastNote() {
        String v = prefs.getString(KEY_SYNC_LAST_NOTE, "");
        return v == null ? "" : v;
    }

    public synchronized void setSyncLastNote(String note) {
        prefs.putString(KEY_SYNC_LAST_NOTE, note == null ? "" : note);
    }

    /** 已删除账号的同步墓碑 JSON（SyncAccount 数组序列化，同步层维护） */
    public synchronized String getSyncTombstones() {
        String v = prefs.getString(KEY_SYNC_TOMBSTONES, "");
        return v == null ? "" : v;
    }

    public synchronized void setSyncTombstones(String json) {
        prefs.putString(KEY_SYNC_TOMBSTONES, json == null ? "" : json);
    }

    /** 各账号上次已同步 CK 的 sha256 指纹 JSON（判断本地 CK 是否有新变化，不存明文） */
    public synchronized String getSyncCkHashes() {
        String v = prefs.getString(KEY_SYNC_CK_HASHES, "");
        return v == null ? "" : v;
    }

    public synchronized void setSyncCkHashes(String json) {
        prefs.putString(KEY_SYNC_CK_HASHES, json == null ? "" : json);
    }

    /** 本地账号顺序最后一次变更时间（ms，拖动排序时盖）；0 = 从未排过序、不向对端提供顺序 */
    public synchronized long getSyncOrderUpdatedAt() {
        return prefs.getLong(KEY_SYNC_ORDER_UPDATED_AT, 0L);
    }

    public synchronized void setSyncOrderUpdatedAt(long timestampMs) {
        prefs.putLong(KEY_SYNC_ORDER_UPDATED_AT, Math.max(0L, timestampMs));
    }

    /** 是否已做过「首次启用同步」的本地时间戳盖章（避免老账号被远端空值覆盖） */
    public synchronized boolean isSyncStamped() {
        return prefs.getBoolean(KEY_SYNC_STAMPED, false);
    }

    public synchronized void setSyncStamped(boolean stamped) {
        prefs.putBoolean(KEY_SYNC_STAMPED, stamped);
    }

    /** 界面语言偏好：system（跟随系统，默认）/ zh（简体中文）/ en（English） */
    public synchronized String getLanguage() {
        return LocaleHelper.normalize(prefs.getString(KEY_LANGUAGE, LocaleHelper.LANG_SYSTEM));
    }

    public synchronized void setLanguage(String language) {
        prefs.putString(KEY_LANGUAGE, LocaleHelper.normalize(language));
    }
}
