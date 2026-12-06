package com.seekstars.muselauncher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * DesktopModeProbe 的接线断言：桌面 UA / 模式回读脚本 / 模式行格式只能真机
 * 验，这里锁住关键字面量（按钮文案、UA 常量、模式行、OFF 行、扫描延时）
 * 不被误删或改名。设置切换与扫描调度在 MainActivity，其正确性由编译与
 * 真机诊断验。
 */
public class DesktopModeProbeTest {

    @Test
    public void buttonText_isSpecLiteral() {
        assertEquals("测桌面渲染", DesktopModeProbe.BUTTON_TEXT);
    }

    @Test
    public void desktopUa_isDesktopChromeWithoutMobileTokens() {
        String ua = DesktopModeProbe.DESKTOP_UA;
        assertTrue(ua.startsWith("Mozilla/5.0"));
        assertTrue(ua.contains("Windows NT 10.0"));
        assertTrue(ua.contains("Chrome/"));
        assertTrue(ua.contains("Safari/537.36"));
        // 移动端标识一律不能有，否则页面仍按移动端门控
        assertFalse(ua.contains("Android"));
        assertFalse(ua.contains("Mobile"));
        assertFalse(ua.contains("; wv"));
    }

    @Test
    public void modeScript_readsUserAgentAndInnerWidth() {
        String s = DesktopModeProbe.MODE_SCRIPT;
        assertTrue(s.startsWith("(function(){try{"));
        assertTrue(s.contains("navigator.userAgent"));
        assertTrue(s.contains("substring(0,80)"));
        assertTrue(s.contains("window.innerWidth"));
        assertTrue(s.contains("ua="));
        assertTrue(s.contains("iw="));
        assertTrue(s.contains("probe-error: "));
        assertTrue(s.endsWith("})()"));
    }

    @Test
    public void formatModeLine_composesSpecFormat() {
        String line = DesktopModeProbe.formatModeLine(
                "ua=Mozilla/5.0 (Windows NT 10.0; Win64; x64)\niw=1280");
        assertEquals("桌面模式探针 ON ua=Mozilla/5.0 (Windows NT 10.0; Win64; x64) iw=1280",
                line);
    }

    @Test
    public void formatModeLine_toleratesMissingReadback() {
        String line = DesktopModeProbe.formatModeLine(null);
        assertTrue(line.startsWith("桌面模式探针 ON ua="));
        assertTrue(line.contains(" iw="));
        String err = DesktopModeProbe.formatModeLine("probe-error: boom");
        assertTrue(err.startsWith("桌面模式探针 ON ua=?"));
        assertTrue(err.contains("iw=?"));
    }

    @Test
    public void offLine_andScanDelay_literals() {
        assertEquals("桌面模式探针 OFF 已恢复", DesktopModeProbe.OFF_LINE);
        assertEquals(2500L, DesktopModeProbe.SCAN_DELAY_MS);
    }
}
