package com.seekstars.muselauncher;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.net.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

public class MediaDownloadHelperTest {

    @Test
    public void imageDownload_routesToPicturesMuse() {
        MediaDownloadHelper.Destination d = MediaDownloadHelper.resolveDestination(
                "blob:https://muse.ai/12345",
                "attachment; filename=\"poster.png\"",
                "image/png",
                "Muse_test");
        assertEquals(MediaDownloadHelper.Category.IMAGE, d.category);
        assertEquals("Pictures/Muse", d.relativePath);
        assertEquals("image/png", d.mimeType);
        assertEquals("poster.png", d.fileName);
    }

    @Test
    public void videoDownload_routesToMoviesMuse() {
        MediaDownloadHelper.Destination d = MediaDownloadHelper.resolveDestination(
                "https://cdn.example.com/media/clip.mp4?token=abc",
                null,
                "application/octet-stream",
                "Muse_test");
        assertEquals(MediaDownloadHelper.Category.VIDEO, d.category);
        assertEquals("Movies/Muse", d.relativePath);
        assertEquals("video/mp4", d.mimeType);
        assertEquals("clip.mp4", d.fileName);
    }

    @Test
    public void documentAndSvg_routeToDownloadMuse() {
        MediaDownloadHelper.Destination pdf = MediaDownloadHelper.resolveDestination(
                "https://muse.ai/export",
                "attachment; filename*=UTF-8''%E6%8A%A5%E5%91%8A.pdf",
                "application/pdf",
                "Muse_test");
        assertEquals(MediaDownloadHelper.Category.DOWNLOAD, pdf.category);
        assertEquals("Download/Muse", pdf.relativePath);
        assertEquals("报告.pdf", pdf.fileName);

        MediaDownloadHelper.Destination svg = MediaDownloadHelper.resolveDestination(
                "blob:https://muse.ai/svg1",
                "attachment; filename=\"chart.svg\"",
                "image/svg+xml",
                "Muse_test");
        assertEquals(MediaDownloadHelper.Category.DOWNLOAD, svg.category);
        assertEquals("Download/Muse", svg.relativePath);
        assertEquals("chart.svg", svg.fileName);
    }

    @Test
    public void blobWithoutFilename_usesTimestampStemAndMimeExtension() {
        MediaDownloadHelper.Destination d = MediaDownloadHelper.resolveDestination(
                "blob:https://muse.ai/abcdef-1234",
                null,
                "video/mp4; codecs=avc1",
                "Muse_20261122_190000");
        assertEquals(MediaDownloadHelper.Category.VIDEO, d.category);
        assertEquals("Movies/Muse", d.relativePath);
        assertEquals("Muse_20261122_190000.mp4", d.fileName);
    }

    @Test
    public void sanitizeFilename_stripsTraversalAndFixesBinExtension() {
        MediaDownloadHelper.Destination d = MediaDownloadHelper.resolveDestination(
                "https://muse.ai/dl",
                "attachment; filename=\"../../evil/photo.bin\"",
                "image/jpeg",
                "Muse_test");
        assertEquals("photo.jpg", d.fileName);
        assertEquals(MediaDownloadHelper.Category.IMAGE, d.category);
    }

    @Test
    public void parseDataUrl_decodesBase64AndPlain() {
        byte[] raw = new byte[]{1, 2, 3, 4, 5};
        String b64 = Base64.getEncoder().encodeToString(raw);
        MediaDownloadHelper.DataUrlPayload p1 = MediaDownloadHelper.parseDataUrl("data:image/png;base64," + b64);
        assertNotNull(p1);
        assertEquals("image/png", p1.mimeType);
        assertArrayEquals(raw, p1.bytes);

        MediaDownloadHelper.DataUrlPayload p2 = MediaDownloadHelper.parseDataUrl("data:text/plain,hello%20world");
        assertNotNull(p2);
        assertEquals("text/plain", p2.mimeType);
        assertEquals("hello world", new String(p2.bytes, StandardCharsets.UTF_8));

        assertNull(MediaDownloadHelper.parseDataUrl("https://muse.ai/"));
    }

