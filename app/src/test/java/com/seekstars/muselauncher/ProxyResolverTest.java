package com.seekstars.muselauncher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** 双地址代理解析：私有判定 / 旧版迁移 / 模式解析矩阵 */
public class ProxyResolverTest {

    private Account acct(String home, String outside, String mode) {
        Account a = new Account(1, "n");
        a.proxyHome = home;
        a.proxyOutside = outside;
        a.proxyMode = mode;
        return a;
    }

    @Test
    public void privateHosts_areHome() {
        assertTrue(ProxyResolver.isPrivateHost("http://192.168.124.250:57881"));
        assertTrue(ProxyResolver.isPrivateHost("10.0.0.2:7890"));
        assertTrue(ProxyResolver.isPrivateHost("socks5://172.16.5.4:1080"));
        assertTrue(ProxyResolver.isPrivateHost("http://172.31.255.1:80"));
        assertTrue(ProxyResolver.isPrivateHost("127.0.0.1:7890"));
        assertTrue(ProxyResolver.isPrivateHost("http://user:pass@192.168.1.1:8080"));
        assertTrue(ProxyResolver.isPrivateHost("localhost:7890"));
    }

    @Test
    public void publicHosts_areOutside() {
        assertFalse(ProxyResolver.isPrivateHost("http://129.146.44.145:57881"));
        assertFalse(ProxyResolver.isPrivateHost("http://172.32.0.1:8080")); // 172.32 已出私有段
        assertFalse(ProxyResolver.isPrivateHost("http://lucky.66012943.xyz:57881"));
        assertFalse(ProxyResolver.isPrivateHost(""));
        assertFalse(ProxyResolver.isPrivateHost(null));
    }

    @Test
    public void hostAndPortParsing() {
        assertEquals("192.168.124.250",
                ProxyResolver.hostOf("http://muse01:pw@192.168.124.250:57881"));
        assertEquals(57881, ProxyResolver.portOf("http://muse01:pw@192.168.124.250:57881"));
        assertEquals(80, ProxyResolver.portOf("http://example.com"));
        assertEquals(443, ProxyResolver.portOf("https://example.com"));
        assertEquals(1080, ProxyResolver.portOf("socks5://example.com"));
        assertEquals("", ProxyResolver.hostOf(""));
    }

    @Test
    public void migrate_privateGoesHome_publicGoesOutside() {
        Account a = new Account(1, "n");
        a.proxy = "http://192.168.124.250:57881";
        ProxyResolver.migrateLegacy(a);
        assertEquals("http://192.168.124.250:57881", a.proxyHome);
        assertEquals("", a.proxyOutside);
        assertEquals(ProxyResolver.MODE_AUTO, a.proxyMode);

        Account b = new Account(2, "n");
        b.proxy = "http://lucky.example.com:57882";
        ProxyResolver.migrateLegacy(b);
        assertEquals("", b.proxyHome);
        assertEquals("http://lucky.example.com:57882", b.proxyOutside);
    }

    @Test
    public void migrate_skipsWhenNewFieldsPresent() {
        Account a = acct("http://10.0.0.1:1", "", ProxyResolver.MODE_HOME);
        a.proxy = "http://192.168.1.1:9999";
        ProxyResolver.migrateLegacy(a);
        assertEquals("http://10.0.0.1:1", a.proxyHome);
        assertEquals("", a.proxyOutside);
        assertEquals(ProxyResolver.MODE_HOME, a.proxyMode);
    }

    @Test
    public void resolve_fixedModes() {
        Account home = acct("H", "O", ProxyResolver.MODE_HOME);
        assertEquals("H", ProxyResolver.resolve(home, false).proxy);
        assertEquals(ProxyResolver.SOURCE_HOME, ProxyResolver.resolve(home, false).source);

        Account outside = acct("H", "O", ProxyResolver.MODE_OUTSIDE);
        assertEquals("O", ProxyResolver.resolve(outside, true).proxy);
        assertEquals(ProxyResolver.SOURCE_OUTSIDE, ProxyResolver.resolve(outside, true).source);
    }

    @Test
    public void resolve_autoProbesHome() {
        Account a = acct("H", "O", ProxyResolver.MODE_AUTO);
        assertEquals("H", ProxyResolver.resolve(a, true).proxy);
        assertEquals("O", ProxyResolver.resolve(a, false).proxy);
        assertEquals(ProxyResolver.SOURCE_OUTSIDE, ProxyResolver.resolve(a, false).source);
        assertTrue(ProxyResolver.needsProbe(a));
    }

