package com.seekstars.muselauncher;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * CharmBlobAssembler：桥消息解析（blobBegin/Chunk/End）、按序组装、
 * 乱序/超限丢弃、文件名安全化。
 */
public class CharmBlobAssemblerTest {

    private static String beginJson(String tid, String status, String mime, long size) {
        return "{\"__museCharm\":true,\"kind\":\"blobBegin\",\"tid\":\"" + tid
                + "\",\"status\":\"" + status + "\",\"mime\":\"" + mime
                + "\",\"size\":" + size + "}";
    }

    private static String chunkJson(String tid, int seq, byte[] data) {
        return "{\"__museCharm\":true,\"kind\":\"blobChunk\",\"tid\":\"" + tid
                + "\",\"seq\":" + seq + ",\"b64\":\""
                + Base64.getEncoder().encodeToString(data) + "\"}";
    }

    private static String endJson(String tid) {
        return "{\"__museCharm\":true,\"kind\":\"blobEnd\",\"tid\":\"" + tid + "\"}";
    }

    private static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    // ---------- 解析 ----------

    @Test
    public void parse_validMessages() {
        CharmBlobAssembler.BeginInfo b = CharmBlobAssembler.parseBlobBegin(
                beginJson("b1x", "空闲中", "video/mp4", 12345));
        assertNotNull(b);
        assertEquals("b1x", b.tid);
        assertEquals("空闲中", b.status);
        assertEquals("video/mp4", b.mime);
        assertEquals(12345L, b.size);

        CharmBlobAssembler.ChunkInfo c = CharmBlobAssembler.parseBlobChunk(
                chunkJson("b1x", 3, bytes("hello")));
        assertNotNull(c);
        assertEquals(3, c.seq);
        assertArrayEquals(bytes("hello"), c.data);

        assertNotNull(CharmBlobAssembler.parseBlobEnd(endJson("b1x")));
    }

    @Test
    public void parse_rejectsWrongKindBadBase64AndMissingFields() {
        assertNull(CharmBlobAssembler.parseBlobBegin(endJson("b1x")));
        assertNull(CharmBlobAssembler.parseBlobBegin(
                "{\"__museCharm\":true,\"kind\":\"blobBegin\",\"tid\":\"\","
                        + "\"status\":\"空闲中\",\"mime\":\"video/mp4\",\"size\":10}"));
        assertNull(CharmBlobAssembler.parseBlobChunk(
                "{\"__museCharm\":true,\"kind\":\"blobChunk\",\"tid\":\"b1x\","
                        + "\"seq\":0,\"b64\":\"!!!not-base64!!!\"}"));
        assertNull(CharmBlobAssembler.parseBlobChunk(
                "{\"__museCharm\":true,\"kind\":\"blobChunk\",\"tid\":\"b1x\",\"b64\":\"aGk=\"}"));
        assertNull(CharmBlobAssembler.parseBlobEnd("not json"));
        assertNull(CharmBlobAssembler.parseBlobBegin(null));
    }

    // ---------- 组装 ----------

    @Test
    public void assemble_inOrderChunks() {
        CharmBlobAssembler a = new CharmBlobAssembler();
        assertTrue(a.begin(7L, CharmBlobAssembler.parseBlobBegin(
                beginJson("t1", "努力工作中", "video/webm", 11)), 1000L));
        assertTrue(a.chunk(CharmBlobAssembler.parseBlobChunk(chunkJson("t1", 0, bytes("hello")))));
        assertTrue(a.chunk(CharmBlobAssembler.parseBlobChunk(chunkJson("t1", 1, bytes(" worl")))));
        assertTrue(a.chunk(CharmBlobAssembler.parseBlobChunk(chunkJson("t1", 2, bytes("d")))));
        CharmBlobAssembler.Assembled done = a.end(CharmBlobAssembler.parseBlobEnd(endJson("t1")));
        assertNotNull(done);
        assertEquals(7L, done.accountId);
        assertEquals("努力工作中", done.status);
        assertEquals("video/webm", done.mime);
        assertArrayEquals(bytes("hello world"), done.data);
        assertEquals(0, a.activeSessions());
    }