    @Test
    public void parseProxy_handlesHttpAndSocksWithAuth() {
        MediaDownloadHelper.ProxySpec http = MediaDownloadHelper.parseProxy("http://u1:p%401@1.2.3.4:3129");
        assertNotNull(http);
        assertEquals(Proxy.Type.HTTP, http.type);
        assertEquals("1.2.3.4", http.host);
        assertEquals(3129, http.port);
        assertEquals("u1", http.user);
        assertEquals("p@1", http.pass);

        MediaDownloadHelper.ProxySpec socks = MediaDownloadHelper.parseProxy("socks5://127.0.0.1:1080");
        assertNotNull(socks);
        assertEquals(Proxy.Type.SOCKS, socks.type);
        assertEquals("127.0.0.1", socks.host);
        assertEquals(1080, socks.port);
        assertNull(socks.user);

        MediaDownloadHelper.ProxySpec bare = MediaDownloadHelper.parseProxy("127.0.0.1:7890");
        assertNotNull(bare);
        assertEquals(Proxy.Type.HTTP, bare.type);
        assertEquals(7890, bare.port);

        assertNull(MediaDownloadHelper.parseProxy(""));
        assertNull(MediaDownloadHelper.parseProxy(null));
        assertTrue(MediaDownloadHelper.buildRevokeObjectUrlGuardScript().contains("revokeObjectURL"));
    }

    @Test
    public void formatTreeUriDisplay_andPrimaryRelativePath() {
        String dl = "content://com.android.externalstorage.documents/tree/primary%3ADownload%2FMyMuse";
        assertEquals("Download/MyMuse", MediaDownloadHelper.formatTreeUriDisplay(dl));
        assertEquals("Download/MyMuse", MediaDownloadHelper.extractPrimaryRelativePath(dl));

        String root = "content://com.android.externalstorage.documents/tree/primary%3A";
        assertEquals("内部存储根目录", MediaDownloadHelper.formatTreeUriDisplay(root));
        assertEquals("", MediaDownloadHelper.extractPrimaryRelativePath(root));

        String sd = "content://com.android.externalstorage.documents/tree/1234-ABCD%3AMuseFiles";
        assertEquals("外置存储/MuseFiles", MediaDownloadHelper.formatTreeUriDisplay(sd));
        assertNull(MediaDownloadHelper.extractPrimaryRelativePath(sd));

        assertEquals("", MediaDownloadHelper.formatTreeUriDisplay(""));
        assertEquals("", MediaDownloadHelper.formatTreeUriDisplay(null));
    }

    @Test
    public void signedUrl_responseContentDisposition_suppliesRealName() {
        // 对象存储签名链接：路径段是无名对象 ID，真实文件名在查询参数的 CD 里
        MediaDownloadHelper.Destination d = MediaDownloadHelper.resolveDestination(
                "https://bucket.s3.amazonaws.com/9f8e7d6c5b4a"
                        + "?response-content-disposition=attachment%3B%20filename%3D%22%E6%8A%A5%E5%91%8A.pdf%22"
                        + "&response-content-type=application%2Fpdf&X-Amz-Signature=deadbeef",
                null,
                "application/octet-stream",
                "Muse_test");
        assertEquals("报告.pdf", d.fileName);
        assertEquals("application/pdf", d.mimeType);
        assertEquals(MediaDownloadHelper.Category.DOWNLOAD, d.category);
        assertEquals("Download/Muse", d.relativePath);
    }

    @Test
    public void headerContentDisposition_stillBeatsQueryParams() {
        MediaDownloadHelper.Destination d = MediaDownloadHelper.resolveDestination(
                "https://bucket.s3.amazonaws.com/abc"
                        + "?response-content-disposition=attachment%3B%20filename%3D%22query.pdf%22",
                "attachment; filename*=UTF-8''%E6%8A%A5%E5%91%8A.pdf",
                "application/pdf",
                "Muse_test");
        assertEquals("报告.pdf", d.fileName);
    }

