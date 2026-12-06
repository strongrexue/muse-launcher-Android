package com.seekstars.muselauncher;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 本地回环代理桥测试：纯协议函数（代理解析/CONNECT 构造/socks5 字节/错误映射/分帧）
 * + 本回环假上游的端到端（CONNECT 隧道、407→502、普通 HTTP 转发、socks5 握手）。
 * 只用 127.0.0.1 临时端口，不发真实外网请求。
 */
public class LocalProxyBridgeTest {

    // ---------- parseUpstream ----------

    @Test
    public void parseUpstream_httpWithAuth() {
        LocalProxyBridge.Upstream up = LocalProxyBridge.parseUpstream(
                "http://muse01:secret@129.146.44.145:57881");
        assertNotNull(up);
        assertEquals(LocalProxyBridge.Kind.HTTP, up.kind);
        assertEquals("129.146.44.145", up.host);
        assertEquals(57881, up.port);
        assertEquals("muse01", up.user);
        assertEquals("secret", up.pass);
        assertTrue(up.hasCredentials());
    }

    @Test
    public void parseUpstream_httpsAndSocksDefaults() {
        LocalProxyBridge.Upstream https = LocalProxyBridge.parseUpstream("https://u:p@proxy.example");
        assertEquals(LocalProxyBridge.Kind.HTTPS, https.kind);
        assertEquals(443, https.port);

        LocalProxyBridge.Upstream socks = LocalProxyBridge.parseUpstream("socks5://10.0.0.1");
        assertEquals(LocalProxyBridge.Kind.SOCKS5, socks.kind);
        assertEquals(1080, socks.port);
        assertFalse(socks.hasCredentials());

        // 无 scheme 按 http 补全（与 ProxyChecker/ProxyHelper 同口径）
        LocalProxyBridge.Upstream bare = LocalProxyBridge.parseUpstream("1.2.3.4:7890");
        assertEquals(LocalProxyBridge.Kind.HTTP, bare.kind);
        assertEquals(7890, bare.port);
    }

    @Test
    public void parseUpstream_percentEncodedAndUserOnly() {
        LocalProxyBridge.Upstream up = LocalProxyBridge.parseUpstream(
                "http://user%40mail:p%3Ass@1.2.3.4:8080");
        assertEquals("user@mail", up.user);
        assertEquals("p:ss", up.pass);
        assertEquals("1.2.3.4", up.host);

        LocalProxyBridge.Upstream userOnly = LocalProxyBridge.parseUpstream("socks5://bob@1.2.3.4:1080");
        assertEquals("bob", userOnly.user);
        assertEquals("", userOnly.pass);
        assertTrue(userOnly.hasCredentials());
    }

    @Test
    public void parseUpstream_unsupportedAndEmpty() {
        assertNull(LocalProxyBridge.parseUpstream(null));
        assertNull(LocalProxyBridge.parseUpstream(""));
        assertNull(LocalProxyBridge.parseUpstream("   "));
        // socks4 桥不支持 → null，调用方回退直连
        assertNull(LocalProxyBridge.parseUpstream("socks4://u:p@1.2.3.4:1080"));
    }

    @Test
    public void upstreamEquality_includesCredentials() {
        LocalProxyBridge.Upstream a = LocalProxyBridge.parseUpstream("http://u:p1@1.2.3.4:80");
        LocalProxyBridge.Upstream b = LocalProxyBridge.parseUpstream("http://u:p1@1.2.3.4:80");
        LocalProxyBridge.Upstream c = LocalProxyBridge.parseUpstream("http://u:p2@1.2.3.4:80");
        assertEquals(a, b);
        assertEquals(a.hashCode(), b.hashCode());
        assertFalse(a.equals(c));
    }

    // ---------- 协议构造 ----------

    @Test
    public void basicAuthorization_knownVector() {
        assertEquals("Basic dXNlcjpwYXNz",
                LocalProxyBridge.basicAuthorization("user", "pass"));
    }

