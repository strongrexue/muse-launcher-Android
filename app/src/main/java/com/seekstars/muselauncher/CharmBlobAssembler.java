package com.seekstars.muselauncher;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.util.Base64;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * blob 字节回传的宿主侧组装器（纯 Java，可单测）。
 *
 * 页面侧 {@link CharmHarvestHelper} 在宿主请求时把某个状态的 blob 视频
 * 字节经 MuseCharm 桥分片回传：
 *   onBlobBegin {tid, status, mime, size}
 *   onBlobChunk {tid, seq, b64}（单片 base64 ≤12KB，seq 从 0 连续递增）
 *   onBlobEnd   {tid}
 * 本类按 tid 维护会话：begin 校验 mime 为 video/* 且 0 < size ≤ 8MB；
 * chunk 必须严格按序到达且累计不得超过声明 size，乱序/超限即整会话
 * 丢弃；end 时总字节与声明 size 不一致同样丢弃。会话 30 秒超时自动
 * 清理（在 begin 时顺带 purge），并发会话上限 4 个。
 *
 * 组装成功只产出字节，落盘由 MainActivity 负责（文件名经
 * {@link #fileNameFor} 安全化：状态名只保留字母/数字/CJK 与 ._-，
 * 其余替换为下划线）。
 */
public final class CharmBlobAssembler {

    public static final int MAX_BLOB_BYTES = 8 * 1024 * 1024;
    private static final long SESSION_TTL_MS = 30_000L;
    private static final int MAX_SESSIONS = 4;

    // ---------- 桥消息模型 ----------

    public static final class BeginInfo {
        public final String tid;
        public final String status;
        public final String mime;
        public final long size;

        BeginInfo(String tid, String status, String mime, long size) {
            this.tid = tid;
            this.status = status;
            this.mime = mime;
            this.size = size;
        }
    }

    public static final class ChunkInfo {
        public final String tid;
        public final int seq;
        public final byte[] data;

        ChunkInfo(String tid, int seq, byte[] data) {
            this.tid = tid;
            this.seq = seq;
            this.data = data;
        }
    }

    public static final class EndInfo {
        public final String tid;

        EndInfo(String tid) {
            this.tid = tid;
        }
    }

    /** 组装成品：状态 + mime + 完整字节 */
    public static final class Assembled {
        public final long accountId;
        public final String status;
        public final String mime;
        public final byte[] data;

        Assembled(long accountId, String status, String mime, byte[] data) {
            this.accountId = accountId;
            this.status = status;
            this.mime = mime;
            this.data = data;
        }
    }

    // ---------- 桥消息解析 ----------

    public static BeginInfo parseBlobBegin(String json) {
        JSONObject obj = CharmHarvestStore.parseCharmObject(json, "blobBegin");
        if (obj == null) return null;
        String tid = CharmHarvestStore.optStringStrict(obj, "tid");
        String status = CharmHarvestStore.optStringStrict(obj, "status");
        String mime = CharmHarvestStore.optStringStrict(obj, "mime");
        long size = obj.optLong("size", -1L);
        if (tid.isEmpty() || status.isEmpty()) return null;
        return new BeginInfo(tid, status, mime, size);
    }

    public static ChunkInfo parseBlobChunk(String json) {
        JSONObject obj = CharmHarvestStore.parseCharmObject(json, "blobChunk");
        if (obj == null) return null;
        String tid = CharmHarvestStore.optStringStrict(obj, "tid");
        if (tid.isEmpty() || !obj.has("seq")) return null;
        Object seqRaw = obj.opt("seq");
        if (!(seqRaw instanceof Number)) return null;
        String b64 = CharmHarvestStore.optStringStrict(obj, "b64");
        if (b64.isEmpty()) return null;
        byte[] data;
        try {
            data = Base64.getDecoder().decode(b64);
        } catch (IllegalArgumentException e) {
            return null;
        }
        return new ChunkInfo(tid, ((Number) seqRaw).intValue(), data);
    }

    public static EndInfo parseBlobEnd(String json) {
        JSONObject obj = CharmHarvestStore.parseCharmObject(json, "blobEnd");
        if (obj == null) return null;
        String tid = CharmHarvestStore.optStringStrict(obj, "tid");
        if (tid.isEmpty()) return null;
        return new EndInfo(tid);
    }

    // ---------- 会话组装 ----------

    private static final class Session {
        final long accountId;
        final String status;
        final String mime;
        final long size;
        final long startedAtMs;
        final ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int nextSeq = 0;

        Session(long accountId, BeginInfo info, long nowMs) {
            this.accountId = accountId;
            this.status = info.status;
            this.mime = info.mime;
            this.size = info.size;
            this.startedAtMs = nowMs;
        }
    }

    private final Map<String, Session> sessions = new LinkedHashMap<>();

    public synchronized boolean begin(long accountId, BeginInfo info, long nowMs) {
        purgeExpired(nowMs);
        if (info == null || info.tid.isEmpty() || info.status.isEmpty()) return false;
        if (!info.mime.startsWith("video/")) return false;
        if (info.size <= 0 || info.size > MAX_BLOB_BYTES) return false;
        if (sessions.containsKey(info.tid)) return false;
        if (sessions.size() >= MAX_SESSIONS) return false;
        sessions.put(info.tid, new Session(accountId, info, nowMs));
        return true;
    }

    /** 分片到达：乱序/超限即丢弃整会话并返回 false */
    public synchronized boolean chunk(ChunkInfo info) {
        if (info == null) return false;
        Session s = sessions.get(info.tid);
        if (s == null) return false;
        if (info.data == null || info.seq != s.nextSeq
                || s.buf.size() + info.data.length > s.size) {
            sessions.remove(info.tid);
            return false;
        }
        s.buf.write(info.data, 0, info.data.length);
        s.nextSeq++;
        return true;
    }

    /** 结束：总字节与声明 size 一致才交出成品，否则丢弃返回 null */
    public synchronized Assembled end(EndInfo info) {
        if (info == null) return null;
        Session s = sessions.remove(info.tid);
        if (s == null) return null;
        if (s.buf.size() != s.size) return null;
        return new Assembled(s.accountId, s.status, s.mime, s.buf.toByteArray());
    }

    public synchronized void drop(String tid) {
        if (tid != null) sessions.remove(tid);
    }

    public synchronized int activeSessions() {
        return sessions.size();
    }

    private void purgeExpired(long nowMs) {
        Iterator<Map.Entry<String, Session>> it = sessions.entrySet().iterator();
        while (it.hasNext()) {
            if (nowMs - it.next().getValue().startedAtMs > SESSION_TTL_MS) it.remove();
        }
    }

    // ---------- 文件名 ----------

    /** 状态名安全化：只留字母/数字/CJK 与 ._-，其余替换为 _；空结果回退 "status" */
    public static String sanitizeStatusForFile(String status) {
        if (status == null) return "status";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < status.length() && sb.length() < 40; i++) {
            char c = status.charAt(i);
            boolean keep = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9') || c == '.' || c == '_' || c == '-'
                    || (c >= '\u4e00' && c <= '\u9fff');
            sb.append(keep ? c : '_');
        }
        String out = sb.toString();
        return out.isEmpty() ? "status" : out;
    }

    public static String extensionForMime(String mime) {
        return mime != null && mime.contains("webm") ? "webm" : "mp4";
    }

    public static String fileNameFor(String status, String mime) {
        return sanitizeStatusForFile(status) + "." + extensionForMime(mime);
    }
}
