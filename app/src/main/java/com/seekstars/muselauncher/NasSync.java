package com.seekstars.muselauncher;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import androidx.webkit.Profile;
import androidx.webkit.ProfileStore;

import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * NAS 账号同步引擎（Android 侧编排层）：把本地账号快照与 NAS 上的加密同步文件
 * （MLSYNC1，协议见 {@link SyncCrypto} / {@link SyncAccount} / {@link SyncMerger}）
 * 拉齐，规则与 Windows 端完全一致。
 *
 * 线程模型：{@link #start} 必须在主线程调用（读各账号 Profile 的 Cookie 只能在主线程）；
 * 网络与加解密在后台线程；合并结果回主线程应用（写存储、导入 CK、落背景图）。
 * 同步失败只记状态（AccountsStore 的 syncLastError），不弹窗；手动触发时由 Host 决定是否 toast。
 *
 * CK 新鲜度判断：本地不存 CK 明文，只存上次已同步 CK 的 sha256 指纹；
 * 实时 Cookie 与指纹不一致 = 本地登录态有新变化，把 ckUpdatedAt 盖为当前时间参与合并。
 */
final class NasSync {

    interface Host {
        AccountsStore store();

        Context context();

        /** 主线程：读每个账号档案当前的 muse.ai Cookie 头；档案不存在/读不到的账号不要放进 map（表示未知） */
        Map<Long, String> readLiveCookies();

        /** 主线程：这些本地账号已被同步删除，WebView 等 UI 资源由 Host 清理（数据层已处理完） */
        void handleRemovedAccounts(Set<Long> localIds);

        /** 主线程：本地数据有变更，刷新账号列表等 UI */
        void dataChanged();

        /** 主线程：本轮结束。error == null 表示成功；manual 表示用户手动触发（可 toast 结果） */
        void finished(String error, boolean manual);
    }

    private static final AtomicBoolean IN_FLIGHT = new AtomicBoolean(false);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static Runnable pendingDelayed;

    private NasSync() {
    }

    static String syncIdFor(Account a) {
        return a.syncId != null && !a.syncId.isEmpty() ? a.syncId : "acc-" + a.id;
    }

    /** 账号增删改后的防抖同步（1.5 秒内多次变更只跑一轮）；未启用时直接忽略 */
    static void requestDelayed(Host host) {
        if (!host.store().isSyncEnabled()) return;
        if (pendingDelayed != null) MAIN.removeCallbacks(pendingDelayed);
        pendingDelayed = () -> {
            pendingDelayed = null;
            start(host, false);
        };
        MAIN.postDelayed(pendingDelayed, 1500L);
    }

    /**
     * 本地删号时登记墓碑（仅同步启用时），让删除能传播到对端；
     * 必须在账号从存储移除前调用（需要读它的字段），或传入已捕获的账号对象。
     */
    static void recordDeletion(AccountsStore store, Account a) {
        if (a == null || !store.isSyncEnabled()) return;
        SyncAccount tomb = new SyncAccount();
        tomb.id = syncIdFor(a);
        tomb.name = a.name;
        tomb.tags = SyncAccount.tagsToString(a.tags);
        tomb.avatar = a.avatar;
        tomb.proxyHome = a.proxyHome;
        tomb.proxyOutside = a.proxyOutside;
        tomb.proxyMode = a.proxyMode;
        tomb.ckUpdatedAt = a.ckUpdatedAt;
        tomb.avatarUpdatedAt = a.avatarUpdatedAt;
        tomb.updatedAt = System.currentTimeMillis();
        tomb.deleted = true;
        List<SyncAccount> list = SyncAccount.listFromJson(store.getSyncTombstones());
        list.removeIf(x -> x.id.equals(tomb.id));
        list.add(tomb);
        try {
            store.setSyncTombstones(SyncAccount.listToJson(list));
        } catch (Exception ignored) {
        }
    }

    /** 首次启用同步时盖章：本地账号 updatedAt 统一盖为当前时间，避免老账号被远端空值覆盖 */
    static void stampForFirstEnable(AccountsStore store) {
        if (store.isSyncStamped()) return;
        long now = System.currentTimeMillis();
        for (Account a : store.all()) {
            if (a.syncId == null || a.syncId.isEmpty()) a.syncId = "acc-" + a.id;
            a.updatedAt = now;
            if (a.hasBackground && a.bgUpdatedAt == 0) a.bgUpdatedAt = now;
            if (a.hasImage && a.avatarUpdatedAt == 0) a.avatarUpdatedAt = now;
        }
        store.save();
        store.setSyncStamped(true);
    }

    static String deviceId(AccountsStore store) {
        String id = store.getSyncDeviceId();
        if (id == null || id.isEmpty()) {
            id = UUID.randomUUID().toString();
            store.setSyncDeviceId(id);
        }
        return id;
    }

    static List<String> parseBases(AccountsStore store) {
        List<String> out = new ArrayList<>();
        String raw = store.getSyncBases();
        if (raw != null) {
            for (String part : raw.split("[,\\s]+")) {
                String b = part.trim();
                if (b.startsWith("http://") || b.startsWith("https://")) out.add(b);
            }
        }
        return out;
    }

    /** 启动一轮同步。必须在主线程调用。未启用/无口令时静默记状态（手动触发会回调 finished 报原因）。 */
    static void start(final Host host, final boolean manual) {
        final AccountsStore store = host.store();
        final Context ctx = host.context();
        if (!store.isSyncEnabled()) {
            if (manual) host.finished(ctx.getString(R.string.err_sync_disabled), true);
            return;
        }
        final String password = store.getSyncKey();
        if (password.isEmpty()) {
            String err = ctx.getString(R.string.err_sync_no_key);
            store.setSyncLastError(err);
            if (manual) host.finished(err, true);
            return;
        }
        if (!IN_FLIGHT.compareAndSet(false, true)) return; // 已有一轮在跑，本轮跳过

        // ---- 主线程：构建本地快照（字段 + 实时 CK；背景字节留到后台线程读） ----
        boolean idDirty = false;
        for (Account a : store.all()) {
            if (a.syncId == null || a.syncId.isEmpty()) {
                a.syncId = "acc-" + a.id;
                idDirty = true;
            }
        }
        if (idDirty) store.save();
        final Map<Long, String> liveCk = host.readLiveCookies();
        final List<LocalSnap> snaps = new ArrayList<>();
        for (Account a : store.all()) {
            LocalSnap s = new LocalSnap();
            s.localId = a.id;
            SyncAccount rec = new SyncAccount();
            rec.id = a.syncId;
            rec.name = a.name;
            rec.tags = SyncAccount.tagsToString(a.tags);
            rec.avatar = a.avatar;
            rec.proxyHome = a.proxyHome;
            rec.proxyOutside = a.proxyOutside;
            rec.proxyMode = ProxyResolver.normalizeMode(a.proxyMode);
            rec.bgUpdatedAt = a.bgUpdatedAt;
            rec.avatarUpdatedAt = a.avatarUpdatedAt;
            rec.ckUpdatedAt = a.ckUpdatedAt;
            rec.updatedAt = a.updatedAt;
            s.rec = rec;
            snaps.add(s);
        }
        final List<SyncAccount> tombstones = SyncAccount.listFromJson(store.getSyncTombstones());
        final List<String> bases = parseBases(store);
        final String deviceId = deviceId(store);
        // 本地顺序快照：只有真正拖动排过序（orderUpdatedAt > 0）才算「提供顺序」参与竞争
        final long localOrderTs = store.getSyncOrderUpdatedAt();
        final List<String> localOrder;
        if (localOrderTs > 0) {
            List<String> ids = new ArrayList<>();
            for (Account a : store.all()) ids.add(syncIdFor(a));
            localOrder = ids;
        } else {
            localOrder = null;
        }

        new Thread(() -> {
            try {
                SyncOutcome outcome = doSync(ctx, store, password, bases, deviceId,
                        snaps, tombstones, liveCk, localOrder, localOrderTs);
                MAIN.post(() -> {
                    IN_FLIGHT.set(false);
                    applyResult(host, outcome);
                    store.setSyncLastAt(System.currentTimeMillis());
                    store.setSyncLastError("");
                    store.setSyncLastNote(outcome.dedupNote);
                    host.finished(null, manual);
                });
            } catch (Exception e) {
                final String err = describeError(ctx, e);
                MAIN.post(() -> {
                    IN_FLIGHT.set(false);
                    store.setSyncLastError(err);
                    host.finished(err, manual);
                });
            }
        }, "nas-sync").start();
    }

    private static final class LocalSnap {
        long localId;
        SyncAccount rec;
    }

    private static final class SyncOutcome {
        List<SyncAccount> merged;
        Map<String, byte[]> downloadedBg;
        Map<String, byte[]> downloadedAv;
        Set<String> importCkIds;
        /** 胜出的账号顺序（syncId 列表）；null = 两边都未提供，本地顺序不动 */
        List<String> winnerOrder;
        long orderUpdatedAt;
        /** 本轮自动合并重复账号的提示文案；无合并时为 "" */
        String dedupNote = "";
    }

    /** 后台线程：补全快照（背景/头像指纹、CK 新鲜度）→ 拉远端 → 合并 → 传背景/头像 → 回写文档 → 下载背景/头像 */
    private static SyncOutcome doSync(Context ctx, AccountsStore store, String password,
                                      List<String> bases, String deviceId,
                                      List<LocalSnap> snaps, List<SyncAccount> tombstones,
                                      Map<Long, String> liveCk,
                                      List<String> localOrder, long localOrderTs) throws Exception {
        long now = System.currentTimeMillis();
        Map<String, byte[]> localBgBytes = new HashMap<>();
        Map<String, byte[]> localAvBytes = new HashMap<>();
        JSONObject ckHashes = parseJsonObject(store.getSyncCkHashes());
        List<SyncAccount> local = new ArrayList<>();
        for (LocalSnap s : snaps) {
            SyncAccount rec = s.rec;
            byte[] bg = BackgroundStore.savedBytes(ctx, s.localId);
            // 背景以实际文件为准：账号声称有图但文件不在，按无图参与合并（sha 也置空）
            Account owner = store.findById(s.localId);
            if (owner != null && owner.hasBackground && bg != null) {
                rec.hasBackground = true;
                rec.bgSha256 = SyncCrypto.sha256Hex(bg);
                localBgBytes.put(rec.id, bg);
            } else {
                rec.hasBackground = false;
                rec.bgSha256 = "";
            }
            byte[] av = AvatarStore.savedBytes(ctx, s.localId);
            // 头像同理以实际文件为准：声称有图但文件不在，按无头像参与合并
            if (owner != null && owner.hasImage && av != null) {
                rec.hasAvatar = true;
                rec.avatarSha256 = SyncCrypto.sha256Hex(av);
                localAvBytes.put(rec.id, av);
            } else {
                rec.hasAvatar = false;
                rec.avatarSha256 = "";
            }
            String live = liveCk.get(s.localId);
            if (live == null) {
                rec.ck = "";
                rec.ckKnown = false; // 档案不存在/读不到：CK 未知，不作为合并来源
            } else {
                rec.ck = live;
                rec.ckKnown = true;
                if (!live.isEmpty()) {
                    String hash = SyncCrypto.sha256Hex(live.getBytes(StandardCharsets.UTF_8));
                    if (!hash.equals(ckHashes.optString(rec.id, ""))) {
                        rec.ckUpdatedAt = now; // 本地登录态变了（新登录/换号），按最新参与合并
                    }
                }
            }
            local.add(rec);
        }
        local.addAll(tombstones);

        SyncHttpClient.Session session = SyncHttpClient.openSession(
                bases, store.getSyncUser(), password);
        List<SyncAccount> remote = new ArrayList<>();
        SyncAccount.Doc remoteDoc = null;
        if (session.docBytes != null) {
            byte[] plain;
            try {
                plain = SyncCrypto.decrypt(password, session.docBytes);
            } catch (Exception e) {
                throw new SyncFailure(ctx.getString(R.string.err_sync_bad_file));
            }
            remoteDoc = SyncAccount.docFromJson(
                    new String(plain, StandardCharsets.UTF_8));
            if (remoteDoc == null) {
                throw new SyncFailure(ctx.getString(R.string.err_sync_bad_file));
            }
            remote = remoteDoc.accounts;
        }

        SyncMerger.Result merged = SyncMerger.merge(local, remote);
        // 顺序独立合并：远端文档没有顺序字段时按未提供处理（不改本地顺序）
        SyncMerger.OrderResult orderResult = SyncMerger.mergeOrder(
                localOrder, localOrderTs,
                remoteDoc != null ? remoteDoc.accountOrder : null,
                remoteDoc != null ? remoteDoc.orderUpdatedAt : 0L);

        for (String id : merged.uploadBgIds) {
            byte[] bytes = localBgBytes.get(id);
            if (bytes != null) {
                SyncHttpClient.put(session.base, SyncHttpClient.bgPath(id), bytes,
                        session.user, password);
            }
        }
        for (String id : merged.uploadAvIds) {
            byte[] bytes = localAvBytes.get(id);
            if (bytes != null) {
                SyncHttpClient.put(session.base, SyncHttpClient.avPath(id), bytes,
                        session.user, password);
            }
        }
        if (merged.docChanged || orderResult.docChanged) {
            SyncAccount.Doc out = new SyncAccount.Doc();
            out.deviceId = deviceId;
            out.updatedAt = now;
            out.accounts.addAll(merged.merged);
            out.accountOrder = orderResult.winnerOrder;
            out.orderUpdatedAt = orderResult.orderUpdatedAt;
            byte[] encrypted = SyncCrypto.encrypt(password,
                    SyncAccount.docToJson(out).getBytes(StandardCharsets.UTF_8));
            SyncHttpClient.put(session.base, SyncHttpClient.DOC_PATH, encrypted,
                    session.user, password);
        }
        // 远端头像文件清理（尽力而为）：账号已删（墓碑）或头像已被清除（合并结果无头像
        // 而远端文档曾声明有头像）时删掉 av_ 文件，避免陈旧文件残留被误用；
        // 失败不拖垮整轮同步——文档字段才是权威，下载按 sha 驱动，残留文件本身无害。
        Map<String, SyncAccount> remoteById = new HashMap<>();
        for (SyncAccount rec : remote) remoteById.put(rec.id, rec);
        for (SyncAccount rec : merged.merged) {
            SyncAccount remoteRec = remoteById.get(rec.id);
            boolean stale = rec.deleted
                    || (!rec.hasAvatar && remoteRec != null && remoteRec.hasAvatar);
            if (!stale) continue;
            try {
                SyncHttpClient.delete(session.base, SyncHttpClient.avPath(rec.id),
                        session.user, password);
            } catch (IOException ignored) {
            }
        }
        Map<String, byte[]> downloadedBg = new HashMap<>();
        for (String id : merged.downloadBgIds) {
            try {
                byte[] bytes = SyncHttpClient.get(session.base,
                        SyncHttpClient.bgPath(id), session.user, password);
                if (bytes != null) downloadedBg.put(id, bytes);
            } catch (IOException ignored) {
                // 背景图拉不到不拖垮整轮同步：本地先保持原状，下一轮按 sha 不一致自动重试
            }
        }
        Map<String, SyncAccount> mergedById = new HashMap<>();
        for (SyncAccount rec : merged.merged) mergedById.put(rec.id, rec);
        Map<String, byte[]> downloadedAv = new HashMap<>();
        for (String id : merged.downloadAvIds) {
            try {
                byte[] bytes = SyncHttpClient.get(session.base,
                        SyncHttpClient.avPath(id), session.user, password);
                SyncAccount rec = mergedById.get(id);
                // 字节与文档声明的指纹一致才算数：损坏/串图按没下到处理，下一轮自动重试
                if (bytes != null && rec != null
                        && SyncCrypto.sha256Hex(bytes).equals(rec.avatarSha256)) {
                    downloadedAv.put(id, bytes);
                }
            } catch (IOException ignored) {
                // 头像拉不到不拖垮整轮同步：本地先保持原状，下一轮自动重试
            }
        }
        SyncOutcome outcome = new SyncOutcome();
        outcome.merged = merged.merged;
        outcome.downloadedBg = downloadedBg;
        outcome.downloadedAv = downloadedAv;
        outcome.importCkIds = merged.importCkIds;
        outcome.winnerOrder = orderResult.winnerOrder;
        outcome.orderUpdatedAt = orderResult.orderUpdatedAt;
        if (!merged.dedupedNames.isEmpty()) {
            outcome.dedupNote = ctx.getString(R.string.sync_dedup_note,
                    String.join(", ", merged.dedupedNames));
        }
        return outcome;
    }

    /** 主线程：把合并结果落到本地存储/档案/背景文件，并更新墓碑与 CK 指纹 */
    private static void applyResult(Host host, SyncOutcome outcome) {
        Context ctx = host.context();
        AccountsStore store = host.store();
        Map<String, SyncAccount> mergedById = new LinkedHashMap<>();
        for (SyncAccount rec : outcome.merged) mergedById.put(rec.id, rec);

        List<SyncAccount> tombstones = new ArrayList<>();
        Set<Long> removedIds = new LinkedHashSet<>();
        boolean dirty = false;
        for (SyncAccount rec : outcome.merged) {
            if (rec.deleted) {
                tombstones.add(rec);
                Account localAcc = store.findBySyncId(rec.id);
                if (localAcc != null) {
                    long lid = localAcc.id;
                    store.remove(lid);
                    BackgroundStore.clear(ctx, lid);
                    AvatarStore.clear(ctx, lid);
                    wipeProfile(lid);
                    removedIds.add(lid);
                    dirty = true;
                }
                continue;
            }
            Account localAcc = store.findBySyncId(rec.id);
            // 改前快照：applyFields 会把 hasImage 覆盖成合并结果，下方清头像文件要按改前状态判定
            boolean hadImage = localAcc != null && localAcc.hasImage;
            if (localAcc == null) {
                localAcc = store.addWithSyncId(rec.id, rec.name);
                applyFields(localAcc, rec);
                dirty = true;
            } else if (fieldsDiffer(localAcc, rec)) {
                applyFields(localAcc, rec);
                dirty = true;
            }
            byte[] bg = outcome.downloadedBg.get(rec.id);
            if (bg != null) {
                if (BackgroundStore.persist(ctx, localAcc.id, bg) && !localAcc.hasBackground) {
                    localAcc.hasBackground = true;
                    dirty = true;
                }
            } else if (!rec.hasBackground && localAcc.hasBackground) {
                BackgroundStore.clear(ctx, localAcc.id);
                localAcc.hasBackground = false;
                dirty = true;
            }
            byte[] av = outcome.downloadedAv.get(rec.id);
            if (av != null) {
                if (AvatarStore.persist(ctx, localAcc.id, av) && !localAcc.hasImage) {
                    localAcc.hasImage = true;
                    dirty = true;
                }
            } else if (!rec.hasAvatar && hadImage) {
                // 合并结果无头像而本地曾有图：清除传播到本机——删本地头像文件并落旗
                AvatarStore.clear(ctx, localAcc.id);
                if (localAcc.hasImage) {
                    localAcc.hasImage = false;
                    dirty = true;
                }
            }
        }
        try {
            store.setSyncTombstones(SyncAccount.listToJson(tombstones));
        } catch (Exception ignored) {
        }
        // 顺序应用：胜出顺序落到本地列表——顺序里没有的账号按原相对顺序追加尾部，
        // 已删除/不存在的 id 忽略（applyOrder 语义）；本地时间戳跟随合并结果推进
        if (outcome.winnerOrder != null) {
            List<String> currentOrder = new ArrayList<>();
            for (Account a : store.all()) currentOrder.add(syncIdFor(a));
            List<String> applied = SyncMerger.applyOrder(currentOrder, outcome.winnerOrder);
            if (!applied.equals(currentOrder)) {
                store.reorderBySyncIds(applied);
            }
        }
        if (outcome.orderUpdatedAt > store.getSyncOrderUpdatedAt()) {
            store.setSyncOrderUpdatedAt(outcome.orderUpdatedAt);
        }
        // CK 指纹跟随合并结果（只存指纹不存明文），供下一轮判断本地登录态是否变化
        JSONObject hashes = new JSONObject();
        for (SyncAccount rec : outcome.merged) {
            if (!rec.deleted && rec.ck != null && !rec.ck.isEmpty()) {
                try {
                    hashes.put(rec.id,
                            SyncCrypto.sha256Hex(rec.ck.getBytes(StandardCharsets.UTF_8)));
                } catch (Exception ignored) {
                }
            }
        }
        store.setSyncCkHashes(hashes.toString());
        if (dirty) store.save();
        if (!removedIds.isEmpty()) host.handleRemovedAccounts(removedIds);

        // CK 导入：走粘贴 CK 的同一条管线写进档案；成功后才推进本地 ckUpdatedAt，失败留待下一轮重试
        for (String syncId : outcome.importCkIds) {
            SyncAccount rec = mergedById.get(syncId);
            Account localAcc = rec != null ? store.findBySyncId(syncId) : null;
            if (rec == null || localAcc == null || rec.ck == null || rec.ck.isEmpty()) continue;
            CookieImportHelper.ParseResult parsed = CookieImportHelper.parse(rec.ck);
            if (parsed.error != null) continue;
            final long lid = localAcc.id;
            final long ckTs = rec.ckUpdatedAt;
            CookieImportHelper.importIntoProfile(lid, parsed.cookies, (imported, error) -> {
                if (error == null) {
                    Account a = store.findById(lid);
                    if (a != null && a.ckUpdatedAt < ckTs) {
                        a.ckUpdatedAt = ckTs;
                        store.save();
                    }
                }
            });
        }
        host.dataChanged();
    }

    private static boolean fieldsDiffer(Account a, SyncAccount rec) {
        return !safe(a.name).equals(rec.name)
                || !SyncAccount.tagsToString(a.tags).equals(rec.tags)
                || !safe(a.avatar).equals(rec.avatar)
                || !safe(a.proxyHome).equals(rec.proxyHome)
                || !safe(a.proxyOutside).equals(rec.proxyOutside)
                || !ProxyResolver.normalizeMode(a.proxyMode).equals(rec.proxyMode)
                || a.hasBackground != rec.hasBackground
                || a.hasImage != rec.hasAvatar
                || a.updatedAt != rec.updatedAt
                || a.bgUpdatedAt != rec.bgUpdatedAt
                || a.avatarUpdatedAt != rec.avatarUpdatedAt;
    }

    private static void applyFields(Account a, SyncAccount rec) {
        a.name = rec.name;
        a.tags = SyncAccount.tagsFromString(rec.tags);
        a.avatar = rec.avatar;
        a.proxyHome = rec.proxyHome;
        a.proxyOutside = rec.proxyOutside;
        a.proxyMode = ProxyResolver.normalizeMode(rec.proxyMode);
        a.proxy = !rec.proxyHome.isEmpty() ? rec.proxyHome : rec.proxyOutside;
        a.effectiveProxy = null;
        a.effectiveSource = "";
        a.hasBackground = rec.hasBackground;
        a.hasImage = rec.hasAvatar;
        a.updatedAt = rec.updatedAt;
        a.bgUpdatedAt = rec.bgUpdatedAt;
        a.avatarUpdatedAt = rec.avatarUpdatedAt;
    }

    private static void wipeProfile(long accountId) {
        try {
            ProfileStore ps = ProfileStore.getInstance();
            Profile p = ps.getProfile(CookieImportHelper.profileName(accountId));
            if (p != null) {
                p.getCookieManager().removeAllCookies(null);
                p.getCookieManager().flush();
                p.getWebStorage().deleteAllData();
            }
            ps.deleteProfile(CookieImportHelper.profileName(accountId));
        } catch (Exception ignored) {
        }
    }

    private static JSONObject parseJsonObject(String raw) {
        if (raw == null || raw.isEmpty()) return new JSONObject();
        try {
            return new JSONObject(raw);
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }

    private static String describeError(Context ctx, Exception e) {
        if (e instanceof SyncFailure) return e.getMessage();
        if (e instanceof SyncHttpClient.SessionOpenException) {
            return describeSessionError(ctx, (SyncHttpClient.SessionOpenException) e);
        }
        if (e instanceof SyncHttpClient.HttpStatusException) {
            int code = ((SyncHttpClient.HttpStatusException) e).code;
            if (code == 401 || code == 403) return ctx.getString(R.string.err_sync_auth);
            return ctx.getString(R.string.err_sync_http, code);
        }
        return ctx.getString(R.string.err_sync_unreachable);
    }

    /**
     * 会话建立失败的人话汇总：先给结论（未填地址 / 认证失败 / 全部不可达），
     * 再逐个地址列明失败原因（哪个地址、哪类问题），手动与自动同步共用同一份文案。
     */
    private static String describeSessionError(Context ctx,
                                               SyncHttpClient.SessionOpenException e) {
        if (e.attempts.isEmpty()) return ctx.getString(R.string.err_sync_no_base);
        String headline;
        if (e.httpCode == 401 || e.httpCode == 403) {
            headline = ctx.getString(R.string.err_sync_auth);
        } else if (e.httpCode > 0) {
            headline = ctx.getString(R.string.err_sync_http, e.httpCode);
        } else {
            headline = ctx.getString(R.string.err_sync_unreachable);
        }
        StringBuilder sb = new StringBuilder(headline);
        for (SyncHttpClient.Attempt a : e.attempts) {
            sb.append('\n').append(a.base).append(" · ").append(attemptReason(ctx, a));
        }
        return sb.toString();
    }

    private static String attemptReason(Context ctx, SyncHttpClient.Attempt a) {
        if (a.httpCode > 0) return ctx.getString(R.string.err_sync_http, a.httpCode);
        if (a.kind == null) return ctx.getString(R.string.err_sync_reason_network);
        switch (a.kind) {
            case TIMEOUT:
                return ctx.getString(R.string.err_sync_reason_timeout);
            case REFUSED:
                return ctx.getString(R.string.err_sync_reason_refused);
            case UNKNOWN_HOST:
                return ctx.getString(R.string.err_sync_reason_dns);
            case CLEARTEXT_BLOCKED:
                return ctx.getString(R.string.err_sync_reason_cleartext);
            default:
                return a.detail != null && !a.detail.isEmpty()
                        ? a.detail
                        : ctx.getString(R.string.err_sync_reason_network);
        }
    }

    /** 携带已本地化文案的同步失败（口令/文件类问题，与网络层失败区分） */
    private static final class SyncFailure extends Exception {
        SyncFailure(String message) {
            super(message);
        }
    }
}