    @Test
    public void assemble_outOfOrderChunkDropsSession() {
        CharmBlobAssembler a = new CharmBlobAssembler();
        assertTrue(a.begin(1L, CharmBlobAssembler.parseBlobBegin(
                beginJson("t2", "空闲中", "video/mp4", 10)), 0L));
        // seq 1 先到 → 乱序，整会话丢弃
        assertFalse(a.chunk(CharmBlobAssembler.parseBlobChunk(chunkJson("t2", 1, bytes("abcde")))));
        assertEquals(0, a.activeSessions());
        // 之后的合法分片也无处可去，end 拿不到成品
        assertFalse(a.chunk(CharmBlobAssembler.parseBlobChunk(chunkJson("t2", 0, bytes("abcde")))));
        assertNull(a.end(CharmBlobAssembler.parseBlobEnd(endJson("t2"))));
    }

    @Test
    public void assemble_overshootAndBadBeginRejected() {
        CharmBlobAssembler a = new CharmBlobAssembler();
        // mime 非 video/image、size 超 8MB、size 非正 → begin 拒绝
        assertFalse(a.begin(1L, CharmBlobAssembler.parseBlobBegin(
                beginJson("t3", "空闲中", "text/plain", 10)), 0L));
        assertFalse(a.begin(1L, CharmBlobAssembler.parseBlobBegin(
                beginJson("t3", "空闲中", "video/mp4", CharmBlobAssembler.MAX_BLOB_BYTES + 1)), 0L));
        assertFalse(a.begin(1L, CharmBlobAssembler.parseBlobBegin(
                beginJson("t3", "空闲中", "video/mp4", 0)), 0L));
        // 累计字节超过声明 size → 丢弃
        assertTrue(a.begin(1L, CharmBlobAssembler.parseBlobBegin(
                beginJson("t3", "空闲中", "video/mp4", 3)), 0L));
        assertFalse(a.chunk(CharmBlobAssembler.parseBlobChunk(chunkJson("t3", 0, bytes("abcd")))));
        assertEquals(0, a.activeSessions());
        assertNull(a.end(CharmBlobAssembler.parseBlobEnd(endJson("t3"))));
    }

    @Test
    public void assemble_incompleteTotalFailsAtEnd() {
        CharmBlobAssembler a = new CharmBlobAssembler();
        assertTrue(a.begin(1L, CharmBlobAssembler.parseBlobBegin(
                beginJson("t4", "空闲中", "video/mp4", 10)), 0L));
        assertTrue(a.chunk(CharmBlobAssembler.parseBlobChunk(chunkJson("t4", 0, bytes("abc")))));
        // 只到 3/10 字节就 end → 校验不过，丢弃
        assertNull(a.end(CharmBlobAssembler.parseBlobEnd(endJson("t4"))));
        assertEquals(0, a.activeSessions());
    }

    @Test
    public void assemble_expiredSessionPurgedOnNextBegin() {
        CharmBlobAssembler a = new CharmBlobAssembler();
        assertTrue(a.begin(1L, CharmBlobAssembler.parseBlobBegin(
                beginJson("old", "空闲中", "video/mp4", 3)), 0L));
        // 31 秒后再 begin 新会话 → 旧会话被 purge
        assertTrue(a.begin(1L, CharmBlobAssembler.parseBlobBegin(
                beginJson("new", "空闲中", "video/mp4", 3)), 31_000L));
        assertEquals(1, a.activeSessions());
        assertNull(a.end(CharmBlobAssembler.parseBlobEnd(endJson("old"))));
    }

    // ---------- debug20：图片闸门 / reject 事件 / 扩展名映射 ----------

    @Test
    public void assemble_imageBlobAccepted() {
        CharmBlobAssembler a = new CharmBlobAssembler();
        assertTrue(a.begin(2L, CharmBlobAssembler.parseBlobBegin(
                beginJson("ti", "空闲中", "image/webp", 5)), 0L));
        assertTrue(a.chunk(CharmBlobAssembler.parseBlobChunk(chunkJson("ti", 0, bytes("GIF89")))));
        CharmBlobAssembler.Assembled done = a.end(CharmBlobAssembler.parseBlobEnd(endJson("ti")));
        assertNotNull(done);
        assertEquals("image/webp", done.mime);
        assertArrayEquals(bytes("GIF89"), done.data);
        assertEquals("空闲中.webp", CharmBlobAssembler.fileNameFor(done.status, done.mime));
    }

