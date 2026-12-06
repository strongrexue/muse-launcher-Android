package com.seekstars.muselauncher;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 同步合并规则（纯逻辑，可单元测试）。本地与远端各一份 {@link SyncAccount} 列表，
 * 按 id 取并集逐条合并：
 *
 * - 账号字段（name/tags/avatar/代理/模式/deleted）：取 updatedAt 大的一方（相等时本地优先，避免来回翻动）；
 * - CK：独立按 ckUpdatedAt 取——只有「远端 CK 非空、新于本地、且与本地现值不同」时才采纳远端
 *   并产生 importCk 动作；本地 CK 读不到（ckKnown=false）或为空时绝不覆盖远端已有 CK，
 *   防止一份空值把对端好不容易登上的会话冲掉；
 * - 背景图：hasBackground/bgSha256/bgUpdatedAt 整组取 bgUpdatedAt 大的一方；
 *   合并结果的 sha 与本地不同 → 需要下载（downloadBg），与远端不同 → 需要上传（uploadBg），
 *   按 sha 判断而不是只看时间戳，保证同步幂等、不会反复传同一张图；
 * - deleted=true 的墓碑只要字段组胜出就保留在合并结果里（本地据此删号），不参与 CK/背景传输。
 *
 * docChanged 表示合并结果与远端文档不一致、需要回写（PUT）。
 */
final class SyncMerger {

    static final class Result {
        final List<SyncAccount> merged = new ArrayList<>();
        /** 需要把合并 CK 写入本地档案的账号 id（合并 CK 来自远端且与本地现值不同） */
        final Set<String> importCkIds = new LinkedHashSet<>();
        /** 需要从 NAS 下载背景图覆盖本地的账号 id */
        final Set<String> downloadBgIds = new LinkedHashSet<>();
        /** 需要把本地背景图上传到 NAS 的账号 id */
        final Set<String> uploadBgIds = new LinkedHashSet<>();
        boolean docChanged;
    }

    private SyncMerger() {
    }

    static Result merge(List<SyncAccount> local, List<SyncAccount> remote) {
        Map<String, SyncAccount> localById = index(local);
        Map<String, SyncAccount> remoteById = index(remote);
        Result result = new Result();
        Set<String> ids = new LinkedHashSet<>();
        ids.addAll(localById.keySet());
        ids.addAll(remoteById.keySet());
        for (String id : ids) {
            SyncAccount l = localById.get(id);
            SyncAccount r = remoteById.get(id);
            if (r == null) {
                // 仅本地有：原样进入合并文档，远端文档缺这条 → 需要回写
                SyncAccount m = l.copy();
                result.merged.add(m);
                result.docChanged = true;
                if (!m.deleted && m.hasBackground) result.uploadBgIds.add(id);
                continue;
            }
            if (l == null) {
                // 仅远端有：原样保留（新账号由应用层按此记录导入，背景图随后载）
                SyncAccount m = r.copy();
                result.merged.add(m);
                if (!m.deleted && m.hasBackground) result.downloadBgIds.add(id);
                continue;
            }
            SyncAccount m = new SyncAccount();
            m.id = id;
            // 账号字段组：updatedAt 大者胜，相等取本地
            SyncAccount f = r.updatedAt > l.updatedAt ? r : l;
            m.name = f.name;
            m.tags = f.tags;
            m.avatar = f.avatar;
            m.proxyHome = f.proxyHome;
            m.proxyOutside = f.proxyOutside;
            m.proxyMode = f.proxyMode;
            m.deleted = f.deleted;
            m.updatedAt = Math.max(l.updatedAt, r.updatedAt);
            // 背景组：bgUpdatedAt 大者胜，相等取本地；传输与否按 sha 是否一致决定
            SyncAccount b = r.bgUpdatedAt > l.bgUpdatedAt ? r : l;
            m.hasBackground = b.hasBackground;
            m.bgSha256 = b.bgSha256;
            m.bgUpdatedAt = Math.max(l.bgUpdatedAt, r.bgUpdatedAt);
            if (!m.deleted && m.hasBackground) {
                if (b == r && !r.bgSha256.equals(l.bgSha256)) {
                    result.downloadBgIds.add(id);
                } else if (b == l && !l.bgSha256.equals(r.bgSha256)) {
                    result.uploadBgIds.add(id);
                }
            }
            // CK：独立合并（规则见类注释）
            boolean remoteUsable = r.ck != null && !r.ck.isEmpty();
            boolean localUsable = l.ckKnown && l.ck != null && !l.ck.isEmpty();
            if (remoteUsable && r.ckUpdatedAt > l.ckUpdatedAt && !r.ck.equals(l.ck)) {
                m.ck = r.ck;
                m.ckUpdatedAt = r.ckUpdatedAt;
                if (!m.deleted) result.importCkIds.add(id);
            } else if (localUsable) {
                m.ck = l.ck;
                m.ckUpdatedAt = l.ckUpdatedAt;
            } else if (remoteUsable) {
                // 本地没有可用 CK（未登录/读不到）：保住远端这份，本地账号存在时顺带导入
                m.ck = r.ck;
                m.ckUpdatedAt = r.ckUpdatedAt;
                if (!m.deleted && !r.ck.equals(l.ck)) result.importCkIds.add(id);
            } else {
                m.ck = "";
                m.ckUpdatedAt = Math.max(l.ckUpdatedAt, r.ckUpdatedAt);
            }
            if (!m.sameContentAs(r)) result.docChanged = true;
            result.merged.add(m);
        }
        return result;
    }