    @Test
    public void resolve_autoSingleSideNoProbe() {
        Account onlyHome = acct("H", "", ProxyResolver.MODE_AUTO);
        assertEquals("H", ProxyResolver.resolve(onlyHome, false).proxy);
        assertFalse(ProxyResolver.needsProbe(onlyHome));

        Account onlyOutside = acct("", "O", ProxyResolver.MODE_AUTO);
        assertEquals("O", ProxyResolver.resolve(onlyOutside, true).proxy);
        assertFalse(ProxyResolver.needsProbe(onlyOutside));

        Account none = acct("", "", ProxyResolver.MODE_AUTO);
        assertEquals("", ProxyResolver.resolve(none, true).proxy);
        assertEquals(ProxyResolver.SOURCE_NONE, ProxyResolver.resolve(none, true).source);
    }

    @Test
    public void resolve_legacyOnlyAccount() {
        Account a = new Account(1, "n");
        a.proxy = "socks5://127.0.0.1:1080";
        ProxyResolver.Result r = ProxyResolver.fallback(a);
        assertEquals("socks5://127.0.0.1:1080", r.proxy);
        assertEquals(ProxyResolver.SOURCE_HOME, r.source);
    }

    @Test
    public void fallback_networkAware_cellularSkipsHome() {
        // 纯蜂窝网络：家里代理是局域网地址会被黑洞，初始解析必须直落外面
        Account a = acct("H", "O", ProxyResolver.MODE_AUTO);
        ProxyResolver.Result r = ProxyResolver.fallback(a, false);
        assertEquals("O", r.proxy);
        assertEquals(ProxyResolver.SOURCE_OUTSIDE, r.source);
    }

    @Test
    public void fallback_networkAware_wifiKeepsHome() {
        // WiFi 等局域可达场景：与旧 fallback(a) 语义一致，乐观先用家里
        Account a = acct("H", "O", ProxyResolver.MODE_AUTO);
        ProxyResolver.Result r = ProxyResolver.fallback(a, true);
        assertEquals("H", r.proxy);
        assertEquals(ProxyResolver.SOURCE_HOME, r.source);
        assertEquals(ProxyResolver.fallback(a).proxy, r.proxy);
        assertEquals(ProxyResolver.fallback(a).source, r.source);
    }

    @Test
    public void fallback_networkAware_singleSideUnchanged() {
        // 只配一边时 homePlausible 不改变既有语义
        Account onlyHome = acct("H", "", ProxyResolver.MODE_AUTO);
        assertEquals("H", ProxyResolver.fallback(onlyHome, false).proxy);
        assertEquals("H", ProxyResolver.fallback(onlyHome, true).proxy);

        Account onlyOutside = acct("", "O", ProxyResolver.MODE_AUTO);
        assertEquals("O", ProxyResolver.fallback(onlyOutside, false).proxy);
        assertEquals("O", ProxyResolver.fallback(onlyOutside, true).proxy);

        Account none = acct("", "", ProxyResolver.MODE_AUTO);
        assertEquals("", ProxyResolver.fallback(none, false).proxy);
        assertEquals(ProxyResolver.SOURCE_NONE, ProxyResolver.fallback(none, false).source);

        // 固定模式与 homePlausible 无关
        Account fixedHome = acct("H", "O", ProxyResolver.MODE_HOME);
        assertEquals("H", ProxyResolver.fallback(fixedHome, false).proxy);
        Account fixedOutside = acct("H", "O", ProxyResolver.MODE_OUTSIDE);
        assertEquals("O", ProxyResolver.fallback(fixedOutside, true).proxy);
    }

    @Test
    public void normalizeMode_defaultsAuto() {
        assertEquals(ProxyResolver.MODE_AUTO, ProxyResolver.normalizeMode(null));
        assertEquals(ProxyResolver.MODE_AUTO, ProxyResolver.normalizeMode("bogus"));
        assertEquals(ProxyResolver.MODE_HOME, ProxyResolver.normalizeMode("home"));
        assertEquals(ProxyResolver.MODE_OUTSIDE, ProxyResolver.normalizeMode("outside"));
    }
}