    @Test
    public void buildConnectRequest_withAndWithoutAuth() {
        LocalProxyBridge.Upstream withAuth = LocalProxyBridge.parseUpstream(
                "http://user:pass@1.2.3.4:8080");
        String req = new String(LocalProxyBridge.buildConnectRequest("muse.ai:443", withAuth),
                StandardCharsets.ISO_8859_1);
        assertTrue(req.startsWith("CONNECT muse.ai:443 HTTP/1.1\r\n"));
        assertTrue(req.contains("Host: muse.ai:443\r\n"));
        assertTrue(req.contains("Proxy-Authorization: Basic dXNlcjpwYXNz\r\n"));
        assertTrue(req.endsWith("\r\n\r\n"));

        LocalProxyBridge.Upstream noAuth = LocalProxyBridge.parseUpstream("http://1.2.3.4:8080");
        String plain = new String(LocalProxyBridge.buildConnectRequest("muse.ai:443", noAuth),
                StandardCharsets.ISO_8859_1);
        assertFalse(plain.contains("Proxy-Authorization"));
    }

    @Test
    public void socksBytes_greetingAuthConnect() {
        LocalProxyBridge.Upstream creds = LocalProxyBridge.parseUpstream("socks5://u:p@1.2.3.4:1080");
        assertArrayEquals(new byte[]{5, 2, 0, 2}, LocalProxyBridge.socksGreeting(creds));
        LocalProxyBridge.Upstream anon = LocalProxyBridge.parseUpstream("socks5://1.2.3.4:1080");
        assertArrayEquals(new byte[]{5, 1, 0}, LocalProxyBridge.socksGreeting(anon));

        assertArrayEquals(new byte[]{1, 1, 'u', 1, 'p'},
                LocalProxyBridge.socksUserPassAuth("u", "p"));

        // IPv4 字面量 → ATYP 1
        assertArrayEquals(new byte[]{5, 1, 0, 1, 1, 2, 3, 4, 0x01, (byte) 0xBB},
                LocalProxyBridge.socksConnectRequest("1.2.3.4", 443));
        // 域名 → ATYP 3
        byte[] domain = LocalProxyBridge.socksConnectRequest("muse.ai", 443);
        assertEquals(3, domain[3]);
        assertEquals(7, domain[4]);
        assertEquals(0x01, domain[domain.length - 2] & 0xFF);
        assertEquals(0xBB, domain[domain.length - 1] & 0xFF);
        // IPv6 字面量 → ATYP 4 + 16 字节
        byte[] v6 = LocalProxyBridge.socksConnectRequest("::1", 80);
        assertEquals(4, v6[3]);
        assertEquals(4 + 16 + 2, v6.length);
        assertEquals(1, v6[4 + 15]);
    }

    @Test
    public void upstreamErrors_alwaysMapTo502() {
        assertEquals(502, LocalProxyBridge.clientErrorForUpstreamStatus(407));
        assertEquals(502, LocalProxyBridge.clientErrorForUpstreamStatus(403));
        assertEquals(502, LocalProxyBridge.clientErrorForUpstreamStatus(500));
        assertEquals(502, LocalProxyBridge.clientErrorForUpstreamStatus(-1));
        String resp = new String(LocalProxyBridge.buildErrorResponse(502, "Bad Gateway"),
                StandardCharsets.ISO_8859_1);
        assertTrue(resp.startsWith("HTTP/1.1 502 Bad Gateway\r\n"));
        assertTrue(resp.contains("Content-Length: 0\r\n"));
    }

    @Test
    public void splitAuthority_variants() {
        assertArrayEquals(new String[]{"example.com", "443"},
                LocalProxyBridge.splitAuthority("example.com:443"));
        assertArrayEquals(new String[]{"::1", "8080"},
                LocalProxyBridge.splitAuthority("[::1]:8080"));
        assertArrayEquals(new String[]{"example.com", null},
                LocalProxyBridge.splitAuthority("example.com"));
        assertNull(LocalProxyBridge.splitAuthority(""));
        assertNull(LocalProxyBridge.splitAuthority(null));
    }

    // ---------- 头解析与分帧 ----------