    // ---------- 账号顺序合并（文档级，与账号字段合并相互独立） ----------

    static final class OrderResult {
        /** 胜出的顺序（syncId 列表）；null = 两边都未提供顺序，本地顺序保持不动 */
        final List<String> winnerOrder;
        /** 合并后的顺序时间戳（两边较大值） */
        final long orderUpdatedAt;
        /** 合并出的（顺序, 时间戳）与远端文档不一致、需要回写 */
        final boolean docChanged;

        OrderResult(List<String> winnerOrder, long orderUpdatedAt, boolean docChanged) {
            this.winnerOrder = winnerOrder;
            this.orderUpdatedAt = orderUpdatedAt;
            this.docChanged = docChanged;
        }
    }

    /**
     * 顺序合并：orderUpdatedAt 大的一方的 accountOrder 胜出（相等取本地，避免来回翻动）；
     * 某方 order 为 null 表示未提供顺序（旧文档/从未排过序），不参与竞争。
     */
    static OrderResult mergeOrder(List<String> localOrder, long localOrderUpdatedAt,
                                  List<String> remoteOrder, long remoteOrderUpdatedAt) {
        long mergedTs = Math.max(localOrderUpdatedAt, remoteOrderUpdatedAt);
        List<String> winner;
        if (remoteOrder != null && (localOrder == null
                || remoteOrderUpdatedAt > localOrderUpdatedAt)) {
            winner = remoteOrder;
        } else {
            winner = localOrder; // 本地更新、平局、或远端未提供时都取本地（含 null）
        }
        boolean docChanged = mergedTs != remoteOrderUpdatedAt
                || (winner == null) != (remoteOrder == null)
                || (winner != null && !winner.equals(remoteOrder));
        return new OrderResult(
                winner != null ? new ArrayList<>(winner) : null, mergedTs, docChanged);
    }

    /**
     * 把期望顺序应用到当前顺序上：期望里出现且当前存在的 id 按期望次序在前，
     * 当前有而期望未提及的 id 按原相对顺序追加到尾部；期望里当前不存在的 id
     * （已删除/未导入）忽略。desired 为 null 时原样返回当前顺序的拷贝。
     */
    static List<String> applyOrder(List<String> currentOrder, List<String> desiredOrder) {
        List<String> out = new ArrayList<>();
        if (currentOrder == null) return out;
        if (desiredOrder == null) {
            out.addAll(currentOrder);
            return out;
        }
        Set<String> existing = new LinkedHashSet<>(currentOrder);
        Set<String> placed = new LinkedHashSet<>();
        for (String id : desiredOrder) {
            if (id != null && existing.contains(id) && placed.add(id)) out.add(id);
        }
        for (String id : currentOrder) {
            if (placed.add(id)) out.add(id);
        }
        return out;
    }

    private static Map<String, SyncAccount> index(List<SyncAccount> list) {
        Map<String, SyncAccount> map = new LinkedHashMap<>();
        if (list != null) {
            for (SyncAccount a : list) {
                if (a != null && a.id != null && !a.id.isEmpty()) map.put(a.id, a);
            }
        }
        return map;
    }
}
