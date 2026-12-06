package com.seekstars.muselauncher;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 应用内检查更新的纯逻辑层（可单元测试，无 Android 依赖）：
 * 对接本仓库（wdw6733/muse-launcher）的 GitHub Releases——CI 每次构建成功后
 * 把 APK 发布为 Release，App 查 /releases/latest 发现新版并引导安装。
 *
 * 版本号约定：versionName 形如 1.5.6-pmo1，比较时先比数字段（1.5.6），
 * 数字段相等再比 -pmoN 的序号；无 -pmo 后缀视为序号 0（如 1.5.6 &lt; 1.5.6-pmo1）。
 * Release JSON 的解析复用 {@link AppUpdateHelper#parseReleaseJson}（资产优先
 * 精确匹配 muse-launcher-android.apk），本类只负责版本比较与入口常量。
 */
public final class UpdateChecker {

    public static final String RELEASES_API_URL =
            "https://api.github.com/repos/wdw6733/muse-launcher/releases/latest";
    public static final String RELEASES_WEB_URL =
            "https://github.com/wdw6733/muse-launcher/releases/latest";
    /** CI 发布到 Release 的固定资产文件名 */
    public static final String APK_ASSET_NAME = "muse-launcher-android.apk";

    private static final Pattern PMO_SUFFIX = Pattern.compile("(?i)pmo(\\d+)");

    private UpdateChecker() {
    }

    /** 解析 GitHub /releases/latest 的 JSON，挑出目标 APK 资产；无有效 Release 返回 null */
    public static AppUpdateHelper.ReleaseInfo parseLatestRelease(String json) {
        return AppUpdateHelper.parseReleaseJson(json);
    }

    /** 远端版本是否严格新于当前版本；任一版本非法返回 false */
    public static boolean isNewerVersion(String remoteRaw, String currentRaw) {
        ParsedVersion remote = parse(remoteRaw);
        ParsedVersion current = parse(currentRaw);
        if (remote == null || current == null) return false;
        return compare(remote, current) > 0;
    }

    /**
     * 比较两个版本号：先逐段比数字（缺段补 0），数字段全等再比 pmo 序号。
     * 返回负/零/正表示 a 小于/等于/大于 b；非法版本排在合法版本之前（两边都非法返回 0）。
     */
    public static int compareVersions(String aRaw, String bRaw) {
        ParsedVersion a = parse(aRaw);
        ParsedVersion b = parse(bRaw);
        if (a == null && b == null) return 0;
        if (a == null) return -1;
        if (b == null) return 1;
        return compare(a, b);
    }

    private static int compare(ParsedVersion a, ParsedVersion b) {
        int len = Math.max(a.parts.length, b.parts.length);
        for (int i = 0; i < len; i++) {
            int av = i < a.parts.length ? a.parts[i] : 0;
            int bv = i < b.parts.length ? b.parts[i] : 0;
            if (av != bv) return av < bv ? -1 : 1;
        }
        return Integer.compare(a.pmo, b.pmo);
    }

    private static final class ParsedVersion {
        final int[] parts;
        final int pmo;

        ParsedVersion(int[] parts, int pmo) {
            this.parts = parts;
            this.pmo = pmo;
        }
    }

    /** 解析 "v1.5.6-pmo1" → parts=[1,5,6], pmo=1；无 pmo 后缀 pmo=0；非法返回 null */
    static ParsedVersion parse(String raw) {
        String s = AppUpdateHelper.normalizeVersion(raw);
        if (s.isEmpty()) return null;
        int pmo = 0;
        int dash = s.indexOf('-');
        if (dash >= 0) {
            Matcher m = PMO_SUFFIX.matcher(s.substring(dash + 1));
            if (m.matches()) {
                try {
                    pmo = Integer.parseInt(m.group(1));
                } catch (NumberFormatException e) {
                    return null;
                }
            }
            s = s.substring(0, dash);
        }
        int plus = s.indexOf('+');
        if (plus >= 0) s = s.substring(0, plus);
        if (s.isEmpty()) return null;
        String[] segs = s.split("\\.");
        int[] parts = new int[segs.length];
        for (int i = 0; i < segs.length; i++) {
            String seg = segs[i].trim();
            if (seg.isEmpty() || !seg.matches("\\d+")) return null;
            try {
                parts[i] = Integer.parseInt(seg);
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return new ParsedVersion(parts, pmo);
    }
}
