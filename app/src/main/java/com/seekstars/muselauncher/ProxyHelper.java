package com.seekstars.muselauncher;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Handler;
import android.os.Looper;

import androidx.webkit.ProxyConfig;
import androidx.webkit.ProxyController;
import androidx.webkit.WebViewFeature;

import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 按账号应用/清除 WebView 代理。
 * ProxyController 是 App 级全局开关，本应用同一时刻只有一个账号在前台，切换时应用对应代理即可。
 * proxy 为空表示清除覆盖，走系统网络。
 */
public class ProxyHelper {

    private static ProxyController controller;
    private static final Executor EXEC = Runnable::run;
    /** 记录最近一次已下发给 ProxyController 的规则值，避免 onResume 重复重置网络栈 */
    private static String lastApplied;
    /** 本地回环桥（仅当生效代理带凭据时存在）；上游变了要重建，切走/无代理时停掉 */
    private static LocalProxyBridge bridge;
    private static final Object BRIDGE_GATE = new Object();

    static {
        if (BuildConfig.DIAG) {
            // 诊断构建专属：把桥的事件转写进 DiagLog（事件参数已在桥侧脱敏，无账密）
            LocalProxyBridge.setDiagListener(new LocalProxyBridge.DiagListener() {
                @Override
                public void onBridgeStart(String upstreamDescribe, int localPort) {
                    DiagLog.log("Bridge", "启动: 上游 " + upstreamDescribe
                            + "，本地端口 " + localPort);
                }

                @Override
                public void onBridgeStop(String upstreamDescribe) {
                    DiagLog.log("Bridge", "停止: 上游 " + upstreamDescribe);
                }

                @Override
                public void onConnectTarget(String host, int port) {
                    DiagLog.log("Bridge", "CONNECT 目标 " + host + ":" + port);
                }

                @Override
                public void onUpstreamResult(boolean ok, long elapsedMs, String error) {
                    DiagLog.log("Bridge", ok
                            ? "上游连接/握手成功，耗时 " + elapsedMs + "ms"
                            : "上游连接/握手失败: " + error + "，耗时 " + elapsedMs + "ms");
                }

                @Override
                public void onUpstreamStatus(int upstreamStatus, int deliveredStatus) {
                    DiagLog.log("Bridge", "上游响应码 " + upstreamStatus
                            + " → 回 WebView " + deliveredStatus);
                }

                @Override
                public void onTunnelClosed(String reason, long bytesUp, long bytesDown) {
                    DiagLog.log("Bridge", "隧道关闭: 原因 " + reason
                            + "，上行 " + bytesUp + "B，下行 " + bytesDown + "B");
                }
            });
        }
    }

    private ProxyHelper() {
    }

    /** 应用级 Context（供网络感知判断用）；由 MainActivity.onCreate 注入，未注入时按「家里可达」处理 */
    private static volatile Context appContext;

    public static void init(Context ctx) {
        if (ctx != null) appContext = ctx.getApplicationContext();
    }

    /**
     * 当前活动网络下家里代理是否「有可能」连通：
     * 含 WiFi / 以太网 / VPN 任一传输 → true；只有蜂窝 → false（家里代理是局域网地址，
     * 在运营商网络会被黑洞，连不通也不快速失败，不能先行应用）；
     * 拿不到网络信息（无 Context / 无活动网络 / 无能力描述）→ true，不回退既有行为。
     */
    public static boolean homePlausible() {
        Context ctx = appContext;
        if (ctx == null) return true;
        try {
            ConnectivityManager cm =
                    (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return true;
            Network network = cm.getActiveNetwork();
            if (network == null) return true;
            NetworkCapabilities cap = cm.getNetworkCapabilities(network);
            if (cap == null) return true;
            if (cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                    || cap.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                    || cap.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                return true;
            }
            if (cap.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) return false;
            return true;
        } catch (Exception e) {
            return true;
        }
    }

    /** 网络感知的同步回退解析：切号先行应用与各处恢复代理统一走这里 */
    public static ProxyResolver.Result networkAwareFallback(Account account) {
        return ProxyResolver.fallback(account, homePlausible());
    }

    public static boolean supported() {
        return WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE);
    }

