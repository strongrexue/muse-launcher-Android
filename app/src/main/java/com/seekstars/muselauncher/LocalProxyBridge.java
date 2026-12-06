package com.seekstars.muselauncher;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * 本地回环代理桥（纯 Java、无 Android 依赖，可单元测试）。
 *
 * 背景：带账号密码的 HTTP 代理直接交给 androidx ProxyController 时，Chromium 的
 * WebView 代理覆盖不会应答上游的 407 认证，WebView 永远连不上（自家 HTTP 客户端
 * 测活却正常，因为它会带 Proxy-Authorization）。本桥与 Windows 版 LoopbackProxyBridge
 * 同思路：WebView 只连 127.0.0.1 上的无认证桥，桥再向上游带凭据建隧道。
 *
 * 安全口径（如实标注）：桥只绑 127.0.0.1、本身无认证——本机其他 App 理论上也能连这个
 * 临时端口借道上游。与 Windows 版同取舍（Windows 版给桥加了本地口令，但 Android 的
 * WebView 代理覆盖无法应答桥的 407 挑战，加了反而不可用）。上游凭据只存在于内存与
 * 发往上游的请求头里，绝不写日志（本类不打任何日志）。
 *
 * 协议面：接受 CONNECT 与绝对 URI 的普通 HTTP 代理请求；上游支持 http / https
 * （先 TLS 再 CONNECT）/ socks5（账密走用户名/密码子协商）。上游失败一律映射成
 * 502 回给 WebView，绝不透传上游 407。长连接（流式响应）只在双向都长时间
 * （{@link #IDLE_TIMEOUT_MS}）完全无数据时才断开。
 */
public final class LocalProxyBridge {

    /** 上游连接与握手阶段的超时：对齐 App 现有代理超时口径（10 秒） */
    static final int CONNECT_TIMEOUT_MS = 10_000;
    static final int HANDSHAKE_TIMEOUT_MS = 10_000;
    /** 隧道/流式阶段的空闲超时：双向都无数据这么久才断（5 分钟） */
    static final int IDLE_TIMEOUT_MS = 5 * 60_000;
    /** 请求/响应头大小上限 */
    static final int HEAD_LIMIT = 64 * 1024;
    private static final int MAX_CONNECTIONS = 64;
    private static final int BUFFER_SIZE = 32 * 1024;

    public enum Kind {HTTP, HTTPS, SOCKS5}

    /** 解析后的上游代理端点（含凭据）。equals 覆盖全部字段：凭据变了也算换上游。 */
    public static final class Upstream {
        public final Kind kind;
        public final String host;
        public final int port;
        public final String user;
        public final String pass;

        Upstream(Kind kind, String host, int port, String user, String pass) {
            this.kind = kind;
            this.host = host;
            this.port = port;
            this.user = user;
            this.pass = pass;
        }

        public boolean hasCredentials() {
            return user != null && !user.isEmpty();
        }

        /**
         * 脱敏摘要：scheme://host:port + 是否带认证，绝不包含账号/密码。
         * 诊断日志专用。本类刻意不重写 toString（默认实现不含任何字段值，同样安全）。
         */
        public String describe() {
            String scheme;
            switch (kind) {
                case HTTPS:
                    scheme = "https";
                    break;
                case SOCKS5:
                    scheme = "socks5";
                    break;
                case HTTP:
                default:
                    scheme = "http";
                    break;
            }
            return scheme + "://" + host + ":" + port
                    + (hasCredentials() ? "（带认证）" : "（无认证）");
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof Upstream)) return false;
            Upstream u = (Upstream) o;
            return kind == u.kind && port == u.port
                    && eq(host, u.host) && eq(user, u.user) && eq(pass, u.pass);
        }

        @Override
        public int hashCode() {
            int h = kind.hashCode() * 31 + port;
            h = h * 31 + (host == null ? 0 : host.hashCode());
            h = h * 31 + (user == null ? 0 : user.hashCode());
            h = h * 31 + (pass == null ? 0 : pass.hashCode());
            return h;
        }

        private static boolean eq(String a, String b) {
            return a == null ? b == null : a.equals(b);
        }
    }

    /** 上游给了明确的失败应答（CONNECT 非 2xx / socks5 REP 非 0 等） */
    static final class UpstreamException extends IOException {
        final int status;

        UpstreamException(int status, String message) {
            super(message);
            this.status = status;
        }
    }

    // ---------- 诊断监听（可选钩子，默认 null = 零开销、零行为变化） ----------

    /**
     * 诊断事件监听。默认不安装（null），桥保持「不打任何日志」的原口径；
     * 仅诊断构建由 ProxyHelper 安装，把事件转写进 DiagLog。
     *
     * 红线：所有回调参数都按构造脱敏——上游一律以 {@link Upstream#describe()}
     * 摘要（scheme/host/port/是否带认证）出现，异常只给类名+消息（本类与系统
     * socket 的异常消息均不含凭据），绝不传递账号/密码。
     */
    public interface DiagListener {
        /** 桥启动成功：上游摘要 + 本地监听端口 */
        void onBridgeStart(String upstreamDescribe, int localPort);

        /** 桥停止：上游摘要 */
        void onBridgeStop(String upstreamDescribe);

        /** 收到一个 CONNECT 目标（host:port） */
        void onConnectTarget(String host, int port);

        /** 一次上游连接/握手的结果：成功与否、耗时、失败时异常描述 */
        void onUpstreamResult(boolean ok, long elapsedMs, String error);

        /**
         * 上游响应码与最终回给 WebView 的状态码：如上游 407 → 回 502 的映射。
         * socks5 时 upstreamStatus 是其原生回复码（REP/认证状态），deliveredStatus 仍为 502/200。
         */
        void onUpstreamStatus(int upstreamStatus, int deliveredStatus);

        /** 隧道关闭：原因 idle/eof/error + 双向字节数（客户端→上游、上游→客户端） */
        void onTunnelClosed(String reason, long bytesUp, long bytesDown);
    }

    private static volatile DiagListener diagListener;

    /** 安装/卸下诊断监听（传 null 卸下）。仅诊断构建会安装。 */
    public static void setDiagListener(DiagListener listener) {
        diagListener = listener;
    }

    private static String errString(Throwable e) {
        String msg = e.getMessage();
        return e.getClass().getSimpleName() + (msg == null || msg.isEmpty() ? "" : ": " + msg);
    }

    private void fireUpstreamResult(boolean ok, long startNanos, Throwable error) {
        DiagListener l = diagListener;
        if (l == null) return;
        l.onUpstreamResult(ok, (System.nanoTime() - startNanos) / 1_000_000L,
                error == null ? null : errString(error));
    }

    private void fireUpstreamStatus(int upstreamStatus, int deliveredStatus) {
        DiagListener l = diagListener;
        if (l == null) return;
        l.onUpstreamStatus(upstreamStatus, deliveredStatus);
    }

    // ---------- 代理解析（复用仓库既有解析语义） ----------

    /**
     * 把代理 URL 解析成桥的上游端点。scheme/端口默认/账密拆分与
     * {@link ProxyChecker#parseSpec} 同一套语义（host/端口走 {@link ProxyResolver}），
     * 区别只在桥额外支持 https 上游。socks4 等桥不支持的类型返回 null，
     * 调用方应回退到原有直连行为。
     */
    static Upstream parseUpstream(String rawProxy) {
        if (rawProxy == null || rawProxy.trim().isEmpty()) return null;
        String normalized = ProxyChecker.normalize(rawProxy.trim());
        String lower = normalized.toLowerCase(Locale.ROOT);
        Kind kind;
        if (lower.startsWith("https://")) {
            kind = Kind.HTTPS;
        } else if (lower.startsWith("socks5://") || lower.startsWith("socks://")) {
            kind = Kind.SOCKS5;
        } else if (lower.startsWith("http://")) {
            kind = Kind.HTTP;
        } else {
            return null;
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
        return new Upstream(kind, host, port, user, pass);
    }

    private static String urlDecodeSafe(String s) {
        try {
            return java.net.URLDecoder.decode(s, "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }

    // ---------- 纯协议构造（可单测） ----------

    /** 上游 Basic 凭据头值： "Basic base64(user:pass)" */
    static String basicAuthorization(String user, String pass) {
        String pair = (user == null ? "" : user) + ":" + (pass == null ? "" : pass);
        return "Basic " + Base64.getEncoder()
                .encodeToString(pair.getBytes(StandardCharsets.UTF_8));
    }

    /** 发给 http/https 上游的 CONNECT 请求（含凭据头，如有） */
    static byte[] buildConnectRequest(String authority, Upstream up) {
        StringBuilder sb = new StringBuilder();
        sb.append("CONNECT ").append(authority).append(" HTTP/1.1\r\n");
        sb.append("Host: ").append(authority).append("\r\n");
        if (up != null && up.hasCredentials()) {
            sb.append("Proxy-Authorization: ")
                    .append(basicAuthorization(up.user, up.pass)).append("\r\n");
        }
        sb.append("\r\n");
        return sb.toString().getBytes(StandardCharsets.ISO_8859_1);
    }

    /** socks5 客户端问候：有凭据时同时提供无认证与账密两种方法 */
    static byte[] socksGreeting(Upstream up) {
        if (up != null && up.hasCredentials()) {
            return new byte[]{5, 2, 0, 2};
        }
        return new byte[]{5, 1, 0};
    }

    /** socks5 用户名/密码子协商请求（RFC 1929） */
    static byte[] socksUserPassAuth(String user, String pass) {
        byte[] u = (user == null ? "" : user).getBytes(StandardCharsets.UTF_8);
        byte[] p = (pass == null ? "" : pass).getBytes(StandardCharsets.UTF_8);
        if (u.length < 1 || u.length > 255 || p.length > 255) {
            throw new IllegalArgumentException("socks5 credential length out of range");
        }
        byte[] out = new byte[3 + u.length + p.length];
        out[0] = 1;
        out[1] = (byte) u.length;
        System.arraycopy(u, 0, out, 2, u.length);
        out[2 + u.length] = (byte) p.length;
        System.arraycopy(p, 0, out, 3 + u.length, p.length);
        return out;
    }

    /** socks5 CONNECT 命令：域名/IPv4/IPv6 字面量分别用 ATYP 3/1/4 */
    static byte[] socksConnectRequest(String host, int port) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(5);
        out.write(1);
        out.write(0);
        byte[] ip = parseIpLiteral(host);
        if (ip != null && ip.length == 4) {
            out.write(1);
            out.write(ip, 0, 4);
        } else if (ip != null && ip.length == 16) {
            out.write(4);
            out.write(ip, 0, 16);
        } else {
            byte[] name = host.getBytes(StandardCharsets.UTF_8);
            if (name.length < 1 || name.length > 255) {
                throw new IllegalArgumentException("socks5 destination hostname too long");
            }
            out.write(3);
            out.write(name.length);
            out.write(name, 0, name.length);
        }
        out.write((port >> 8) & 0xFF);
        out.write(port & 0xFF);
        return out.toByteArray();
    }

    private static byte[] parseIpLiteral(String host) {
        if (host == null) return null;
        try {
            // 只对字面量调用：含冒号按 IPv6 尝试；纯数字点分按 IPv4 尝试；其余不当 IP
            if (host.indexOf(':') >= 0 || host.matches("[0-9.]+")) {
                return InetAddress.getByName(host).getAddress();
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    /** 上游任何失败状态一律映射为 502（尤其 407 绝不透传给 WebView） */
    static int clientErrorForUpstreamStatus(int upstreamStatus) {
        return 502;
    }

    /** 回给 WebView 的普通错误响应 */
    static byte[] buildErrorResponse(int status, String reason) {
        String text = "HTTP/1.1 " + status + " " + reason + "\r\n"
                + "Content-Length: 0\r\n"
                + "Connection: close\r\n\r\n";
        return text.getBytes(StandardCharsets.ISO_8859_1);
    }

    /** 拆 authority（host:port / [v6]:port / host）→ [host, portStringOrNull]；坏格式返回 null */
    static String[] splitAuthority(String authority) {
        if (authority == null) return null;
        String a = authority.trim();
        if (a.isEmpty()) return null;
        if (a.startsWith("[")) {
            int end = a.indexOf(']');
            if (end < 0) return null;
            String host = a.substring(1, end);
            if (end + 1 == a.length()) return new String[]{host, null};
            if (a.charAt(end + 1) != ':') return null;
            return new String[]{host, a.substring(end + 2)};
        }
        int colon = a.lastIndexOf(':');
        if (colon < 0) return new String[]{a, null};
        // 非括号形式里出现多个冒号 = 裸 IPv6 无端口
        if (a.indexOf(':') != colon) return new String[]{a, null};
        return new String[]{a.substring(0, colon), a.substring(colon + 1)};
    }

    static int parsePortOrDefault(String s, int fallback) {
        if (s == null || s.isEmpty()) return fallback;
        try {
            int v = Integer.parseInt(s.trim());
            return v > 0 && v <= 65535 ? v : fallback;
        } catch (Exception e) {
            return fallback;
        }
    }

    // ---------- HTTP 头解析（可单测） ----------

    static final class Head {
        String startLine = "";
        final List<String[]> headers = new ArrayList<>();

        String header(String name) {
            for (String[] h : headers) {
                if (h[0].equalsIgnoreCase(name)) return h[1];
            }
            return null;
        }

        boolean hasToken(String name, String token) {
            for (String[] h : headers) {
                if (!h[0].equalsIgnoreCase(name)) continue;
                for (String part : h[1].split(",")) {
                    if (part.trim().equalsIgnoreCase(token)) return true;
                }
            }
            return false;
        }
    }

    static Head parseHead(byte[] raw) {
        Head head = new Head();
        String text = new String(raw, StandardCharsets.ISO_8859_1);
        String[] lines = text.split("\r\n|\n", -1);
        if (lines.length > 0) head.startLine = lines[0].trim();
        for (int i = 1; i < lines.length; i++) {
            String line = lines[i];
            if (line.isEmpty()) continue;
            int colon = line.indexOf(':');
            if (colon <= 0) continue;
            head.headers.add(new String[]{
                    line.substring(0, colon).trim(), line.substring(colon + 1).trim()});
        }
        return head;
    }

    /** 状态行 "HTTP/1.1 200 OK" → 200；解析不出返回 -1 */
    static int statusCodeOf(String statusLine) {
        if (statusLine == null) return -1;
        int sp1 = statusLine.indexOf(' ');
        if (sp1 < 0) return -1;
        int sp2 = statusLine.indexOf(' ', sp1 + 1);
        String num = sp2 < 0 ? statusLine.substring(sp1 + 1)
                : statusLine.substring(sp1 + 1, sp2);
        try {
            return Integer.parseInt(num.trim());
        } catch (Exception e) {
            return -1;
        }
    }

    /** 请求行 → [method, target, version]；坏格式返回 null */
    static String[] parseRequestLine(String line) {
        if (line == null) return null;
        String[] parts = line.trim().split("\\s+");
        if (parts.length != 3) return null;
        return parts;
    }

    enum Framing {NONE, LENGTH, CHUNKED, CLOSE}

    static final class BodySpec {
        final Framing framing;
        final long length;

        BodySpec(Framing framing, long length) {
            this.framing = framing;
            this.length = length;
        }
    }

    static BodySpec requestBody(Head head) {
        String te = head.header("Transfer-Encoding");
        if (te != null && te.toLowerCase(Locale.ROOT).contains("chunked")) {
            return new BodySpec(Framing.CHUNKED, -1);
        }
        Long cl = contentLength(head);
        if (cl != null) return new BodySpec(cl > 0 ? Framing.LENGTH : Framing.NONE, Math.max(cl, 0));
        return new BodySpec(Framing.NONE, 0);
    }

    static BodySpec responseBody(String method, int status, Head head) {
        if (method != null && method.equalsIgnoreCase("HEAD")) {
            return new BodySpec(Framing.NONE, 0);
        }
        if ((status >= 100 && status < 200) || status == 204 || status == 304) {
            return new BodySpec(Framing.NONE, 0);
        }
        String te = head.header("Transfer-Encoding");
        if (te != null && te.toLowerCase(Locale.ROOT).contains("chunked")) {
            return new BodySpec(Framing.CHUNKED, -1);
        }
        Long cl = contentLength(head);
        if (cl != null) return new BodySpec(cl > 0 ? Framing.LENGTH : Framing.NONE, Math.max(cl, 0));
        return new BodySpec(Framing.CLOSE, -1);
    }

    private static Long contentLength(Head head) {
        String cl = head.header("Content-Length");
        if (cl == null) return null;
        int comma = cl.indexOf(',');
        if (comma >= 0) cl = cl.substring(0, comma);
        try {
            return Long.parseLong(cl.trim());
        } catch (Exception e) {
            return null;
        }
    }

    // ---------- 流读取工具（可单测） ----------

    /**
     * 从流里读一个 HTTP 头（到 \r\n\r\n 或 \n\n 为止）。逐字节读，调用方须传
     * BufferedInputStream 以便头之后的数据留在缓冲里继续用同一流读取。
     * 干净 EOF（一个字节都没读到）返回 null；中途 EOF 抛 EOFException。
     */
    static byte[] readHeadBytes(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream(2048);
        int state = 0;
        int b;
        while ((b = in.read()) != -1) {
            buf.write(b);
            if (buf.size() > HEAD_LIMIT) throw new IOException("http head too large");
            switch (state) {
                case 0:
                    state = b == '\r' ? 1 : b == '\n' ? 2 : 0;
                    break;
                case 1: // \r
                    state = b == '\n' ? 2 : b == '\r' ? 1 : 0;
                    break;
                case 2: // \r\n 或 \n
                    if (b == '\n') return buf.toByteArray();
                    state = b == '\r' ? 3 : 0;
                    break;
                case 3: // \r\n\r
                    if (b == '\n') return buf.toByteArray();
                    state = b == '\r' ? 1 : 0;
                    break;
                default:
                    state = 0;
            }
        }
        if (buf.size() == 0) return null;
        throw new EOFException("eof inside http head");
    }

    static void copyBody(InputStream in, OutputStream out, BodySpec spec) throws IOException {
        switch (spec.framing) {
            case NONE:
                return;
            case LENGTH:
                copyExactly(in, out, spec.length);
                return;
            case CHUNKED:
                copyChunked(in, out);
                return;
            case CLOSE:
                copyUntilEof(in, out);
                return;
        }
    }

    private static void copyExactly(InputStream in, OutputStream out, long n) throws IOException {
        byte[] buf = new byte[BUFFER_SIZE];
        long left = n;
        while (left > 0) {
            int read = in.read(buf, 0, (int) Math.min(buf.length, left));
            if (read == -1) throw new EOFException("eof inside body");
            out.write(buf, 0, read);
            left -= read;
        }
    }

    private static void copyUntilEof(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[BUFFER_SIZE];
        int n;
        while ((n = in.read(buf)) != -1) {
            out.write(buf, 0, n);
            out.flush();
        }
    }

    /** 分块体逐字转发（解析块大小只为找结束点，数据原样写出，含扩展与尾头） */
    private static void copyChunked(InputStream in, OutputStream out) throws IOException {
        while (true) {
            byte[] sizeLine = readLineRaw(in);
            out.write(sizeLine);
            String s = new String(sizeLine, StandardCharsets.ISO_8859_1).trim();
            int semi = s.indexOf(';');
            if (semi >= 0) s = s.substring(0, semi).trim();
            long size;
            try {
                size = Long.parseLong(s, 16);
            } catch (Exception e) {
                throw new IOException("bad chunk size");
            }
            if (size == 0) {
                while (true) {
                    byte[] trailer = readLineRaw(in);
                    out.write(trailer);
                    if (trailer.length <= 2) break; // 空行（\n 或 \r\n）
                }
                out.flush();
                return;
            }
            copyExactly(in, out, size);
            byte[] crlf = readExactlyBytes(in, 2);
            out.write(crlf);
        }
    }

    private static byte[] readLineRaw(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream(128);
        int b;
        while ((b = in.read()) != -1) {
            buf.write(b);
            if (buf.size() > 8192) throw new IOException("line too long");
            if (b == '\n') return buf.toByteArray();
        }
        throw new EOFException("eof inside line");
    }

    private static byte[] readExactlyBytes(InputStream in, int n) throws IOException {
        byte[] out = new byte[n];
        int off = 0;
        while (off < n) {
            int read = in.read(out, off, n - off);
            if (read == -1) throw new EOFException("eof inside read");
            off += read;
        }
        return out;
    }

    // ---------- 桥本体 ----------

    private final Upstream upstream;
    private final Set<Socket> openSockets = ConcurrentHashMap.newKeySet();
    private final AtomicInteger activeHandlers = new AtomicInteger();
    private volatile boolean running;
    private ServerSocket serverSocket;

    public LocalProxyBridge(Upstream upstream) {
        this.upstream = upstream;
    }

    public Upstream upstream() {
        return upstream;
    }

    public boolean isRunning() {
        return running && serverSocket != null && !serverSocket.isClosed();
    }

    public int port() {
        ServerSocket ss = serverSocket;
        return ss == null ? -1 : ss.getLocalPort();
    }

    /** 绑 127.0.0.1 临时端口并开始接受连接；只做本地绑定，不碰上游。 */
    public synchronized boolean start() {
        if (serverSocket != null) return true;
        try {
            ServerSocket ss = new ServerSocket();
            ss.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0));
            serverSocket = ss;
            running = true;
            Thread t = new Thread(this::acceptLoop, "mlp-accept");
            t.setDaemon(true);
            t.start();
            DiagListener l = diagListener;
            if (l != null) l.onBridgeStart(upstream.describe(), ss.getLocalPort());
            return true;
        } catch (IOException e) {
            serverSocket = null;
            running = false;
            return false;
        }
    }

    /** 关监听并关闭全部在途连接（客户端与上游一并），线程均为守护线程随之退出。 */
    public synchronized void stop() {
        boolean wasRunning = running;
        running = false;
        closeQuietly(serverSocket);
        serverSocket = null;
        for (Socket s : new ArrayList<>(openSockets)) {
            closeQuietly(s);
        }
        openSockets.clear();
        if (wasRunning) {
            DiagListener l = diagListener;
            if (l != null) l.onBridgeStop(upstream.describe());
        }
    }

    private void acceptLoop() {
        ServerSocket ss = serverSocket;
        while (running) {
            final Socket client;
            try {
                client = ss.accept();
            } catch (IOException e) {
                return; // 监听已关（stop）或不可恢复
            }
            if (activeHandlers.get() >= MAX_CONNECTIONS) {
                closeQuietly(client);
                continue;
            }
            activeHandlers.incrementAndGet();
            Thread t = new Thread(() -> {
                try {
                    handleClient(client);
                } finally {
                    activeHandlers.decrementAndGet();
                }
            }, "mlp-conn");
            t.setDaemon(true);
            t.start();
        }
    }

    private void handleClient(Socket client) {
        openSockets.add(client);
        try {
            client.setTcpNoDelay(true);
            InputStream cin = new BufferedInputStream(client.getInputStream(), BUFFER_SIZE);
            OutputStream cout = client.getOutputStream();
            boolean keepAlive = true;
            while (keepAlive && running) {
                client.setSoTimeout(IDLE_TIMEOUT_MS);
                byte[] headBytes = readHeadBytes(cin);
                if (headBytes == null) break;
                Head head = parseHead(headBytes);
                String[] rl = parseRequestLine(head.startLine);
                if (rl == null) {
                    writeError(cout, 400, "Bad Request");
                    break;
                }
                if (rl[0].equalsIgnoreCase("CONNECT")) {
                    handleConnect(client, cin, cout, rl[1]);
                    break;
                }
                keepAlive = handlePlain(client, cin, cout, head, rl[0], rl[1], rl[2]);
            }
        } catch (IOException ignored) {
            // 对端断开/超时：直接收尾
        } finally {
            openSockets.remove(client);
            closeQuietly(client);
        }
    }

    private void handleConnect(Socket client, InputStream cin, OutputStream cout,
                               String authority) {
        String[] hp = splitAuthority(authority);
        if (hp == null || hp[0].isEmpty()) {
            writeError(cout, 400, "Bad Request");
            return;
        }
        int destPort = parsePortOrDefault(hp[1], 443);
        DiagListener listener = diagListener;
        if (listener != null) listener.onConnectTarget(hp[0], destPort);
        Tunnel tunnel = null;
        try {
            // socks 的结果事件由 openSocksTunnel 内部发（它同时服务普通 HTTP 路径），这里只管 http/https
            long t0 = System.nanoTime();
            try {
                tunnel = openTunnel(hp[0], destPort, authority);
            } catch (IOException e) {
                if (upstream.kind != Kind.SOCKS5) fireUpstreamResult(false, t0, e);
                throw e;
            }
            if (upstream.kind != Kind.SOCKS5) fireUpstreamResult(true, t0, null);
            cout.write("HTTP/1.1 200 Connection Established\r\n\r\n"
                    .getBytes(StandardCharsets.ISO_8859_1));
            cout.flush();
            relay(client, cin, cout, tunnel);
        } catch (IOException e) {
            writeError(cout, clientErrorForUpstreamStatus(
                    e instanceof UpstreamException ? ((UpstreamException) e).status : -1),
                    "Bad Gateway");
        } finally {
            if (tunnel != null) tunnel.close();
        }
    }

    /** 处理一个普通 HTTP 代理请求；返回是否可在同一客户端连接上继续收下一个请求 */
    private boolean handlePlain(Socket client, InputStream cin, OutputStream cout,
                                Head reqHead, String method, String target, String version) {
        Dest dest = resolveDestination(target, reqHead);
        if (dest == null) {
            writeError(cout, 400, "Bad Request");
            return false;
        }
        Socket upSocket = null;
        boolean wroteToClient = false;
        try {
            InputStream uin;
            OutputStream uout;
            String forwardTarget;
            boolean injectAuth;
            if (upstream.kind == Kind.SOCKS5) {
                Tunnel t = openSocksTunnel(dest.host, dest.port);
                upSocket = t.socket;
                uin = t.in;
                uout = t.out;
                forwardTarget = dest.originForm;
                injectAuth = false; // socks 已在握手时认证
            } else {
                long t0 = System.nanoTime();
                try {
                    upSocket = openTransport();
                } catch (IOException e) {
                    fireUpstreamResult(false, t0, e);
                    throw e;
                }
                fireUpstreamResult(true, t0, null);
                uin = new BufferedInputStream(upSocket.getInputStream(), BUFFER_SIZE);
                uout = upSocket.getOutputStream();
                forwardTarget = target; // 上游同为 HTTP 代理：绝对 URI 原样
                injectAuth = upstream.hasCredentials();
            }

            boolean upgrade = reqHead.header("Upgrade") != null;
            boolean expectContinue = "100-continue".equalsIgnoreCase(
                    reqHead.header("Expect") == null ? "" : reqHead.header("Expect").trim());
            StringBuilder sb = new StringBuilder();
            sb.append(method).append(' ').append(forwardTarget).append(' ')
                    .append(version).append("\r\n");
            for (String[] h : reqHead.headers) {
                String name = h[0];
                if (name.equalsIgnoreCase("Proxy-Authorization")
                        || name.equalsIgnoreCase("Proxy-Connection")) {
                    continue;
                }
                if (expectContinue && name.equalsIgnoreCase("Expect")) continue;
                if (!upgrade && name.equalsIgnoreCase("Connection")) continue;
                sb.append(name).append(": ").append(h[1]).append("\r\n");
            }
            if (injectAuth) {
                sb.append("Proxy-Authorization: ")
                        .append(basicAuthorization(upstream.user, upstream.pass)).append("\r\n");
            }
            sb.append("\r\n");
            uout.write(sb.toString().getBytes(StandardCharsets.ISO_8859_1));
            uout.flush();
            if (expectContinue) {
                cout.write("HTTP/1.1 100 Continue\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1));
                cout.flush();
                wroteToClient = true;
            }
            copyBody(cin, uout, requestBody(reqHead));
            uout.flush();

            upSocket.setSoTimeout(HANDSHAKE_TIMEOUT_MS);
            Head respHead = null;
            int status = -1;
            for (int i = 0; i < 5; i++) {
                byte[] hb = readHeadBytes(uin);
                if (hb == null) throw new IOException("upstream closed before response");
                Head h = parseHead(hb);
                int st = statusCodeOf(h.startLine);
                if (st >= 100 && st < 200 && st != 101) {
                    if (st != 100) { // 100 是给桥自己的，不转发
                        writeHead(cout, h, false);
                        wroteToClient = true;
                    }
                    continue;
                }
                respHead = h;
                status = st;
                break;
            }
            if (respHead == null) throw new IOException("too many interim responses");
            fireUpstreamStatus(status,
                    status == 407 ? clientErrorForUpstreamStatus(status) : status);
            if (status == 407) { // 绝不透传：统一 502
                if (!wroteToClient) writeError(cout, 502, "Bad Gateway");
                return false;
            }
            writeHead(cout, respHead, true);
            wroteToClient = true;
            if (status == 101) {
                // 协议升级（如 WebSocket）：其后是裸管道
                upSocket.setSoTimeout(IDLE_TIMEOUT_MS);
                relayStreams(client, cin, cout, upSocket, uin, uout);
                return false;
            }
            upSocket.setSoTimeout(IDLE_TIMEOUT_MS);
            BodySpec body = responseBody(method, status, respHead);
            copyBody(uin, cout, body);
            cout.flush();
            if (body.framing == Framing.CLOSE) return false;
            if (reqHead.hasToken("Connection", "close")) return false;
            if (version.equalsIgnoreCase("HTTP/1.0")
                    && !reqHead.hasToken("Connection", "keep-alive")) return false;
            String respVersion = respHead.startLine.split("\\s+")[0];
            if (respVersion.equalsIgnoreCase("HTTP/1.0")
                    && !respHead.hasToken("Connection", "keep-alive")) return false;
            if (respHead.hasToken("Connection", "close")) return false;
            return true;
        } catch (IOException e) {
            if (!wroteToClient) {
                writeError(cout, clientErrorForUpstreamStatus(
                        e instanceof UpstreamException ? ((UpstreamException) e).status : -1),
                        "Bad Gateway");
            }
            return false;
        } finally {
            closeQuietly(upSocket);
            if (upSocket != null) openSockets.remove(upSocket);
        }
    }

    private static final class Dest {
        final String host;
        final int port;
        final String originForm;

        Dest(String host, int port, String originForm) {
            this.host = host;
            this.port = port;
            this.originForm = originForm;
        }
    }

    /** 从绝对 URI 或 Host 头定出目标端点；originForm 是给 socks 直连目标时用的源形式 */
    private static Dest resolveDestination(String target, Head head) {
        String lower = target.toLowerCase(Locale.ROOT);
        if (lower.startsWith("http://") || lower.startsWith("https://")) {
            try {
                URI uri = URI.create(target);
                String host = uri.getHost();
                if (host == null || host.isEmpty()) return null;
                int port = uri.getPort();
                if (port <= 0) port = lower.startsWith("https://") ? 443 : 80;
                String path = uri.getRawPath();
                if (path == null || path.isEmpty()) path = "/";
                if (uri.getRawQuery() != null) path += "?" + uri.getRawQuery();
                return new Dest(host, port, path);
            } catch (Exception e) {
                return null;
            }
        }
        String hostHeader = head.header("Host");
        if (hostHeader == null) return null;
        String[] hp = splitAuthority(hostHeader);
        if (hp == null || hp[0].isEmpty()) return null;
        return new Dest(hp[0], parsePortOrDefault(hp[1], 80), target);
    }

    private void writeHead(OutputStream out, Head head, boolean stripProxyHeaders)
            throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append(head.startLine).append("\r\n");
        for (String[] h : head.headers) {
            String name = h[0];
            if (name.equalsIgnoreCase("Proxy-Connection")) continue;
            if (stripProxyHeaders && name.equalsIgnoreCase("Proxy-Authenticate")) continue;
            sb.append(name).append(": ").append(h[1]).append("\r\n");
        }
        sb.append("\r\n");
        out.write(sb.toString().getBytes(StandardCharsets.ISO_8859_1));
        out.flush();
    }

    private void writeError(OutputStream out, int status, String reason) {
        try {
            out.write(buildErrorResponse(status, reason));
            out.flush();
        } catch (IOException ignored) {
        }
    }

    // ---------- 上游连接 ----------

    private static final class Tunnel {
        final Socket socket;
        final InputStream in;
        final OutputStream out;

        Tunnel(Socket socket, InputStream in, OutputStream out) {
            this.socket = socket;
            this.in = in;
            this.out = out;
        }

        void close() {
            closeQuietly(socket);
        }
    }

    /** 到上游代理的传输连接：TCP（https 上游再叠 TLS），握手期超时 10 秒 */
    private Socket openTransport() throws IOException {
        Socket raw = new Socket();
        openSockets.add(raw);
        SSLSocket tls = null;
        try {
            raw.connect(new InetSocketAddress(upstream.host, upstream.port), CONNECT_TIMEOUT_MS);
            raw.setTcpNoDelay(true);
            raw.setSoTimeout(HANDSHAKE_TIMEOUT_MS);
            if (upstream.kind == Kind.HTTPS) {
                SSLSocketFactory factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
                tls = (SSLSocket) factory.createSocket(raw, upstream.host, upstream.port, true);
                openSockets.add(tls);
                tls.setSoTimeout(HANDSHAKE_TIMEOUT_MS);
                tls.startHandshake();
                return tls;
            }
            return raw;
        } catch (IOException e) {
            if (tls != null) {
                openSockets.remove(tls);
                closeQuietly(tls);
            }
            openSockets.remove(raw);
            closeQuietly(raw);
            throw e;
        }
    }

    private Tunnel openTunnel(String destHost, int destPort, String authority) throws IOException {
        if (upstream.kind == Kind.SOCKS5) {
            return openSocksTunnel(destHost, destPort);
        }
        Socket transport = openTransport();
        try {
            InputStream in = new BufferedInputStream(transport.getInputStream(), BUFFER_SIZE);
            OutputStream out = transport.getOutputStream();
            out.write(buildConnectRequest(authority, upstream));
            out.flush();
            for (int i = 0; i < 5; i++) {
                byte[] hb = readHeadBytes(in);
                if (hb == null) throw new IOException("upstream closed during CONNECT");
                Head h = parseHead(hb);
                int status = statusCodeOf(h.startLine);
                if (status >= 100 && status < 200 && status != 101) continue;
                if (status < 200 || status >= 300) {
                    fireUpstreamStatus(status, clientErrorForUpstreamStatus(status));
                    throw new UpstreamException(status, "upstream CONNECT rejected");
                }
                fireUpstreamStatus(status, status);
                transport.setSoTimeout(IDLE_TIMEOUT_MS);
                return new Tunnel(transport, in, out);
            }
            throw new IOException("too many interim responses");
        } catch (IOException e) {
            openSockets.remove(transport);
            closeQuietly(transport);
            throw e;
        }
    }

    /** socks 隧道：结果事件在这里统一发（CONNECT 与普通 HTTP 两条路径共用本方法） */
    private Tunnel openSocksTunnel(String destHost, int destPort) throws IOException {
        if (diagListener == null) return openSocksTunnelInner(destHost, destPort);
        long t0 = System.nanoTime();
        try {
            Tunnel t = openSocksTunnelInner(destHost, destPort);
            fireUpstreamResult(true, t0, null);
            return t;
        } catch (IOException e) {
            fireUpstreamResult(false, t0, e);
            throw e;
        }
    }

    private Tunnel openSocksTunnelInner(String destHost, int destPort) throws IOException {
        Socket raw = new Socket();
        openSockets.add(raw);
        try {
            raw.connect(new InetSocketAddress(upstream.host, upstream.port), CONNECT_TIMEOUT_MS);
            raw.setTcpNoDelay(true);
            raw.setSoTimeout(HANDSHAKE_TIMEOUT_MS);
            InputStream in = new BufferedInputStream(raw.getInputStream(), BUFFER_SIZE);
            OutputStream out = raw.getOutputStream();
            out.write(socksGreeting(upstream));
            out.flush();
            byte[] greeting = readExactlyBytes(in, 2);
            if (greeting[0] != 5) throw new IOException("bad socks5 greeting");
            int method = greeting[1] & 0xFF;
            if (method == 2) {
                if (!upstream.hasCredentials()) {
                    throw new IOException("socks5 server requires auth but none configured");
                }
                out.write(socksUserPassAuth(upstream.user, upstream.pass));
                out.flush();
                byte[] authResp = readExactlyBytes(in, 2);
                if (authResp[0] != 1 || authResp[1] != 0) {
                    fireUpstreamStatus(407, clientErrorForUpstreamStatus(407));
                    throw new UpstreamException(407, "socks5 auth failed");
                }
            } else if (method != 0) {
                throw new IOException("socks5 method not acceptable");
            }
            out.write(socksConnectRequest(destHost, destPort));
            out.flush();
            byte[] reply = readExactlyBytes(in, 4);
            if (reply[0] != 5) throw new IOException("bad socks5 reply");
            int rep = reply[1] & 0xFF;
            if (rep != 0) {
                fireUpstreamStatus(rep, clientErrorForUpstreamStatus(rep));
                throw new UpstreamException(rep, "socks5 connect rejected");
            }
            int atyp = reply[3] & 0xFF;
            int addrLen;
            switch (atyp) {
                case 1:
                    addrLen = 4;
                    break;
                case 4:
                    addrLen = 16;
                    break;
                case 3:
                    addrLen = readExactlyBytes(in, 1)[0] & 0xFF;
                    break;
                default:
                    throw new IOException("bad socks5 reply address type");
            }
            readExactlyBytes(in, addrLen + 2);
            raw.setSoTimeout(IDLE_TIMEOUT_MS);
            return new Tunnel(raw, in, out);
        } catch (IOException e) {
            openSockets.remove(raw);
            closeQuietly(raw);
            throw e;
        }
    }

    // ---------- 双向管道 ----------

    /**
     * 双向裸字节转发。两条泵共享活动时间戳：任一方向有数据就续命，
     * 只有双向都静默超过 IDLE_TIMEOUT_MS 才收尾——流式响应不会被误杀。
     */
    private void relay(Socket client, InputStream cin, OutputStream cout, Tunnel tunnel) {
        try {
            client.setSoTimeout(IDLE_TIMEOUT_MS);
        } catch (IOException ignored) {
        }
        relayStreams(client, cin, cout, tunnel.socket, tunnel.in, tunnel.out);
    }

    private void relayStreams(Socket aSock, InputStream aIn, OutputStream aOut,
                              Socket bSock, InputStream bIn, OutputStream bOut) {
        AtomicLong lastActivity = new AtomicLong(System.currentTimeMillis());
        DiagListener listener = diagListener;
        if (listener == null) {
            // 无诊断监听：与原实现完全一致的裸管道，不计数不开销
            Thread other = new Thread(() -> {
                pump(bIn, aOut, lastActivity, null, null);
                closeQuietly(aSock);
                closeQuietly(bSock);
            }, "mlp-pump");
            other.setDaemon(true);
            other.start();
            pump(aIn, bOut, lastActivity, null, null);
            closeQuietly(aSock);
            closeQuietly(bSock);
            return;
        }
        // 诊断监听在场：统计双向字节数与关闭原因，收尾时回报一次
        AtomicLong aToB = new AtomicLong();
        AtomicLong bToA = new AtomicLong();
        AtomicReference<String> closeReason = new AtomicReference<>();
        Thread other = new Thread(() -> {
            pump(bIn, aOut, lastActivity, bToA, closeReason);
            closeQuietly(aSock);
            closeQuietly(bSock);
        }, "mlp-pump");
        other.setDaemon(true);
        other.start();
        pump(aIn, bOut, lastActivity, aToB, closeReason);
        closeQuietly(aSock);
        closeQuietly(bSock);
        try {
            other.join(2000);
        } catch (InterruptedException ignored) {
        }
        String reason = closeReason.get();
        listener.onTunnelClosed(reason == null ? "error" : reason, aToB.get(), bToA.get());
    }

    /**
     * 单方向泵。byteCounter/closeReason 为 null 时是纯转发（正式路径）；
     * 诊断时计数并记录本方向的结束原因（先到者为准，发起收尾的一方先写下原因，
     * 被关 socket 的另一方随后读/写出错不会覆盖）。
     */
    private void pump(InputStream in, OutputStream out, AtomicLong lastActivity,
                      AtomicLong byteCounter, AtomicReference<String> closeReason) {
        byte[] buf = new byte[BUFFER_SIZE];
        try {
            while (true) {
                int n;
                try {
                    n = in.read(buf);
                } catch (SocketTimeoutException idle) {
                    if (System.currentTimeMillis() - lastActivity.get() < IDLE_TIMEOUT_MS) {
                        continue; // 另一方向还在动，不算空闲
                    }
                    markReason(closeReason, "idle");
                    return;
                }
                if (n == -1) {
                    markReason(closeReason, "eof");
                    return;
                }
                out.write(buf, 0, n);
                out.flush();
                if (byteCounter != null) byteCounter.addAndGet(n);
                lastActivity.set(System.currentTimeMillis());
            }
        } catch (IOException ignored) {
            // 任一方向断开即收尾（收尾动作在 relayStreams 里关双端 socket）
            markReason(closeReason, "error");
        }
    }

    private static void markReason(AtomicReference<String> holder, String reason) {
        if (holder != null) holder.compareAndSet(null, reason);
    }

    private static void closeQuietly(Socket s) {
        if (s != null) {
            try {
                s.close();
            } catch (IOException ignored) {
            }
        }
    }

    private static void closeQuietly(ServerSocket s) {
        if (s != null) {
            try {
                s.close();
            } catch (IOException ignored) {
            }
        }
    }
}
