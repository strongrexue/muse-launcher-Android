package com.seekstars.muselauncher;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.Authenticator;
import java.net.ConnectException;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.PasswordAuthentication;
import java.net.Proxy;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.URLDecoder;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Locale;

import javax.net.ssl.SSLException;

/**
 * 单个代理地址的可用性检测（纯 Java、无 Android 依赖，可单元测试）。
 *
 * 检测口径与配置页「测活」一致：经该代理真实发一次请求，能拿到响应即视为可用。
 * 配置页测活走 WebView + 全局 ProxyController（全局单例、只能串行），无法并发，
 * 这里走原生 HttpURLConnection + java.net.Proxy——代理解析规则与仓库既有的原生
 * 底层（MediaDownloadHelper.parseProxy）保持同一套语义：
 * http → HTTP 代理、socks4/socks5 → SOCKS 代理、https 代理 Java 不原生支持判不可用；
 * 地址内嵌账密会被解析出来用于 407 应答。
 *
 * 首选目标是 Cloudflare trace（能顺带拿到出口 IP 与地区码）；trace 失败时再按
 * 现有测活口径探 muse.ai 可达性，通了同样算可用，只是 IP/地区留空。
 */
public final class ProxyChecker {

    public static final String TRACE_URL = "https://www.cloudflare.com/cdn-cgi/trace";
    /** 现有测活口径的兜底目标：经代理能摸到 muse.ai（任意 HTTP 响应）即算可用 */
    public static final String FALLBACK_URL = "https://muse.ai/";
    public static final int TIMEOUT_MS = 8000;

    public enum Status {OK, FAIL, NOT_CONFIGURED}

    /** 失败原因（UI 层映射成短文案） */
    public enum FailReason {
        NONE, TIMEOUT, REFUSED, AUTH, DNS, TLS, HTTP, UNSUPPORTED, NETWORK
    }

    public static final class Result {
        public final Status status;
        /** 成功时的端到端延迟（毫秒）；失败为 -1 */
        public final long latencyMs;
        /** 出口 IP（仅 trace 成功时有值，否则 ""） */
        public final String ip;
        /** 地区码如 "CN"/"US"（仅 trace 成功时有值，否则 ""） */
        public final String loc;
        public final FailReason reason;
        /** HTTP 类失败的状态码，其余为 0 */
        public final int httpCode;

        private Result(Status status, long latencyMs, String ip, String loc,
                       FailReason reason, int httpCode) {
            this.status = status;
            this.latencyMs = latencyMs;
            this.ip = ip != null ? ip : "";
            this.loc = loc != null ? loc : "";
            this.reason = reason;
            this.httpCode = httpCode;
        }

        static Result ok(long latencyMs, String ip, String loc) {
            return new Result(Status.OK, latencyMs, ip, loc, FailReason.NONE, 0);
        }

        static Result fail(FailReason reason, int httpCode) {
            return new Result(Status.FAIL, -1, "", "", reason, httpCode);
        }

        static Result notConfigured() {
            return new Result(Status.NOT_CONFIGURED, -1, "", "", FailReason.NONE, 0);
        }
    }

    /** 解析后的代理端点（与 MediaDownloadHelper.ProxySpec 同语义，本类自带实现以保持零 Android 依赖） */
    static final class Spec {
        final Proxy.Type type;
        final String host;
        final int port;
        final String user;
        final String pass;

        Spec(Proxy.Type type, String host, int port, String user, String pass) {
            this.type = type;
            this.host = host;
            this.port = port;
            this.user = user;
            this.pass = pass;
        }
    }

    private ProxyChecker() {
    }

    /** 补全 scheme（默认 http），与 ProxyHelper.normalize 同规则 */
    static String normalize(String p) {
        String lower = p.toLowerCase(Locale.ROOT);
        if (lower.startsWith("http://") || lower.startsWith("https://")
                || lower.startsWith("socks5://") || lower.startsWith("socks4://")) {
            return p;
        }
        return "http://" + p;
    }