    @Test
    public void parseBlobReject_validAndInvalid() {
        CharmBlobAssembler.RejectInfo r = CharmBlobAssembler.parseBlobReject(
                "{\"__museCharm\":true,\"kind\":\"blobReject\",\"status\":\"空闲中\",\"reason\":\"type\"}");
        assertNotNull(r);
        assertEquals("空闲中", r.status);
        assertEquals("type", r.reason);
        // kind 不对、字段缺失、垃圾输入 → null
        assertNull(CharmBlobAssembler.parseBlobReject(endJson("b1x")));
        assertNull(CharmBlobAssembler.parseBlobReject(
                "{\"__museCharm\":true,\"kind\":\"blobReject\",\"status\":\"\",\"reason\":\"type\"}"));
        assertNull(CharmBlobAssembler.parseBlobReject(
                "{\"__museCharm\":true,\"kind\":\"blobReject\",\"status\":\"空闲中\"}"));
        assertNull(CharmBlobAssembler.parseBlobReject("not json"));
        assertNull(CharmBlobAssembler.parseBlobReject(null));
    }

    @Test
    public void extensionForMime_fullMapping() {
        assertEquals("mp4", CharmBlobAssembler.extensionForMime("video/mp4"));
        assertEquals("webm", CharmBlobAssembler.extensionForMime("video/webm"));
        assertEquals("gif", CharmBlobAssembler.extensionForMime("image/gif"));
        assertEquals("webp", CharmBlobAssembler.extensionForMime("image/webp"));
        assertEquals("png", CharmBlobAssembler.extensionForMime("image/png"));
        assertEquals("jpg", CharmBlobAssembler.extensionForMime("image/jpeg"));
        assertEquals("jpg", CharmBlobAssembler.extensionForMime("image/jpg"));
        assertEquals("mp4", CharmBlobAssembler.extensionForMime(""));
        assertEquals("mp4", CharmBlobAssembler.extensionForMime(null));
        assertEquals("空闲中.gif", CharmBlobAssembler.fileNameFor("空闲中", "image/gif"));
        assertEquals("空闲中.png", CharmBlobAssembler.fileNameFor("空闲中", "image/png"));
    }

    @Test
    public void isImagePath_byExtension() {
        assertTrue(CharmBlobAssembler.isImagePath("/data/charm/1/空闲中.webp"));
        assertTrue(CharmBlobAssembler.isImagePath("/data/charm/1/x.GIF"));
        assertTrue(CharmBlobAssembler.isImagePath("/data/charm/1/x.jpg"));
        assertTrue(CharmBlobAssembler.isImagePath("/data/charm/1/x.jpeg"));
        assertTrue(CharmBlobAssembler.isImagePath("/data/charm/1/x.png"));
        assertFalse(CharmBlobAssembler.isImagePath("/data/charm/1/努力工作中.mp4"));
        assertFalse(CharmBlobAssembler.isImagePath("/data/charm/1/x.webm"));
        assertFalse(CharmBlobAssembler.isImagePath(null));
        assertFalse(CharmBlobAssembler.isImagePath(""));
    }

    // ---------- 文件名 ----------

    @Test
    public void sanitizeStatusForFile_cases() {
        assertEquals("努力工作中", CharmBlobAssembler.sanitizeStatusForFile("努力工作中"));
        assertEquals("a_b_c_d", CharmBlobAssembler.sanitizeStatusForFile("a/b c:d"));
        assertEquals("status", CharmBlobAssembler.sanitizeStatusForFile(""));
        assertEquals("status", CharmBlobAssembler.sanitizeStatusForFile(null));
        assertEquals("空闲中.mp4", CharmBlobAssembler.fileNameFor("空闲中", "video/mp4"));
        assertEquals("工作中.webm", CharmBlobAssembler.fileNameFor("工作中", "video/webm"));
        assertEquals("工作中.mp4", CharmBlobAssembler.fileNameFor("工作中", ""));
    }
}
