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
 * - 头像图片：hasAvatar/avatarSha256/avatarUpdatedAt 整组取 avatarUpdatedAt 大的一方，
 *   传输判定与背景图完全同规则（downloadAv / uploadAv）；清除头像也是经这一路传播：
 *   胜出一方的 hasAvatar=false 会让各端删本地头像文件、并删远端 av_ 文件；
 * - deleted=true 的墓碑只要字段组胜出就保留在合并结果里（本地据此删号），不参与 CK/背景/头像传输。
 * - 最后做一轮防重复合并：存活记录里名称与双代理都相同但 id 不同的，判定为两端各建过
 *   的同一个账号，只留 updatedAt 较新的一个（数据仍按三路时间戳从组内取最新），
 *   其余转墓碑，合并掉的名字记进 Result.dedupedNames 供状态文案提示。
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
        /** 需要从 NAS 下载头像图片覆盖本地的账号 id */
        final Set<String> downloadAvIds = new LinkedHashSet<>();
        /** 需要把本地头像图片上传到 NAS 的账号 id */
        final Set<String> uploadAvIds = new LinkedHashSet<>();
        /** 本轮被自动去重合并掉的重复账号名（幸存者名，供状态文案提示用户） */
        final List<String> dedupedNames = new ArrayList<>();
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
                if (!m.deleted && m.hasAvatar) result.uploadAvIds.add(id);
                continue;
            }
            if (l == null) {
                // 仅远端有：原样保留（新账号由应用层按此记录导入，背景图随后载）
                SyncAccount m = r.copy();
                result.merged.add(m);
                if (!m.deleted && m.hasBackground) result.downloadBgIds.add(id);
                if (!m.deleted && m.hasAvatar) result.downloadAvIds.add(id);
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
            // 头像组：avatarUpdatedAt 大者胜，相等取本地；传输与否按 sha 是否一致决定（与背景同规则）
            SyncAccount av = r.avatarUpdatedAt > l.avatarUpdatedAt ? r : l;
            m.hasAvatar = av.hasAvatar;
            m.avatarSha256 = av.avatarSha256;
            m.avatarUpdatedAt = Math.max(l.avatarUpdatedAt, r.avatarUpdatedAt);
            if (!m.deleted && m.hasAvatar) {
                if (av == r && !r.avatarSha256.equals(l.avatarSha256)) {
                    result.downloadAvIds.add(id);
                } else if (av == l && !l.avatarSha256.equals(r.avatarSha256)) {
                    result.uploadAvIds.add(id);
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
        dedupe(result, localById, remoteById);
        return result;
    }

    // ---------- 同步防重复合并 ----------

    /**
     * 去重：两端各手工建过同一个账号时，syncId 不同、按 id 合并只能并存成双份。
     * 对合并后的存活记录按「名称完全相同（大小写敏感）且 proxyHome 与 proxyOutside
     * 都相同」分组，组内有多个不同 id 时判定为同一账号：
     *
     * - 幸存者 = updatedAt 较新的记录（平局取合并列表中先出现的一个），保留其 id；
     * - CK / 背景 / 头像仍按各自的时间戳规则从组内取最新（与多路合并同口径），
     *   幸存者最终 CK 与本地现值不同（或本地根本没有幸存者这条）时产生 importCk，
     *   避免本地那份较新的 CK 随着败者账号被删而丢失；
     * - 其余记录就地转成墓碑（deleted=true、updatedAt=当前时间），让删除正常传播，
     *   同时把它们从 CK/背景传输集合里摘掉；
     * - 名称相同但任一代理不同、或代理相同但名称不同，都不合并。
     */
    private static void dedupe(Result result, Map<String, SyncAccount> localById,
                               Map<String, SyncAccount> remoteById) {
        Map<String, List<SyncAccount>> groups = new LinkedHashMap<>();
        for (SyncAccount m : result.merged) {
            if (m.deleted) continue;
            // 无名记录是未初始化的退化数据（真实账号必有名字），不参与去重判定
            if (m.name == null || m.name.isEmpty()) continue;
            String key = m.name + "\u0000" + m.proxyHome + "\u0000" + m.proxyOutside;
            groups.computeIfAbsent(key, k -> new ArrayList<>()).add(m);
        }
        long now = System.currentTimeMillis();
        for (List<SyncAccount> group : groups.values()) {
            if (group.size() < 2) continue;
            SyncAccount survivor = group.get(0);
            for (SyncAccount m : group) {
                if (m.updatedAt > survivor.updatedAt) survivor = m;
            }
            // CK：组内 ckUpdatedAt 最大且非空的一份胜出（与三路合并的 CK 规则同口径）
            SyncAccount ckWinner = null;
            for (SyncAccount m : group) {
                if (m.ck != null && !m.ck.isEmpty()
                        && (ckWinner == null || m.ckUpdatedAt > ckWinner.ckUpdatedAt)) {
                    ckWinner = m;
                }
            }
            if (ckWinner != null && ckWinner != survivor
                    && (ckWinner.ckUpdatedAt > survivor.ckUpdatedAt
                    || survivor.ck == null || survivor.ck.isEmpty())) {
                survivor.ck = ckWinner.ck;
                survivor.ckUpdatedAt = ckWinner.ckUpdatedAt;
            }
            // 背景：组内 bgUpdatedAt 最大的一份胜出
            SyncAccount bgWinner = survivor;
            for (SyncAccount m : group) {
                if (m.bgUpdatedAt > bgWinner.bgUpdatedAt) bgWinner = m;
            }
            boolean bgChanged = bgWinner != survivor;
            if (bgChanged) {
                survivor.hasBackground = bgWinner.hasBackground;
                survivor.bgSha256 = bgWinner.bgSha256;
                survivor.bgUpdatedAt = bgWinner.bgUpdatedAt;
            }
            // 头像：组内 avatarUpdatedAt 最大的一份胜出（与背景同口径）
            SyncAccount avWinner = survivor;
            for (SyncAccount m : group) {
                if (m.avatarUpdatedAt > avWinner.avatarUpdatedAt) avWinner = m;
            }
            boolean avChanged = avWinner != survivor;
            if (avChanged) {
                survivor.hasAvatar = avWinner.hasAvatar;
                survivor.avatarSha256 = avWinner.avatarSha256;
                survivor.avatarUpdatedAt = avWinner.avatarUpdatedAt;
            }
            // 传输集合重整：败者全部摘除；幸存者按合并结果与本地/远端现值重新判定
            for (SyncAccount m : group) {
                if (m == survivor) continue;
                result.importCkIds.remove(m.id);
                result.downloadBgIds.remove(m.id);
                result.uploadBgIds.remove(m.id);
                result.downloadAvIds.remove(m.id);
                result.uploadAvIds.remove(m.id);
            }
            if (bgChanged && !survivor.deleted) {
                result.downloadBgIds.remove(survivor.id);
                result.uploadBgIds.remove(survivor.id);
                if (survivor.hasBackground) {
                    SyncAccount ls = localById.get(survivor.id);
                    SyncAccount rs = remoteById.get(survivor.id);
                    if (ls == null || !survivor.bgSha256.equals(ls.bgSha256)) {
                        // 本地没有这张图（或没有幸存者这条）：以下载为准拉回来
                        result.downloadBgIds.add(survivor.id);
                    } else if (rs == null || !survivor.bgSha256.equals(rs.bgSha256)) {
                        result.uploadBgIds.add(survivor.id);
                    }
                }
            }
            if (avChanged && !survivor.deleted) {
                result.downloadAvIds.remove(survivor.id);
                result.uploadAvIds.remove(survivor.id);
                if (survivor.hasAvatar) {
                    SyncAccount ls = localById.get(survivor.id);
                    SyncAccount rs = remoteById.get(survivor.id);
                    if (ls == null || !survivor.avatarSha256.equals(ls.avatarSha256)) {
                        result.downloadAvIds.add(survivor.id);
                    } else if (rs == null || !survivor.avatarSha256.equals(rs.avatarSha256)) {
                        result.uploadAvIds.add(survivor.id);
                    }
                }
            }
            // 幸存者最终 CK 与本地现值不同（含本地没有幸存者这条）→ 导入，
            // 保证组内最新 CK 不随败者账号被删而丢失
            if (survivor.ck != null && !survivor.ck.isEmpty()) {
                SyncAccount ls = localById.get(survivor.id);
                if (ls == null || !survivor.ck.equals(ls.ck)) {
                    result.importCkIds.add(survivor.id);
                }
            }
            for (SyncAccount m : group) {
                if (m == survivor) continue;
                m.deleted = true;
                m.updatedAt = now;
            }
            result.dedupedNames.add(survivor.name);
            result.docChanged = true;
        }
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