    public static void apply(String proxy) {
        if (!supported()) return;
        String trimmed = proxy == null ? "" : proxy.trim();
        String target = trimmed.isEmpty() ? "" : normalize(trimmed);
        // 带凭据的代理不能直达 ProxyController（Chromium 不应答上游 407）：
        // 改走本地回环桥，WebView 只连 127.0.0.1 的无认证桥端口，桥向上游带凭据建隧道。
        // 无凭据代理与无代理维持原有直连/清除路径，一字不动。
        String rule;
        String diagUpstreamDescribe = null;
        synchronized (BRIDGE_GATE) {
            LocalProxyBridge.Upstream up = target.isEmpty()
                    ? null : LocalProxyBridge.parseUpstream(target);
            if (up != null && up.hasCredentials() && ensureBridgeLocked(up)) {
                rule = "http://127.0.0.1:" + bridge.port();
                diagUpstreamDescribe = up.describe();
            } else {
                stopBridgeLocked();
                rule = target;
            }
        }
        if (rule.equals(lastApplied)) return;
        if (BuildConfig.DIAG) {
            // 记录本次实际下发的规则类型（脱敏摘要，无账密）
            if (rule.isEmpty()) {
                DiagLog.log("Proxy", "下发规则: 直连（清除代理覆盖）");
            } else if (diagUpstreamDescribe != null) {
                DiagLog.log("Proxy", "下发规则: 本地桥 " + rule + " → 上游 " + diagUpstreamDescribe);
            } else {
                DiagLog.log("Proxy", "下发规则: 无认证代理直连 " + ProxyChecker.describe(rule));
            }
        }
        try {
            if (controller == null) controller = ProxyController.getInstance();
            if (rule.isEmpty()) {
                controller.clearProxyOverride(EXEC, () -> {
                });
                lastApplied = "";
                return;
            }
            ProxyConfig config = new ProxyConfig.Builder()
                    .addProxyRule(rule)
                    // PMO 维护补丁：去掉上游的 addDirect() 兜底——代理失败绝不直连，防多账号串 IP
                    .build();
            controller.setProxyOverride(config, EXEC, () -> {
            });
            lastApplied = rule;
        } catch (Exception ignored) {
        }
    }

    /** 桥已在跑且上游没变则复用；变了先停旧桥再按新上游起。启动失败返回 false（调用方回退直连）。 */
    private static boolean ensureBridgeLocked(LocalProxyBridge.Upstream up) {
        if (bridge != null && bridge.isRunning() && up.equals(bridge.upstream())) {
            return true;
        }
        stopBridgeLocked();
        LocalProxyBridge fresh = new LocalProxyBridge(up);
        if (!fresh.start()) return false;
        bridge = fresh;
        return true;
    }

    private static void stopBridgeLocked() {
        if (bridge != null) {
            bridge.stop();
            bridge = null;
        }
    }

    public interface ResolveCallback {
        /** 在主线程回调；result 为最终生效代理解析结果 */
        void onResolved(Account account, ProxyResolver.Result result);
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final AtomicInteger RESOLVE_SEQ = new AtomicInteger();

    /**
     * 解析账号的生效代理并应用：先按回退规则同步应用（切号不等待），
     * Auto 模式且家里/外面都配了时再后台探测家里代理 TCP 可达性（约 1.5 秒超时），
     * 探测结果若不同则二次应用并回调。过期探测结果（已有更新的解析在跑）直接丢弃。
     */
    public static void resolveAndApply(Account account, ResolveCallback callback) {
        if (account == null) {
            apply("");
            return;
        }
        ProxyResolver.Result first = networkAwareFallback(account);
        account.effectiveProxy = first.proxy;
        account.effectiveSource = first.source;
        apply(first.proxy);
        if (!ProxyResolver.needsProbe(account)) {
            if (callback != null) callback.onResolved(account, first);
            return;
        }
        final int seq = RESOLVE_SEQ.incrementAndGet();
        final String homeProxy = account.proxyHome;
        new Thread(() -> {
            boolean reachable = probeReachable(homeProxy, ProxyResolver.PROBE_TIMEOUT_MS);
            MAIN.post(() -> {
                if (seq != RESOLVE_SEQ.get()) return; // 已有更新的解析，丢弃过期结果
                ProxyResolver.Result result = ProxyResolver.resolve(account, reachable);
                account.effectiveProxy = result.proxy;
                account.effectiveSource = result.source;
                apply(result.proxy);
                if (callback != null) callback.onResolved(account, result);
            });
        }, "proxy-probe").start();
    }

    /** 探测代理端点 TCP 可达性（与配置页测活同一思路：能连上即视为可用） */
    public static boolean probeReachable(String proxy, int timeoutMs) {
        String host = ProxyResolver.hostOf(proxy);
        if (host.isEmpty()) return false;
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(host, ProxyResolver.portOf(proxy)), timeoutMs);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** 统一代理地址格式：补全 scheme（默认 http） */
    public static String normalize(String p) {
        String lower = p.toLowerCase();
        if (lower.startsWith("http://") || lower.startsWith("https://")
                || lower.startsWith("socks5://") || lower.startsWith("socks4://")) {
            return p;
        }
        return "http://" + p;
    }
}
