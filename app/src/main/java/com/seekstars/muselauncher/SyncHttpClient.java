package com.seekstars.muselauncher;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;

/**
 * NAS 同步传输层（薄封装）：普通 HTTP PUT/GET（WebDAV 风格），
 * Basic Auth 用户名固定 "muse"，密码 = 同步口令（与文件加密口令同一物两用，已定设计）。
 *
 * 基地址按设置里的顺序逐个尝试：某个地址能给出明确响应（200/404/401 等 HTTP 应答）
 * 即视为「可达」并锁定为本轮会话的基地址；只有连接层失败（超时/拒绝/无路由）
 * 才换下一个。GET 404 表示远端尚无该文件，返回 null 而不是抛错。
 * 本类只做网络 IO，不碰 Android UI；所有方法都应在后台线程调用。
 */
final class SyncHttpClient {

    static final String DOC_PATH = "/sync.bin";
    private static final int CONNECT_TIMEOUT_MS = 8000;
    private static final int READ_TIMEOUT_MS = 15000;
    private static final int MAX_BYTES = 32 * 1024 * 1024;

    private SyncHttpClient() {
    }

    static String bgPath(String syncId) {
        return "/bg_" + syncId + ".jpg";
    }

    /** 一轮同步锁定的会话：命中的基地址 + 拉到的远端文档（docBytes 为 null = 远端尚无文件） */
    static final class Session {
        final String base;
        final byte[] docBytes;

        Session(String base, byte[] docBytes) {
            this.base = base;
            this.docBytes = docBytes;
        }
    }

    /**
     * 按顺序探测基地址并拉取 /sync.bin。
     *
     * @throws IOException 全部基地址连接层失败，或命中地址返回非预期状态码（如 401 口令不对）
     */
    static Session openSession(List<String> bases, String password) throws IOException {
        IOException lastError = null;
        for (String base : bases) {
            try {
                byte[] doc = get(base, DOC_PATH, password);
                return new Session(base, doc);
            } catch (HttpStatusException e) {
                // 有 HTTP 应答 = 地址可达但状态不对（401/500 等）：锁定失败原因，不再试其他地址
                throw e;
            } catch (IOException e) {
                lastError = e; // 连接层失败，试下一个地址
            }
        }
        throw lastError != null ? lastError : new IOException("no sync base configured");
    }

    /** GET 文件；404 返回 null，其余非 200 抛 HttpStatusException */
    static byte[] get(String base, String path, String password) throws IOException {
        HttpURLConnection conn = connect(base, path, "GET", password);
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
    static void put(String base, String path, byte[] data, String password) throws IOException {
        HttpURLConnection conn = connect(base, path, "PUT", password);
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

    private static HttpURLConnection connect(String base, String path, String method,
                                             String password) throws IOException {
        String b = base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
        HttpURLConnection conn = (HttpURLConnection) new URL(b + path).openConnection();
        conn.setRequestMethod(method);
        conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
        conn.setReadTimeout(READ_TIMEOUT_MS);
        conn.setRequestProperty("Authorization", "Basic " + Base64.getEncoder().encodeToString(
                ("muse:" + password).getBytes(StandardCharsets.UTF_8)));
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