    @Test
    public void queryFilenameParams_supplyName() {
        MediaDownloadHelper.Destination txt = MediaDownloadHelper.resolveDestination(
                "https://dl.example.com/get?id=123&filename=notes.txt",
                null, "application/octet-stream", "Muse_test");
        assertEquals("notes.txt", txt.fileName);
        assertEquals("text/plain", txt.mimeType);

        MediaDownloadHelper.Destination xlsx = MediaDownloadHelper.resolveDestination(
                "https://dl.example.com/get?download=%E6%95%B0%E6%8D%AE.xlsx",
                null, null, "Muse_test");
        assertEquals("数据.xlsx", xlsx.fileName);
        assertEquals("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                xlsx.mimeType);
    }

    @Test
    public void expandedMimeTable_suppliesExtensions() {
        // 无名来源 + 已知 MIME：靠扩表补后缀，不再丢后缀
        assertEquals("Muse_test.doc", nameForMime("application/msword"));
        assertEquals("Muse_test.xls", nameForMime("application/vnd.ms-excel"));
        assertEquals("Muse_test.ppt", nameForMime("application/vnd.ms-powerpoint"));
        assertEquals("Muse_test.apk", nameForMime("application/vnd.android.package-archive"));
        assertEquals("Muse_test.epub", nameForMime("application/epub+zip"));
        assertEquals("Muse_test.7z", nameForMime("application/x-7z-compressed"));
        assertEquals("Muse_test.rar", nameForMime("application/vnd.rar"));
        assertEquals("Muse_test.gz", nameForMime("application/gzip"));
        assertEquals("Muse_test.iso", nameForMime("application/x-iso9660-image"));

        // 反向：路径后缀推 MIME
        MediaDownloadHelper.Destination epub = MediaDownloadHelper.resolveDestination(
                "https://cdn.example.com/books/novel.epub", null,
                "application/octet-stream", "Muse_test");
        assertEquals("application/epub+zip", epub.mimeType);
        assertEquals("novel.epub", epub.fileName);

        MediaDownloadHelper.Destination apk = MediaDownloadHelper.resolveDestination(
                "https://cdn.example.com/app/release.apk", null,
                "application/octet-stream", "Muse_test");
        assertEquals("application/vnd.android.package-archive", apk.mimeType);
        assertEquals("release.apk", apk.fileName);
    }

    private static String nameForMime(String mime) {
        return MediaDownloadHelper.resolveDestination(
                "blob:https://muse.ai/no-name", null, mime, "Muse_test").fileName;
    }

    @Test
    public void noSignalsAtAll_fallsBackToBin() {
        MediaDownloadHelper.Destination d = MediaDownloadHelper.resolveDestination(
                "https://example.com/download?id=42",
                null, "application/octet-stream", "Muse_test");
        assertEquals("Muse_test.bin", d.fileName);
        assertEquals("application/octet-stream", d.mimeType);

        MediaDownloadHelper.Destination unknown = MediaDownloadHelper.resolveDestination(
                "blob:https://muse.ai/xyz",
                null, "application/x-something-custom", "Muse_test");
        assertEquals("Muse_test.bin", unknown.fileName);
    }

    @Test
    public void existingNamingBehavior_preserved() {
        // 已有未知后缀的名字原样保留，不追加 .bin
        MediaDownloadHelper.Destination weird = MediaDownloadHelper.resolveDestination(
                "https://cdn.example.com/files/data.weirdext",
                null, "application/octet-stream", "Muse_test");
        assertEquals("data.weirdext", weird.fileName);

        // data: URL 仍按自身 MIME 命名
        MediaDownloadHelper.Destination data = MediaDownloadHelper.resolveDestination(
                "data:image/png;base64,iVBORw0KGgo=",
                null, null, "Muse_test");
        assertEquals("Muse_test.png", data.fileName);
        assertEquals("image/png", data.mimeType);
        assertEquals(MediaDownloadHelper.Category.IMAGE, data.category);
    }

    /** 捕获诊断钩子定案事件的假监听（用完必须卸下，避免污染其他用例） */
    private static final class CapturingDiagListener implements MediaDownloadHelper.DiagListener {
        int resolvedCount;
        String fileName;
        String mimeType;
        String nameSource;
        String rawName;

        @Override
        public void onDestinationResolved(String fileName, String mimeType,
                                          String nameSource, String rawName) {
            resolvedCount++;
            this.fileName = fileName;
            this.mimeType = mimeType;
            this.nameSource = nameSource;
            this.rawName = rawName;
        }

        @Override
        public void onSaved(String requestedName, String actualName, boolean viaSaf) {
        }
    }

    @Test
    public void diagHook_reportsCdSource() {
        CapturingDiagListener cap = new CapturingDiagListener();
        MediaDownloadHelper.setDiagListener(cap);
        try {
            MediaDownloadHelper.resolveDestination(
                    "blob:https://muse.ai/12345",
                    "attachment; filename=\"poster.png\"",
                    "image/png",
                    "Muse_test");
        } finally {
            MediaDownloadHelper.setDiagListener(null);
        }
        assertEquals(1, cap.resolvedCount);
        assertEquals("CD", cap.nameSource);
        assertEquals("poster.png", cap.rawName);
        assertEquals("poster.png", cap.fileName);
        assertEquals("image/png", cap.mimeType);
    }

    @Test
    public void diagHook_reportsRcdParamSource() {
        CapturingDiagListener cap = new CapturingDiagListener();
        MediaDownloadHelper.setDiagListener(cap);
        try {
            MediaDownloadHelper.resolveDestination(
                    "https://bucket.s3.amazonaws.com/9f8e7d6c5b4a"
                            + "?response-content-disposition=attachment%3B%20filename%3D%22%E6%8A%A5%E5%91%8A.pdf%22"
                            + "&response-content-type=application%2Fpdf&X-Amz-Signature=deadbeef",
                    null,
                    "application/octet-stream",
                    "Muse_test");
        } finally {
            MediaDownloadHelper.setDiagListener(null);
        }
        assertEquals(1, cap.resolvedCount);
        assertEquals("RCD参数", cap.nameSource);
        assertEquals("报告.pdf", cap.rawName);
        assertEquals("报告.pdf", cap.fileName);
    }

    @Test
    public void diagHook_reportsFilenameParamAndUrlPathSources() {
        CapturingDiagListener cap = new CapturingDiagListener();
        MediaDownloadHelper.setDiagListener(cap);
        try {
            MediaDownloadHelper.resolveDestination(
                    "https://dl.example.com/get?id=123&filename=notes.txt",
                    null, "application/octet-stream", "Muse_test");
            assertEquals("filename参数", cap.nameSource);
            assertEquals("notes.txt", cap.rawName);

            MediaDownloadHelper.resolveDestination(
                    "https://cdn.example.com/media/clip.mp4?token=abc",
                    null, "application/octet-stream", "Muse_test");
            assertEquals("URL路径", cap.nameSource);
            assertEquals("clip.mp4", cap.rawName);
            assertEquals(2, cap.resolvedCount);
        } finally {
            MediaDownloadHelper.setDiagListener(null);
        }
    }

    @Test
    public void diagHook_reportsTimestampFallbackSource() {
        CapturingDiagListener cap = new CapturingDiagListener();
        MediaDownloadHelper.setDiagListener(cap);
        try {
            MediaDownloadHelper.resolveDestination(
                    "blob:https://muse.ai/abcdef-1234",
                    null,
                    "video/mp4",
                    "Muse_test");
        } finally {
            MediaDownloadHelper.setDiagListener(null);
        }
        assertEquals(1, cap.resolvedCount);
        assertEquals("时间戳兜底", cap.nameSource);
        assertEquals("", cap.rawName);
        assertEquals("Muse_test.mp4", cap.fileName);
    }

    @Test
    public void suggestedName_beatsContentDisposition() {
        // 页面 download 属性与 CD 同权威且更贴近用户看到的名字：排在 CD 之前
        MediaDownloadHelper.Destination d = MediaDownloadHelper.resolveDestination(
                "blob:https://muse.ai/8fd5cf79-f930-4606-94b5-7c2560b2d2fb",
                "attachment; filename=\"other.zip\"",
                "application/octet-stream",
                "Muse_test",
                "page-name.apk");
        assertEquals("page-name.apk", d.fileName);
        assertEquals("application/vnd.android.package-archive", d.mimeType);
    }

    @Test
    public void suggestedNameExtension_determinesMimeOverOctetStream() {
        // blob 实景：CD 为空、mime 只有 octet-stream，靠页面指定名的后缀定 MIME
        MediaDownloadHelper.Destination d = MediaDownloadHelper.resolveDestination(
                "blob:https://muse.ai/8fd5cf79-f930-4606-94b5-7c2560b2d2fb",
                null,
                "application/octet-stream",
                "Muse_test",
                "muse-launcher-diag4.apk");
        assertEquals("muse-launcher-diag4.apk", d.fileName);
        assertEquals("application/vnd.android.package-archive", d.mimeType);
        assertEquals(MediaDownloadHelper.Category.DOWNLOAD, d.category);
        assertEquals("Download/Muse", d.relativePath);
    }

    @Test
    public void noSuggestedName_keepsLegacyBehavior() {
        // null 与空串都等价于没这个信号：旧兜底链逐字不变
        MediaDownloadHelper.Destination withNull = MediaDownloadHelper.resolveDestination(
                "blob:https://muse.ai/abcdef-1234",
                null, "application/octet-stream", "Muse_test", null);
        assertEquals("Muse_test.bin", withNull.fileName);
        assertEquals("application/octet-stream", withNull.mimeType);

        MediaDownloadHelper.Destination withEmpty = MediaDownloadHelper.resolveDestination(
                "blob:https://muse.ai/abcdef-1234",
                null, "application/octet-stream", "Muse_test", "");
        assertEquals("Muse_test.bin", withEmpty.fileName);

        // 有 CD 时空 suggestedName 不干扰 CD 命中
        MediaDownloadHelper.Destination withCd = MediaDownloadHelper.resolveDestination(
                "blob:https://muse.ai/12345",
                "attachment; filename=\"poster.png\"",
                "image/png", "Muse_test", "");
        assertEquals("poster.png", withCd.fileName);
    }

    @Test
    public void diagHook_reportsSuggestedSource() {
        CapturingDiagListener cap = new CapturingDiagListener();
        MediaDownloadHelper.setDiagListener(cap);
        try {
            MediaDownloadHelper.resolveDestination(
                    "blob:https://muse.ai/8fd5cf79-f930-4606-94b5-7c2560b2d2fb",
                    null,
                    "application/octet-stream",
                    "Muse_test",
                    "muse-launcher-diag4.apk");
        } finally {
            MediaDownloadHelper.setDiagListener(null);
        }
        assertEquals(1, cap.resolvedCount);
        assertEquals("页面指定", cap.nameSource);
        assertEquals("muse-launcher-diag4.apk", cap.rawName);
        assertEquals("muse-launcher-diag4.apk", cap.fileName);
    }

    @Test
    public void blobNameCapture_scriptWiring() {
        String cap = MediaDownloadHelper.buildBlobNameCaptureScript();
        assertTrue(cap.contains("__museBlobNameCap"));
        assertTrue(cap.contains("__museBlobNames"));
        assertTrue(cap.contains("noteSuggestedName"));
        assertTrue(cap.contains("HTMLAnchorElement"));
        // fetch 脚本在 onBegin 时从页面映射里带上指定名
        String fetch = MediaDownloadHelper.buildWebFetchDownloadScript(
                "tok1", "blob:https://muse.ai/1");
        assertTrue(fetch.contains("__museBlobNames"));
    }

    @Test
    public void formatBytes_andProgressPercent() {
        assertEquals("0 B", MediaDownloadHelper.formatBytes(-5));
        assertEquals("512 B", MediaDownloadHelper.formatBytes(512));
        assertEquals("240 KB", MediaDownloadHelper.formatBytes(240L * 1024L));
        assertEquals("12.5 MB", MediaDownloadHelper.formatBytes((long) (12.5 * 1024 * 1024)));
        assertEquals("1.50 GB", MediaDownloadHelper.formatBytes((long) (1.5 * 1024 * 1024 * 1024)));

        assertEquals(-1, MediaDownloadHelper.computeProgressPercent(100, 0));
        assertEquals(0, MediaDownloadHelper.computeProgressPercent(0, 1000));
        assertEquals(50, MediaDownloadHelper.computeProgressPercent(500, 1000));
        assertEquals(100, MediaDownloadHelper.computeProgressPercent(1200, 1000));

        String script = MediaDownloadHelper.buildWebFetchDownloadScript("tok1", "blob:https://muse.ai/1");
        assertTrue(script.contains("isCancelled"));
        assertTrue(script.contains("getReader"));
    }
}
