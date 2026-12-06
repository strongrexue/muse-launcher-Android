package com.seekstars.muselauncher;

import java.util.Locale;

/**
 * 双地址代理解析（纯 Java，可单元测试）。
 *
 * 每个账号可配家里/外面两个代理与一个模式：
 * - home：恒用家里；outside：恒用外面；
 * - auto：家里代理 TCP 可达则用家里，否则自动落到外面（外面未配则仍用家里兜底）。
 * 两者皆空 = 跟随系统网络。
 *
 * 旧版只有一个 proxy 字段，升级迁移按 host 是否私有网段判定归属（见 migrateLegacy）。
 */
public final class ProxyResolver {

    public static final String MODE_AUTO = "auto";
    public static final String MODE_HOME = "home";
    public static final String MODE_OUTSIDE = "outside";

    public static final String SOURCE_HOME = "home";
    public static final String SOURCE_OUTSIDE = "outside";
    public static final String SOURCE_NONE = "";

    /** Auto 模式探测家里代理可达性的超时（毫秒） */
    public static final int PROBE_TIMEOUT_MS = 1500;

    public static final class Result {
        public final String proxy;
        public final String source;

        Result(String proxy, String source) {
            this.proxy = proxy;
            this.source = source;
        }
    }

    private ProxyResolver() {
    }

    public static String normalizeMode(String mode) {
        if (MODE_HOME.equals(mode)) return MODE_HOME;
        if (MODE_OUTSIDE.equals(mode)) return MODE_OUTSIDE;
        return MODE_AUTO;
    }

    private static String trim(String s) {
        return s == null ? "" : s.trim();
    }

    /** 从代理地址提取 host：去 scheme、账密、端口与 IPv6 方括号；解析不出返回 "" */
    public static String hostOf(String proxy) {
        String p = trim(proxy);
        if (p.isEmpty()) return "";
        int si = p.indexOf("://");
        if (si >= 0) p = p.substring(si + 3);
        int slash = p.indexOf('/');
        if (slash >= 0) p = p.substring(0, slash);
        int at = p.lastIndexOf('@');
        if (at >= 0) p = p.substring(at + 1);
        if (p.startsWith("[")) {
            int end = p.indexOf(']');
            return end > 0 ? p.substring(1, end) : p;
        }
        int colon = p.indexOf(':');
        if (colon >= 0) p = p.substring(0, colon);
        return p;
    }

    /** 从代理地址提取端口：无显式端口时按 scheme 默认（http 80 / https 443 / socks 1080） */
    public static int portOf(String proxy) {
        String p = trim(proxy).toLowerCase(Locale.ROOT);
        int defaultPort = p.startsWith("https://") ? 443
                : p.startsWith("socks") ? 1080 : 80;
        String rest = trim(proxy);
        int si = rest.indexOf("://");
        if (si >= 0) rest = rest.substring(si + 3);
        int slash = rest.indexOf('/');
        if (slash >= 0) rest = rest.substring(0, slash);
        int at = rest.lastIndexOf('@');
        if (at >= 0) rest = rest.substring(at + 1);
        if (rest.startsWith("[")) {
            int end = rest.indexOf(']');
            if (end > 0 && end + 1 < rest.length() && rest.charAt(end + 1) == ':') {
                return parsePort(rest.substring(end + 2), defaultPort);
            }
            return defaultPort;
        }
        int colon = rest.lastIndexOf(':');
        if (colon >= 0) return parsePort(rest.substring(colon + 1), defaultPort);
        return defaultPort;
    }

    private static int parsePort(String s, int fallback) {
        try {
            int v = Integer.parseInt(s.trim());
            return v > 0 && v <= 65535 ? v : fallback;
        } catch (Exception e) {
            return fallback;
        }
    }