    /**
     * 解析代理地址为端点；解析不出或类型不受支持（https 代理）返回 null。
     * host/端口走 ProxyResolver 的字符串解析（容忍账密里的特殊字符），
     * 端口缺省按 scheme 默认值，这点比 parseProxy 更宽容（测活场景应尽量测下去）。
     */
    static Spec parseSpec(String rawProxy) {
        if (rawProxy == null || rawProxy.trim().isEmpty()) return null;
        String normalized = normalize(rawProxy.trim());
        String lower = normalized.toLowerCase(Locale.ROOT);
        Proxy.Type type;
        if (lower.startsWith("socks5://") || lower.startsWith("socks4://")
                || lower.startsWith("socks://")) {
            type = Proxy.Type.SOCKS;
        } else if (lower.startsWith("http://")) {
            type = Proxy.Type.HTTP;
        } else {
            return null; // https 代理等：与既有原生底层一致，不原生支持
        }
        String host = ProxyResolver.hostOf(normalized);
        if (host.isEmpty()) return null;
        int port = ProxyResolver.portOf(normalized);
        String user = null;
        String pass = null;
        int si = normalized.indexOf("://");
        String authority = si >= 0 ? normalized.substring(si + 3) : normalized;
        int slash = authority.indexOf('/');
        if (slash >= 0) authority = authority.substring(0, slash);
        int at = authority.lastIndexOf('@');
        if (at > 0) {
            String userInfo = authority.substring(0, at);
            int colon = userInfo.indexOf(':');
            if (colon >= 0) {
                user = urlDecodeSafe(userInfo.substring(0, colon));
                pass = urlDecodeSafe(userInfo.substring(colon + 1));
            } else {
                user = urlDecodeSafe(userInfo);
                pass = "";
            }
        }
        return new Spec(type, host, port, user, pass);
    }