    @Test
    public void headParsing_statusAndHeaders() {
        LocalProxyBridge.Head head = LocalProxyBridge.parseHead(
                ("HTTP/1.1 200 OK\r\nContent-Length: 5\r\nX-Test: a\r\n\r\n")
                        .getBytes(StandardCharsets.ISO_8859_1));
        assertEquals(200, LocalProxyBridge.statusCodeOf(head.startLine));
        assertEquals("5", head.header("content-length"));
        assertEquals("a", head.header("X-TEST"));
        assertNull(head.header("Missing"));
        assertEquals(-1, LocalProxyBridge.statusCodeOf("garbage"));
    }

    @Test
    public void framing_rules() {
        LocalProxyBridge.Head cl = LocalProxyBridge.parseHead(
                "HTTP/1.1 200 OK\r\nContent-Length: 12\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1));
        assertEquals(LocalProxyBridge.Framing.LENGTH,
                LocalProxyBridge.responseBody("GET", 200, cl).framing);
        assertEquals(12, LocalProxyBridge.responseBody("GET", 200, cl).length);
        assertEquals(LocalProxyBridge.Framing.NONE,
                LocalProxyBridge.responseBody("HEAD", 200, cl).framing);
        assertEquals(LocalProxyBridge.Framing.NONE,
                LocalProxyBridge.responseBody("GET", 204, cl).framing);
        assertEquals(LocalProxyBridge.Framing.NONE,
                LocalProxyBridge.responseBody("GET", 304, cl).framing);

        LocalProxyBridge.Head chunked = LocalProxyBridge.parseHead(
                "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n"
                        .getBytes(StandardCharsets.ISO_8859_1));
        assertEquals(LocalProxyBridge.Framing.CHUNKED,
                LocalProxyBridge.responseBody("GET", 200, chunked).framing);

        LocalProxyBridge.Head bare = LocalProxyBridge.parseHead(
                "HTTP/1.1 200 OK\r\nServer: x\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1));
        assertEquals(LocalProxyBridge.Framing.CLOSE,
                LocalProxyBridge.responseBody("GET", 200, bare).framing);

        LocalProxyBridge.Head req = LocalProxyBridge.parseHead(
                "POST /x HTTP/1.1\r\nContent-Length: 4\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1));
        assertEquals(LocalProxyBridge.Framing.LENGTH, LocalProxyBridge.requestBody(req).framing);
        LocalProxyBridge.Head get = LocalProxyBridge.parseHead(
                "GET /x HTTP/1.1\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1));
        assertEquals(LocalProxyBridge.Framing.NONE, LocalProxyBridge.requestBody(get).framing);
    }

    @Test
    public void readHeadBytes_leavesRemainderInStream() throws Exception {
        byte[] wire = "GET / HTTP/1.1\r\n\r\nBODY".getBytes(StandardCharsets.ISO_8859_1);
        BufferedInputStream in = new BufferedInputStream(new ByteArrayInputStream(wire));
        byte[] head = LocalProxyBridge.readHeadBytes(in);
        assertNotNull(head);
        assertEquals("GET / HTTP/1.1\r\n\r\n", new String(head, StandardCharsets.ISO_8859_1));
        byte[] rest = new byte[4];
        assertEquals(4, in.read(rest));
        assertEquals("BODY", new String(rest, StandardCharsets.ISO_8859_1));
        // 干净 EOF → null
        assertNull(LocalProxyBridge.readHeadBytes(
                new BufferedInputStream(new ByteArrayInputStream(new byte[0]))));
    }

    @Test
    public void copyBody_chunkedVerbatim() throws Exception {
        byte[] chunked = ("5\r\nhello\r\n0\r\nX-Trailer: 1\r\n\r\n")
                .getBytes(StandardCharsets.ISO_8859_1);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        LocalProxyBridge.copyBody(new ByteArrayInputStream(chunked), out,
                new LocalProxyBridge.BodySpec(LocalProxyBridge.Framing.CHUNKED, -1));
        assertArrayEquals(chunked, out.toByteArray());
    }

    // ---------- 端到端（本回环假上游） ----------

    private static Boolean loopbackUsable;

    /**
     * 探测本机回环 TCP 是否真的可用：某些沙箱环境会拦截一切原始 TCP 连接
     * （连 127.0.0.1 都被劫持回一段拒绝文本），那种环境里端到端用例无从跑起，
     * 用 Assume 跳过而不是误报失败；正常机器/CI 上会真实执行。
     */
    private static boolean loopbackUsable() {
        if (loopbackUsable != null) return loopbackUsable;
        boolean ok = false;
        try (ServerSocket ss = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))) {
            Thread t = new Thread(() -> {
                try (Socket s = ss.accept()) {
                    InputStream in = s.getInputStream();
                    OutputStream out = s.getOutputStream();
                    byte[] buf = new byte[16];
                    int n = in.read(buf);
                    if (n > 0) {
                        out.write(buf, 0, n);
                        out.flush();
                    }
                } catch (Exception ignored) {
                }
            });
            t.setDaemon(true);
            t.start();
            try (Socket c = new Socket("127.0.0.1", ss.getLocalPort())) {
                c.setSoTimeout(3000);
                c.getOutputStream().write("probe".getBytes(StandardCharsets.UTF_8));
                c.getOutputStream().flush();
                InputStream in = c.getInputStream();
                byte[] buf = new byte[5];
                int off = 0;
                while (off < 5) {
                    int r = in.read(buf, off, 5 - off);
                    if (r == -1) break;
                    off += r;
                }
                ok = off == 5 && "probe".equals(new String(buf, StandardCharsets.UTF_8));
            }
        } catch (Exception e) {
            ok = false;
        }
        loopbackUsable = ok;
        return ok;
    }

    private static void requireLoopback() {
        org.junit.Assume.assumeTrue(
                "loopback TCP unavailable in this environment", loopbackUsable());
    }

    private static String readHeadText(InputStream in) throws Exception {
        byte[] head = LocalProxyBridge.readHeadBytes(in);
        assertNotNull(head);
        return new String(head, StandardCharsets.ISO_8859_1);
    }

    private static byte[] readN(InputStream in, int n) throws Exception {
        byte[] out = new byte[n];
        int off = 0;
        while (off < n) {
            int r = in.read(out, off, n - off);
            if (r == -1) fail("eof");
            off += r;
        }
        return out;
    }

    @Test
    public void connect_viaHttpUpstreamWithAuth_tunnelsBytes() throws Exception {
        requireLoopback();
        AtomicReference<String> seenConnect = new AtomicReference<>();
        ServerSocket fakeProxy = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        Thread server = new Thread(() -> {
            try (Socket s = fakeProxy.accept()) {
                s.setSoTimeout(8000);
                BufferedInputStream in = new BufferedInputStream(s.getInputStream());
                seenConnect.set(readHeadText(in));
                OutputStream out = s.getOutputStream();
                out.write("HTTP/1.1 200 Connection Established\r\n\r\n"
                        .getBytes(StandardCharsets.ISO_8859_1));
                out.flush();
                // 隧道内回声
                byte[] buf = new byte[64];
                int n;
                while ((n = in.read(buf)) != -1) {
                    out.write(buf, 0, n);
                    out.flush();
                }
            } catch (Exception ignored) {
            }
        });
        server.setDaemon(true);
        server.start();

        LocalProxyBridge bridge = new LocalProxyBridge(LocalProxyBridge.parseUpstream(
                "http://user:pass@127.0.0.1:" + fakeProxy.getLocalPort()));
        assertTrue(bridge.start());
        try (Socket client = new Socket("127.0.0.1", bridge.port())) {
            client.setSoTimeout(8000);
            BufferedInputStream cin = new BufferedInputStream(client.getInputStream());
            OutputStream cout = client.getOutputStream();
            cout.write("CONNECT example.com:443 HTTP/1.1\r\nHost: example.com:443\r\n\r\n"
                    .getBytes(StandardCharsets.ISO_8859_1));
            cout.flush();
            String resp = readHeadText(cin);
            assertTrue(resp.startsWith("HTTP/1.1 200"));
            cout.write("ping-through".getBytes(StandardCharsets.UTF_8));
            cout.flush();
            assertEquals("ping-through",
                    new String(readN(cin, 12), StandardCharsets.UTF_8));
        } finally {
            bridge.stop();
            fakeProxy.close();
        }
        String expectedAuth = "Basic " + Base64.getEncoder()
                .encodeToString("user:pass".getBytes(StandardCharsets.UTF_8));
        assertNotNull(seenConnect.get());
        assertTrue(seenConnect.get().startsWith("CONNECT example.com:443 HTTP/1.1"));
        assertTrue(seenConnect.get().contains("Proxy-Authorization: " + expectedAuth));
    }

    @Test
    public void connect_upstream407_becomes502WithoutChallenge() throws Exception {
        requireLoopback();
        ServerSocket fakeProxy = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        Thread server = new Thread(() -> {
            try (Socket s = fakeProxy.accept()) {
                s.setSoTimeout(8000);
                BufferedInputStream in = new BufferedInputStream(s.getInputStream());
                readHeadText(in);
                OutputStream out = s.getOutputStream();
                out.write(("HTTP/1.1 407 Proxy Authentication Required\r\n"
                        + "Proxy-Authenticate: Basic realm=\"upstream\"\r\n"
                        + "Content-Length: 0\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
                out.flush();
            } catch (Exception ignored) {
            }
        });
        server.setDaemon(true);
        server.start();

        LocalProxyBridge bridge = new LocalProxyBridge(LocalProxyBridge.parseUpstream(
                "http://user:wrong@127.0.0.1:" + fakeProxy.getLocalPort()));
        assertTrue(bridge.start());
        try (Socket client = new Socket("127.0.0.1", bridge.port())) {
            client.setSoTimeout(8000);
            BufferedInputStream cin = new BufferedInputStream(client.getInputStream());
            OutputStream cout = client.getOutputStream();
            cout.write("CONNECT example.com:443 HTTP/1.1\r\nHost: example.com:443\r\n\r\n"
                    .getBytes(StandardCharsets.ISO_8859_1));
            cout.flush();
            String resp = readHeadText(cin);
            assertTrue(resp.startsWith("HTTP/1.1 502"));
            assertFalse(resp.contains("407"));
            assertFalse(resp.contains("Proxy-Authenticate"));
            assertFalse(resp.contains("upstream"));
        } finally {
            bridge.stop();
            fakeProxy.close();
        }
    }

    @Test
    public void plainHttp_viaHttpUpstream_keepsAbsoluteUriAndInjectsAuth() throws Exception {
        requireLoopback();
        AtomicReference<String> seenRequest = new AtomicReference<>();
        ServerSocket fakeProxy = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        Thread server = new Thread(() -> {
            try (Socket s = fakeProxy.accept()) {
                s.setSoTimeout(8000);
                BufferedInputStream in = new BufferedInputStream(s.getInputStream());
                seenRequest.set(readHeadText(in));
                OutputStream out = s.getOutputStream();
                out.write("HTTP/1.1 200 OK\r\nContent-Length: 5\r\n\r\nhello"
                        .getBytes(StandardCharsets.ISO_8859_1));
                out.flush();
            } catch (Exception ignored) {
            }
        });
        server.setDaemon(true);
        server.start();

        LocalProxyBridge bridge = new LocalProxyBridge(LocalProxyBridge.parseUpstream(
                "http://user:pass@127.0.0.1:" + fakeProxy.getLocalPort()));
        assertTrue(bridge.start());
        try (Socket client = new Socket("127.0.0.1", bridge.port())) {
            client.setSoTimeout(8000);
            BufferedInputStream cin = new BufferedInputStream(client.getInputStream());
            OutputStream cout = client.getOutputStream();
            cout.write(("GET http://example.com/path?q=1 HTTP/1.1\r\n"
                    + "Host: example.com\r\nConnection: close\r\n\r\n")
                    .getBytes(StandardCharsets.ISO_8859_1));
            cout.flush();
            String resp = readHeadText(cin);
            assertTrue(resp.startsWith("HTTP/1.1 200"));
            assertEquals("hello", new String(readN(cin, 5), StandardCharsets.ISO_8859_1));
        } finally {
            bridge.stop();
            fakeProxy.close();
        }
        assertNotNull(seenRequest.get());
        assertTrue(seenRequest.get().startsWith("GET http://example.com/path?q=1 HTTP/1.1"));
        assertTrue(seenRequest.get().contains("Proxy-Authorization: Basic dXNlcjpwYXNz"));
    }

    @Test
    public void connect_viaSocks5WithAuth_handshakesAndTunnels() throws Exception {
        requireLoopback();
        AtomicReference<byte[]> seenAuth = new AtomicReference<>();
        ServerSocket fakeSocks = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        Thread server = new Thread(() -> {
            try (Socket s = fakeSocks.accept()) {
                s.setSoTimeout(8000);
                InputStream in = s.getInputStream();
                OutputStream out = s.getOutputStream();
                byte[] greeting = readN(in, 4); // {5,2,0,2}
                assertArrayEquals(new byte[]{5, 2, 0, 2}, greeting);
                out.write(new byte[]{5, 2});
                out.flush();
                int ulen = readN(in, 2)[1] & 0xFF; // {1, ulen}
                byte[] user = readN(in, ulen);
                int plen = readN(in, 1)[0] & 0xFF;
                byte[] pass = readN(in, plen);
                seenAuth.set((new String(user, StandardCharsets.UTF_8) + ":"
                        + new String(pass, StandardCharsets.UTF_8)).getBytes(StandardCharsets.UTF_8));
                out.write(new byte[]{1, 0});
                out.flush();
                byte[] reqHead = readN(in, 4); // {5,1,0,1}
                assertArrayEquals(new byte[]{5, 1, 0, 1}, reqHead);
                readN(in, 4 + 2); // IPv4 + port
                out.write(new byte[]{5, 0, 0, 1, 0, 0, 0, 0, 0, 0});
                out.flush();
                byte[] buf = new byte[64];
                int n;
                while ((n = in.read(buf)) != -1) {
                    out.write(buf, 0, n);
                    out.flush();
                }
            } catch (Exception ignored) {
            }
        });
        server.setDaemon(true);
        server.start();

        LocalProxyBridge bridge = new LocalProxyBridge(LocalProxyBridge.parseUpstream(
                "socks5://user:pass@127.0.0.1:" + fakeSocks.getLocalPort()));
        assertTrue(bridge.start());
        try (Socket client = new Socket("127.0.0.1", bridge.port())) {
            client.setSoTimeout(8000);
            BufferedInputStream cin = new BufferedInputStream(client.getInputStream());
            OutputStream cout = client.getOutputStream();
            cout.write("CONNECT 127.0.0.1:443 HTTP/1.1\r\nHost: 127.0.0.1:443\r\n\r\n"
                    .getBytes(StandardCharsets.ISO_8859_1));
            cout.flush();
            String resp = readHeadText(cin);
            assertTrue(resp.startsWith("HTTP/1.1 200"));
            cout.write("socks-ping".getBytes(StandardCharsets.UTF_8));
            cout.flush();
            assertEquals("socks-ping",
                    new String(readN(cin, 10), StandardCharsets.UTF_8));
        } finally {
            bridge.stop();
            fakeSocks.close();
        }
        assertEquals("user:pass", new String(seenAuth.get(), StandardCharsets.UTF_8));
    }

    // ---------- Upstream.describe（脱敏摘要，诊断日志专用） ----------

    @Test
    public void upstreamDescribe_redactsCredentials() {
        LocalProxyBridge.Upstream up = LocalProxyBridge.parseUpstream(
                "http://muse01:topsecret@129.146.44.145:57881");
        assertNotNull(up);
        String d = up.describe();
        assertEquals("http://129.146.44.145:57881（带认证）", d);
        assertFalse(d.contains("topsecret"));
        assertFalse(d.contains("muse01"));

        LocalProxyBridge.Upstream noAuth = LocalProxyBridge.parseUpstream("socks5://10.0.0.1:1080");
        assertNotNull(noAuth);
        assertEquals("socks5://10.0.0.1:1080（无认证）", noAuth.describe());
    }
}
