package com.seekstars.muselauncher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * WideViewportProbe 的接线断言：视口改写脚本 / 模式行格式只能真机验，这里锁住
 * 关键字面量（按钮文案、目标宽度、改写脚本、改写行/模式行/OFF 行、扫描延时）
 * 不被误删或改名。注入挂点与扫描调度在 MainActivity，其正确性由编译与真机
 * 诊断验。
 */
public class WideViewportProbeTest {

    @Test
    public void buttonText_isSpecLiteral() {
        assertEquals("测宽视口", WideViewportProbe.BUTTON_TEXT);
    }

    @Test
    public void targetWidth_is1024AndEmbeddedInScript() {
        assertEquals(1024, WideViewportProbe.TARGET_WIDTH);
        // 目标宽度必须真的拼进改写脚本，而不是只写在常量里没用上
        assertTrue(WideViewportProbe.REWRITE_SCRIPT.contains("1024"));
    }

    @Test
    public void rewriteScript_rewritesExistingViewportMeta() {
        String s = WideViewportProbe.REWRITE_SCRIPT;
        assertTrue(s.startsWith("(function(){try{"));
        assertTrue(s.contains("querySelectorAll('meta[name=\"viewport\"]')"));
        assertTrue(s.contains("setAttribute('content','width='+w)"));
        assertTrue(s.contains("metas[i].setAttribute"));
        assertTrue(s.endsWith("})()"));
    }

    @Test
    public void rewriteScript_createsViewportMetaWhenMissing() {
        String s = WideViewportProbe.REWRITE_SCRIPT;
        assertTrue(s.contains("document.createElement('meta')"));
        assertTrue(s.contains("setAttribute('name','viewport')"));
        assertTrue(s.contains("document.head||document.documentElement"));
        assertTrue(s.contains("appendChild(m)"));
    }

    @Test
    public void rewriteScript_readsInnerWidthBeforeAndAfter() {
        String s = WideViewportProbe.REWRITE_SCRIPT;
        assertTrue(s.contains("window.innerWidth"));
        assertTrue(s.contains("before="));
        assertTrue(s.contains("after="));
        assertTrue(s.contains("probe-error: "));
    }

    @Test
    public void modeScript_readsInnerWidth() {
        String s = WideViewportProbe.MODE_SCRIPT;
        assertTrue(s.startsWith("(function(){try{"));
        assertTrue(s.contains("window.innerWidth"));
        assertTrue(s.contains("iw="));
        assertTrue(s.contains("probe-error: "));
        assertTrue(s.endsWith("})()"));
    }

    @Test
    public void formatRewriteLine_composesSpecFormat() {
        assertEquals("宽视口探针 改写前 iw=355 改写后 iw=1024",
                WideViewportProbe.formatRewriteLine("before=355\nafter=1024"));
    }

    @Test
    public void formatRewriteLine_toleratesMissingReadback() {
        String line = WideViewportProbe.formatRewriteLine(null);
        assertTrue(line.startsWith("宽视口探针 改写前 iw=?"));
        assertTrue(line.contains("改写后 iw=?"));
        String err = WideViewportProbe.formatRewriteLine("probe-error: boom");
        assertTrue(err.contains("iw=?"));
    }

    @Test
    public void formatModeLine_composesSpecFormat() {
        assertEquals("宽视口探针 ON iw=1024",
                WideViewportProbe.formatModeLine("iw=1024"));
        assertEquals("宽视口探针 ON iw=?",
                WideViewportProbe.formatModeLine(null));
    }

    @Test
    public void offLine_andScanDelay_literals() {
        assertEquals("宽视口探针 OFF 已恢复", WideViewportProbe.OFF_LINE);
        assertEquals(2500L, WideViewportProbe.SCAN_DELAY_MS);
    }
}
