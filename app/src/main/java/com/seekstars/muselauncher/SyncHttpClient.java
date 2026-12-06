package com.seekstars.muselauncher;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;

/**
 * NAS 同步传输层（薄封装）：普通 HTTP PUT/GET（WebDAV 风格），
 * Basic Auth 用户名取同步设置里的用户名，留空回退协议默认 "muse"，
 * 密码 = 同步口令（与文件加密口令同一物两用，已定设计）。
 *
 * 基地址按设置里的顺序逐个尝试：某个地址能给出明确响应（200/404/401 等 HTTP 应答）
 * 即视为「可达」并锁定为本轮会话的基地址；只有连接层失败（超时/拒绝/无路由）
 * 才换下一个。GET 404 表示远端尚无该文件，返回 null 而不是抛错。
 * 逐地址的尝试结果会随 {@link SessionOpenException} 抛给上层，用于生成人话报错。
 * 本类只做网络 IO，不碰 Android UI；所有方法都应在后台线程调用。
 */
final class SyncHttpClient {

    static final String DOC_PATH = "/sync.bin";
    /** 同步设置未填用户名时的回退用户名（协议默认，与 NAS 侧 WebDAV 部署一致） */
    static final String DEFAULT_AUTH_USER = "muse";
    private static final int CONNECT_TIMEOUT_MS = 8000;
    private static final int READ_TIMEOUT_MS = 15000;
    private static final int MAX_BYTES = 32 * 1024 * 1024;

    private SyncHttpClient() {
    }

    /** 连接时实际使用的 Basic Auth 用户名：设置里填了就用填的（去空白），留空回退协议默认 */
    static String resolveAuthUser(String configured) {
        if (configured == null) return DEFAULT_AUTH_USER;
        String u = configured.trim();
        return u.isEmpty() ? DEFAULT_AUTH_USER : u;
    }

    /** 连接层失败的粗分类，供上层映射到本地化人话文案 */
    enum FailureKind {
        TIMEOUT, REFUSED, UNKNOWN_HOST, CLEARTEXT_BLOCKED, OTHER
    }

    /**
     * 按异常类型与 message 关键词分类连接层失败：
     * 明文拦截（Android 的 Cleartext HTTP traffic ... not permitted）、超时、拒绝、找不到主机。
     */
    static FailureKind classify(IOException e) {
        String msg = e != null && e.getMessage() != null
                ? e.getMessage().toLowerCase(Locale.ROOT) : "";
        if (msg.contains("cleartext")) return FailureKind.CLEARTEXT_BLOCKED;
        if (e instanceof SocketTimeoutException || msg.contains("timeout")
                || msg.contains("timed out")) {
            return FailureKind.TIMEOUT;
        }
        if (e instanceof UnknownHostException || msg.contains("unable to resolve host")
                || msg.contains("no address associated with hostname")) {
            return FailureKind.UNKNOWN_HOST;
        }
        if (msg.contains("connection refused") || msg.contains("econnrefused")) {
            return FailureKind.REFUSED;
        }
        return FailureKind.OTHER;
    }

    /** 单个基地址的一次尝试结果：httpCode > 0 表示拿到了 HTTP 应答，否则 kind 是连接层失败分类 */
    static final class Attempt {
        final String base;
        final int httpCode;
        final FailureKind kind;
        final String detail;

        private Attempt(String base, int httpCode, FailureKind kind, String detail) {
            this.base = base;
            this.httpCode = httpCode;
            this.kind = kind;
            this.detail = detail;
        }

        static Attempt http(String base, int code) {
            return new Attempt(base, code, null, null);
        }

        static Attempt io(String base, IOException e) {
            String msg = e.getMessage();
            return new Attempt(base, 0, classify(e),
                    msg == null ? "" : msg.trim());
        }
    }

    /** 全部基地址都失败（或命中地址返回错误状态码）时抛出，携带逐地址尝试结果供上层生成报错 */
    static final class SessionOpenException extends IOException {
        final List<Attempt> attempts;
        /** 锁定失败的 HTTP 状态码（地址可达但状态不对，如 401）；0 = 全是连接层失败/无地址 */
        final int httpCode;

        SessionOpenException(List<Attempt> attempts, int httpCode) {
            super(httpCode > 0 ? "HTTP " + httpCode + " while opening sync session"
                    : "all sync bases failed");
            this.attempts = attempts;
            this.httpCode = httpCode;
        }
    }

