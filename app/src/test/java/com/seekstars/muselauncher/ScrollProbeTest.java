package com.seekstars.muselauncher;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * ScrollProbe 的纯 Java 部分：待办标记、evaluateJavascript 结果解码、结果分行。
 * 探针 JS 本身只能真机验，这里只锁 Java 侧口径与 SCRIPT 的关键片段不被误删。
 */
public class ScrollProbeTest {

    @Test
    public void pending_requestConsumeOnce() {
        ScrollProbe.consume(); // 清掉其他用例的残留
        assertFalse(ScrollProbe.isPending());
        ScrollProbe.request();
        assertTrue(ScrollProbe.isPending());
        assertTrue(ScrollProbe.consume());
        assertFalse(ScrollProbe.isPending());
        assertFalse(ScrollProbe.consume());
    }

    @Test
    public void decode_plainJsonString() {
        assertEquals("abc", ScrollProbe.decodeJsStringResult("\"abc\""));
        assertEquals("", ScrollProbe.decodeJsStringResult("\"\""));
    }

    @Test
    public void decode_escapes() {
        assertEquals("a\nb\tc", ScrollProbe.decodeJsStringResult("\"a\\nb\\tc\""));
        assertEquals("q\"q", ScrollProbe.decodeJsStringResult("\"q\\\"q\""));
        assertEquals("back\\slash", ScrollProbe.decodeJsStringResult("\"back\\\\slash\""));
        assertEquals("中", ScrollProbe.decodeJsStringResult("\"\\u4e2d\""));
    }

    @Test
    public void decode_nullAndBare() {
        assertNull(ScrollProbe.decodeJsStringResult(null));
        assertNull(ScrollProbe.decodeJsStringResult("null"));
        assertNull(ScrollProbe.decodeJsStringResult("  "));
        // 非 JSON 字符串原样返回（防御）
        assertEquals("42", ScrollProbe.decodeJsStringResult("42"));
    }

    @Test
    public void splitForLog_linesAndEmptiesDropped() {
        assertArrayEquals(new String[]{"a", "b"},
                ScrollProbe.splitForLog("a\n\n  b  \n"));
        assertEquals(0, ScrollProbe.splitForLog("").length);
        assertEquals(0, ScrollProbe.splitForLog(null).length);
    }

    @Test
    public void splitForLog_truncatesWithMarker() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 400; i++) sb.append("0123456789\n");
        String[] lines = ScrollProbe.splitForLog(sb.toString());
        assertTrue(lines.length > 0);
        assertEquals("…（结果过长已截断）", lines[lines.length - 1]);
        int total = 0;
        for (String line : lines) total += line.length();
        assertTrue("截断后总长应受控, got " + total, total <= ScrollProbe.MAX_RESULT_CHARS + 32);
    }

    @Test
    public void script_containsKeyProbes() {
        // JS 无法在 JVM 跑，只锁关键探测量不被误删/误改
        assertTrue(ScrollProbe.SCRIPT.contains("visualViewport"));
        assertTrue(ScrollProbe.SCRIPT.contains("scrollHeight"));
        assertTrue(ScrollProbe.SCRIPT.contains("clientHeight"));
        assertTrue(ScrollProbe.SCRIPT.contains("overflow-y"));
        assertTrue(ScrollProbe.SCRIPT.contains("scrollingElement"));
        assertTrue(ScrollProbe.SCRIPT.contains("未找到可滚候选"));
        assertTrue(ScrollProbe.SCRIPT.contains("可程序滚动"));
    }

    @Test
    public void script_containsOverlayIframeShadowProbes() {
        // debug6 新增三段定性探针：覆盖层清单 / iframe 清单 / shadow 深搜 + 结论行
        assertTrue(ScrollProbe.SCRIPT.contains("无覆盖层"));
        assertTrue(ScrollProbe.SCRIPT.contains("innerText"));
        assertTrue(ScrollProbe.SCRIPT.contains("z-index"));
        assertTrue(ScrollProbe.SCRIPT.contains("contentDocument"));
        assertTrue(ScrollProbe.SCRIPT.contains("跨源不可读"));
        assertTrue(ScrollProbe.SCRIPT.contains("shadowRoot"));
        assertTrue(ScrollProbe.SCRIPT.contains("getRootNode"));
        assertTrue(ScrollProbe.SCRIPT.contains("深搜: 扫描文本节点"));
        assertTrue(ScrollProbe.SCRIPT.contains("结论: 面板不在可达 DOM 内（未打开或跨源 iframe）"));
    }

    @Test
    public void script_containsPanelDumpProbes() {
        // debug7 新增「弹层内部」段：panel 头 + 后代 BFS 倾卸（pd 格式化）+ 溢出判定
        assertTrue(ScrollProbe.SCRIPT.contains("'panel '"));
        assertTrue(ScrollProbe.SCRIPT.contains("panel 无 fixed 弹层可倾卸"));
        assertTrue(ScrollProbe.SCRIPT.contains("panel 内无溢出节点"));
        assertTrue(ScrollProbe.SCRIPT.contains("预定任务"));
        assertTrue(ScrollProbe.SCRIPT.contains("function pd(e)"));
        assertTrue(ScrollProbe.SCRIPT.contains("firstOver"));
        assertTrue(ScrollProbe.SCRIPT.contains("sr-only"));
        assertTrue(ScrollProbe.SCRIPT.contains("repeat(cd2)"));
    }
}