    private static String urlDecodeSafe(String s) {
        try {
            return URLDecoder.decode(s, "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }

    /** 解析 cloudflare trace 响应体，返回 [ip, loc]，缺失字段为 "" */
    static String[] parseTrace(String body) {
        String ip = "";
        String loc = "";
        if (body != null) {
            for (String line : body.split("\n")) {
                String t = line.trim();
                if (t.startsWith("ip=")) ip = t.substring(3).trim();
                else if (t.startsWith("loc=")) loc = t.substring(4).trim();
            }
        }
        return new String[]{ip, loc};
    }

    /** 把网络异常归类成用户可理解的失败原因 */
    static FailReason classify(Throwable t) {
        if (t instanceof SocketTimeoutException) return FailReason.TIMEOUT;
        if (t instanceof UnknownHostException) return FailReason.DNS;
        if (t instanceof SSLException) return FailReason.TLS;
        if (t instanceof ConnectException) return FailReason.REFUSED;
        return FailReason.NETWORK;
    }

    /**
     * 按账号模式与家里检测结果算「当前会用哪个地址」：
     * 直接复用 ProxyResolver 的选择逻辑，把家里的真实检测结果当作可达性输入。
     */
    public static String effectiveSource(Account account, Result homeResult) {
        boolean homeOk = homeResult != null && homeResult.status == Status.OK;
        return ProxyResolver.resolve(account, homeOk).source;
    }

    /** 检测一个代理地址（阻塞调用，请在后台线程执行）。地址为空返回 NOT_CONFIGURED。 */
    public static Result check(String rawProxy) {
        if (rawProxy == null || rawProxy.trim().isEmpty()) return Result.notConfigured();
        Spec spec = parseSpec(rawProxy);
        if (spec == null) return Result.fail(FailReason.UNSUPPORTED, 0);
        // SOCKS 账密走 JVM 全局系统属性，这类检测串行化避免并发互相串账密；
        // HTTP 账密走 ThreadLocal 凭据（见 attempt），天然线程隔离、可完全并行。
        if (spec.user != null && spec.type == Proxy.Type.SOCKS) {
            synchronized (SOCKS_AUTH_LOCK) {
                return checkWithSpec(spec);
            }
        }
        return checkWithSpec(spec);
    }

    private static final Object SOCKS_AUTH_LOCK = new Object();

    /**
     * 当前线程正在检测的代理凭据。JDK 的 Authenticator 是全局单例，但它是在发起
     * 请求的线程上被回调的，用 ThreadLocal 喂凭据即可做到并发隔离；装上的
     * Authenticator 只在 ThreadLocal 有值且代理 host 对得上时才应答，
     * 检测结束后 ThreadLocal 清空，它对 App 其他流量不产生任何影响。
     */
    private static final ThreadLocal<Spec> CURRENT_AUTH = new ThreadLocal<>();

    private static final Authenticator PROXY_AUTHENTICATOR = new Authenticator() {
        @Override
        protected PasswordAuthentication getPasswordAuthentication() {
            Spec s = CURRENT_AUTH.get();
            if (s != null && getRequestorType() == RequestorType.PROXY
                    && s.host.equalsIgnoreCase(getRequestingHost())) {
                return new PasswordAuthentication(s.user,
                        (s.pass != null ? s.pass : "").toCharArray());
            }
            return null;
        }
    };

    private static Result checkWithSpec(Spec spec) {
        // ---- 首选：cloudflare trace（拿出口 IP / 地区） ----
        Attempt trace = attempt(spec, TRACE_URL, true);
        if (trace.httpCode == HttpURLConnection.HTTP_PROXY_AUTH) {
            return Result.fail(FailReason.AUTH, trace.httpCode);
        }
        if (trace.httpCode == 200 && trace.body != null) {
            String[] ipLoc = parseTrace(trace.body);
            return Result.ok(trace.latencyMs, ipLoc[0], ipLoc[1]);
        }
        // ---- 兜底：现有测活口径（muse.ai 可达即算可用，IP/地区留空） ----
        Attempt fb = attempt(spec, FALLBACK_URL, false);
        if (fb.httpCode == HttpURLConnection.HTTP_PROXY_AUTH) {
            return Result.fail(FailReason.AUTH, fb.httpCode);
        }
        if (fb.httpCode > 0) {
            return Result.ok(fb.latencyMs, "", "");
        }
        // 两次都没拿到响应：优先报 trace 的失败原因（信息更全），trace 若是 HTTP
        // 错误码而兜底是网络异常，则报兜底的异常分类。
        if (trace.error != null) return Result.fail(classify(trace.error), 0);
        if (fb.error != null) return Result.fail(classify(fb.error), 0);
        if (trace.httpCode > 0) return Result.fail(FailReason.HTTP, trace.httpCode);
        return Result.fail(FailReason.NETWORK, 0);
    }

    private static final class Attempt {
        int httpCode; // >0 = 拿到 HTTP 响应；-1 = 网络层失败
        String body;
        long latencyMs = -1;
        Exception error;
    }

    private static Attempt attempt(Spec spec, String urlStr, boolean readBody) {
        Attempt a = new Attempt();
        boolean authFed = false;
        HttpURLConnection conn = null;
        long start = System.nanoTime();
        try {
            if (spec.user != null) {
                if (spec.type == Proxy.Type.SOCKS) {
                    // 调用方已按 SOCKS_AUTH_LOCK 串行化，全局属性不会串号
                    System.setProperty("java.net.socks.username", spec.user);
                    System.setProperty("java.net.socks.password", spec.pass != null ? spec.pass : "");
                }
                // 每次检测都重装（setDefault 幂等）：AppUpdateHelper 等组件也会装
                // 自己的 Authenticator，互相覆盖后以最后使用者为准，与仓库既有做法一致
                Authenticator.setDefault(PROXY_AUTHENTICATOR);
                CURRENT_AUTH.set(spec);
                authFed = true;
                // HTTPS 隧道（CONNECT）的 407 应答走 Authenticator；明文请求的
                // Proxy-Authorization 头按仓库既有做法一并带上（见 AppUpdateHelper）
                System.setProperty("jdk.http.auth.tunneling.disabledSchemes", "");
            }
            Proxy proxy = new Proxy(spec.type,
                    InetSocketAddress.createUnresolved(spec.host, spec.port));
            conn = (HttpURLConnection) new URL(urlStr).openConnection(proxy);
            conn.setConnectTimeout(TIMEOUT_MS);
            conn.setReadTimeout(TIMEOUT_MS);
            conn.setInstanceFollowRedirects(false);
            conn.setRequestProperty("User-Agent", "MuseLauncher-ProxyCheck");
            if (spec.type == Proxy.Type.HTTP && spec.user != null) {
                String cred = spec.user + ":" + (spec.pass != null ? spec.pass : "");
                conn.setRequestProperty("Proxy-Authorization", "Basic "
                        + Base64.getEncoder().encodeToString(cred.getBytes(StandardCharsets.UTF_8)));
            }
            a.httpCode = conn.getResponseCode();
            a.latencyMs = (System.nanoTime() - start) / 1_000_000L;
            if (readBody && a.httpCode == 200) {
                a.body = readAll(conn.getInputStream());
                a.latencyMs = (System.nanoTime() - start) / 1_000_000L;
            }
        } catch (Exception e) {
            a.httpCode = -1;
            a.error = e;
        } finally {
            if (conn != null) conn.disconnect();
            if (authFed) {
                CURRENT_AUTH.remove();
                if (spec.type == Proxy.Type.SOCKS) {
                    System.clearProperty("java.net.socks.username");
                    System.clearProperty("java.net.socks.password");
                }
            }
        }
        return a;
    }

    private static String readAll(InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) sb.append(line).append('\n');
        }
        return sb.toString();
    }
}
