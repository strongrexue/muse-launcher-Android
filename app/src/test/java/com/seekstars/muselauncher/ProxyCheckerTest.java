package com.seekstars.muselauncher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import java.io.IOException;
import java.net.ConnectException;
import java.net.Proxy;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;

import javax.net.ssl.SSLException;

/**
 * 全局代理检测的纯逻辑测试：代理解析（与 MediaDownloadHelper.parseProxy 同语义）、
 * cloudflare trace 解析、失败原因归类、生效地址选择。不发真实网络请求。
 */
public class ProxyCheckerTest {

    // ---------- parseSpec ----------

    @Test
    public void parseSpec_httpWithAuth() {
        ProxyChecker.Spec s = ProxyChecker.parseSpec("http://user:pass@1.2.3.4:8080");
        assertEquals(Proxy.Type.HTTP, s.type);
        assertEquals("1.2.3.4", s.host);
        assertEquals(8080, s.port);
        assertEquals("user", s.user);
        assertEquals("pass", s.pass);
    }

    @Test
    public void parseSpec_socksDefaultPortAndNoScheme() {
        ProxyChecker.Spec s = ProxyChecker.parseSpec("socks5://10.0.0.1");
        assertEquals(Proxy.Type.SOCKS, s.type);
        assertEquals("10.0.0.1", s.host);
        assertEquals(1080, s.port);
        assertNull(s.user);

        // 无 scheme 按 http 补全（与 ProxyHelper.normalize 一致）
        ProxyChecker.Spec bare = ProxyChecker.parseSpec("1.2.3.4:7890");
        assertEquals(Proxy.Type.HTTP, bare.type);
        assertEquals(7890, bare.port);

        ProxyChecker.Spec httpDefault = ProxyChecker.parseSpec("http://1.2.3.4");
        assertEquals(80, httpDefault.port);
    }

    @Test
    public void parseSpec_percentEncodedUserInfo() {
        ProxyChecker.Spec s = ProxyChecker.parseSpec(
                "http://user%40mail:p%3Ass@1.2.3.4:8080");
        assertEquals("user@mail", s.user);
        assertEquals("p:ss", s.pass);
        assertEquals("1.2.3.4", s.host);
        assertEquals(8080, s.port);
    }

    @Test
    public void parseSpec_unsupportedAndGarbage() {
        // https 代理与既有原生底层一致：不原生支持
        assertNull(ProxyChecker.parseSpec("https://1.2.3.4:8443"));
        assertNull(ProxyChecker.parseSpec(""));
        assertNull(ProxyChecker.parseSpec(null));
        assertNull(ProxyChecker.parseSpec("http://"));
    }

    // ---------- parseTrace ----------

    @Test
    public void parseTrace_extractsIpAndLoc() {
        String body = "fl=1f1\nh=www.cloudflare.com\nip=203.0.113.7\nts=1700000000\n"
                + "uag=test\ncolo=SIN\nloc=CN\ntls=TLSv1.3\n";
        String[] r = ProxyChecker.parseTrace(body);
        assertEquals("203.0.113.7", r[0]);
        assertEquals("CN", r[1]);
    }

    @Test
    public void parseTrace_missingFieldsStayEmpty() {
        String[] r = ProxyChecker.parseTrace("ip=198.51.100.2\n");
        assertEquals("198.51.100.2", r[0]);
        assertEquals("", r[1]);
        String[] empty = ProxyChecker.parseTrace(null);
        assertEquals("", empty[0]);
        assertEquals("", empty[1]);
    }

    // ---------- classify ----------

    @Test
    public void classify_mapsExceptionsToReasons() {
        assertEquals(ProxyChecker.FailReason.TIMEOUT,
                ProxyChecker.classify(new SocketTimeoutException("t")));
        assertEquals(ProxyChecker.FailReason.REFUSED,
                ProxyChecker.classify(new ConnectException("Connection refused")));
        assertEquals(ProxyChecker.FailReason.DNS,
                ProxyChecker.classify(new UnknownHostException("nope")));
        assertEquals(ProxyChecker.FailReason.TLS,
                ProxyChecker.classify(new SSLException("handshake")));
        assertEquals(ProxyChecker.FailReason.NETWORK,
                ProxyChecker.classify(new IOException("other")));
    }

    // ---------- effectiveSource ----------

    private static Account account(String mode, String home, String outside) {
        Account a = new Account(1, "acc");
        a.proxyMode = mode;
        a.proxyHome = home;
        a.proxyOutside = outside;
        return a;
    }

    @Test
    public void effectiveSource_autoFollowsHomeCheckResult() {
        Account a = account(ProxyResolver.MODE_AUTO, "http://h:1", "http://o:2");
        assertEquals(ProxyResolver.SOURCE_HOME,
                ProxyChecker.effectiveSource(a, ProxyChecker.Result.ok(10, "", "")));
        // 家里检测失败 → auto 落到外面
        assertEquals(ProxyResolver.SOURCE_OUTSIDE,
                ProxyChecker.effectiveSource(a,
                        ProxyChecker.Result.fail(ProxyChecker.FailReason.TIMEOUT, 0)));
        // 外面没配时家里失败也只能用家里兜底（与 ProxyResolver 一致）
        Account homeOnly = account(ProxyResolver.MODE_AUTO, "http://h:1", "");
        assertEquals(ProxyResolver.SOURCE_HOME,
                ProxyChecker.effectiveSource(homeOnly,
                        ProxyChecker.Result.fail(ProxyChecker.FailReason.TIMEOUT, 0)));
    }

    @Test
    public void effectiveSource_fixedModesAndNone() {
        Account home = account(ProxyResolver.MODE_HOME, "http://h:1", "http://o:2");
        assertEquals(ProxyResolver.SOURCE_HOME,
                ProxyChecker.effectiveSource(home,
                        ProxyChecker.Result.fail(ProxyChecker.FailReason.REFUSED, 0)));
        Account outside = account(ProxyResolver.MODE_OUTSIDE, "http://h:1", "http://o:2");
        assertEquals(ProxyResolver.SOURCE_OUTSIDE,
                ProxyChecker.effectiveSource(outside, ProxyChecker.Result.ok(10, "", "")));
        Account none = account(ProxyResolver.MODE_AUTO, "", "");
        assertEquals(ProxyResolver.SOURCE_NONE,
                ProxyChecker.effectiveSource(none, ProxyChecker.Result.notConfigured()));
    }

    // ---------- describe（脱敏摘要，诊断日志专用） ----------

    @Test
    public void describe_redactsCredentials() {
        String d = ProxyChecker.describe("http://user:secretpass@129.146.44.145:57881");
        assertEquals("http://129.146.44.145:57881（带认证）", d);
        assertFalse(d.contains("secretpass"));
        assertFalse(d.contains("user"));
    }

    @Test
    public void describe_noAuthAndEmpty() {
        assertEquals("socks5://10.0.0.1:1080（无认证）",
                ProxyChecker.describe("socks5://10.0.0.1:1080"));
        assertEquals("（未配置）", ProxyChecker.describe(""));
        assertEquals("（未配置）", ProxyChecker.describe(null));
    }

    @Test
    public void check_emptyAddressIsNotConfigured() {
        assertEquals(ProxyChecker.Status.NOT_CONFIGURED, ProxyChecker.check("").status);
        assertEquals(ProxyChecker.Status.NOT_CONFIGURED, ProxyChecker.check(null).status);
        assertEquals(ProxyChecker.Status.NOT_CONFIGURED, ProxyChecker.check("  ").status);
    }
}