    /** host 是否私有/局域地址：10/8、172.16-31、192.168/16、127/8、localhost、IPv6 回环/ULA/链路本地 */
    public static boolean isPrivateHost(String proxy) {
        String host = hostOf(proxy).toLowerCase(Locale.ROOT);
        if (host.isEmpty()) return false;
        if (host.equals("localhost")) return true;
        if (host.contains(":")) { // IPv6 字面量
            return host.equals("::1")
                    || host.startsWith("fe8") || host.startsWith("fe9")
                    || host.startsWith("fea") || host.startsWith("feb")
                    || host.startsWith("fc") || host.startsWith("fd");
        }
        String[] parts = host.split("\\.");
        if (parts.length != 4) return false; // 域名按公网处理
        int[] n = new int[4];
        for (int i = 0; i < 4; i++) {
            try {
                n[i] = Integer.parseInt(parts[i]);
            } catch (Exception e) {
                return false;
            }
            if (n[i] < 0 || n[i] > 255) return false;
        }
        return n[0] == 10
                || n[0] == 127
                || (n[0] == 172 && n[1] >= 16 && n[1] <= 31)
                || (n[0] == 192 && n[1] == 168);
    }

    /**
     * 旧版单代理迁移：proxyHome/proxyOutside 皆空且旧 proxy 非空时，
     * 按 host 私有判定放进家里，其余放进外面；模式置 auto。已迁移过（任一新字段非空）不动。
     */
    public static void migrateLegacy(Account a) {
        if (a == null) return;
        if (!trim(a.proxyHome).isEmpty() || !trim(a.proxyOutside).isEmpty()) return;
        String legacy = trim(a.proxy);
        if (legacy.isEmpty()) return;
        if (isPrivateHost(legacy)) {
            a.proxyHome = legacy;
        } else {
            a.proxyOutside = legacy;
        }
        a.proxyMode = MODE_AUTO;
    }

    /** 按模式与家里可达性计算生效代理。homeReachable 仅 Auto 模式用。 */
    public static Result resolve(Account a, boolean homeReachable) {
        String home = trim(a.proxyHome);
        String outside = trim(a.proxyOutside);
        // 兼容未迁移的内存对象（如旧测试直接写 proxy 字段）
        if (home.isEmpty() && outside.isEmpty()) {
            String legacy = trim(a.proxy);
            if (!legacy.isEmpty()) {
                return isPrivateHost(legacy)
                        ? new Result(legacy, SOURCE_HOME)
                        : new Result(legacy, SOURCE_OUTSIDE);
            }
            return new Result("", SOURCE_NONE);
        }
        switch (normalizeMode(a.proxyMode)) {
            case MODE_HOME:
                return !home.isEmpty() ? new Result(home, SOURCE_HOME)
                        : new Result(outside, outside.isEmpty() ? SOURCE_NONE : SOURCE_OUTSIDE);
            case MODE_OUTSIDE:
                return !outside.isEmpty() ? new Result(outside, SOURCE_OUTSIDE)
                        : new Result(home, home.isEmpty() ? SOURCE_NONE : SOURCE_HOME);
            default: // auto
                if (home.isEmpty()) {
                    return new Result(outside, outside.isEmpty() ? SOURCE_NONE : SOURCE_OUTSIDE);
                }
                if (outside.isEmpty() || homeReachable) {
                    return new Result(home, SOURCE_HOME);
                }
                return new Result(outside, SOURCE_OUTSIDE);
        }
    }

    /** 未探测时的同步回退解析（乐观地认为家里可达），供切号瞬间先行应用 */
    public static Result fallback(Account a) {
        return resolve(a, true);
    }

    /**
     * 网络感知的同步回退解析：homePlausible 表示当前网络下家里代理「有可能」连通
     * （WiFi/以太网/VPN 等局域可达场景）。纯蜂窝网络下家里代理是局域网地址、
     * 在运营商网络会被黑洞（连不通也不快速失败），此时 homePlausible=false，
     * Auto 模式直接落到外面代理，不让页面先挂在家里代理上等探测纠正。
     */
    public static Result fallback(Account a, boolean homePlausible) {
        return resolve(a, homePlausible);
    }

    /** 是否需要真正探测家里可达性才能定案（Auto 且家里/外面都配了才有分歧） */
    public static boolean needsProbe(Account a) {
        return normalizeMode(a.proxyMode).equals(MODE_AUTO)
                && !trim(a.proxyHome).isEmpty()
                && !trim(a.proxyOutside).isEmpty();
    }
}