    static String bgPath(String syncId) {
        return "/bg_" + syncId + ".jpg";
    }

    static String avPath(String syncId) {
        return "/av_" + syncId + ".png";
    }

    /** 一轮同步锁定的会话：命中的基地址 + 实际认证用户名 + 拉到的远端文档（docBytes 为 null = 远端尚无文件） */
    static final class Session {
        final String base;
        final String user;
        final byte[] docBytes;

        Session(String base, String user, byte[] docBytes) {
            this.base = base;
            this.user = user;
            this.docBytes = docBytes;
        }
    }

    /**
     * 按顺序探测基地址并拉取 /sync.bin。
     *
     * @throws SessionOpenException 全部基地址连接层失败，或命中地址返回非预期状态码
     *                               （如 401 口令不对）；异常携带逐地址尝试结果
     */
    static Session openSession(List<String> bases, String user, String password)
            throws IOException {
        String authUser = resolveAuthUser(user);
        List<Attempt> attempts = new ArrayList<>();
        if (bases != null) {
            for (String base : bases) {
                try {
                    byte[] doc = get(base, DOC_PATH, authUser, password);
                    return new Session(base, authUser, doc);
                } catch (HttpStatusException e) {
                    // 有 HTTP 应答 = 地址可达但状态不对（401/500 等）：锁定失败原因，不再试其他地址
                    attempts.add(Attempt.http(base, e.code));
                    throw new SessionOpenException(attempts, e.code);
                } catch (IOException e) {
                    attempts.add(Attempt.io(base, e)); // 连接层失败，试下一个地址
                }
            }
        }
        throw new SessionOpenException(attempts, 0);
    }

    /** GET 文件；404 返回 null，其余非 200 抛 HttpStatusException */
    static byte[] get(String base, String path, String user, String password) throws IOException {
        HttpURLConnection conn = connect(base, path, "GET", user, password);
        try {
            int code = conn.getResponseCode();
            if (code == HttpURLConnection.HTTP_NOT_FOUND) return null;
            if (code != HttpURLConnection.HTTP_OK) throw new HttpStatusException(code, path);
            try (InputStream in = conn.getInputStream()) {
                return readAll(in);
            }
        } finally {
            conn.disconnect();
        }
    }

    /** PUT 文件；非 2xx 抛 HttpStatusException */
    static void put(String base, String path, byte[] data, String user, String password)
            throws IOException {
        HttpURLConnection conn = connect(base, path, "PUT", user, password);
        try {
            conn.setDoOutput(true);
            conn.setFixedLengthStreamingMode(data.length);
            try (OutputStream out = conn.getOutputStream()) {
                out.write(data);
            }
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) throw new HttpStatusException(code, path);
        } finally {
            conn.disconnect();
        }
    }

    /** DELETE 文件；2xx 与 404（本就不存在）都算成功，其余非 2xx 抛 HttpStatusException */
    static void delete(String base, String path, String user, String password)
            throws IOException {
        HttpURLConnection conn = connect(base, path, "DELETE", user, password);
        try {
            int code = conn.getResponseCode();
            if ((code < 200 || code >= 300) && code != HttpURLConnection.HTTP_NOT_FOUND) {
                throw new HttpStatusException(code, path);
            }
        } finally {
            conn.disconnect();
        }
    }

    private static HttpURLConnection connect(String base, String path, String method,
                                             String user, String password) throws IOException {
        String b = base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
        HttpURLConnection conn = (HttpURLConnection) new URL(b + path).openConnection();
        conn.setRequestMethod(method);
        conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
        conn.setReadTimeout(READ_TIMEOUT_MS);
        conn.setRequestProperty("Authorization", "Basic " + Base64.getEncoder().encodeToString(
                (resolveAuthUser(user) + ":" + password).getBytes(StandardCharsets.UTF_8)));
        return conn;
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int n;
        while ((n = in.read(buffer)) != -1) {
            if (bytes.size() + n > MAX_BYTES) throw new IOException("sync file too large");
            bytes.write(buffer, 0, n);
        }
        return bytes.toByteArray();
    }

    /** 服务器给了明确 HTTP 应答但状态不对（401 口令错误 / 5xx 等），与连接层失败区分 */
    static final class HttpStatusException extends IOException {
        final int code;

        HttpStatusException(int code, String path) {
            super("HTTP " + code + " for " + path);
            this.code = code;
        }
    }
}
