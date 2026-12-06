package com.seekstars.muselauncher;

import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * ThreadActivityProbe 的接线断言：观察脚本只能真机/冒烟验，这里锁住关键
 * 片段（旁聊路径判定、任务胶囊口径、停止按钮、心跳、只读）不被误删。
 */
public class ThreadActivityProbeTest {

    @Test
    public void startScript_installsAndStarts() {
        String s = ThreadActivityProbe.buildStartScript();
        assertTrue(s.contains("window.__museThreadActivity"));
        assertTrue(s.contains("__museThreadActivity.start()"));
        assertTrue(ThreadActivityProbe.buildStopScript().contains("__museThreadActivity.stop()"));
    }

    @Test
    public void script_reportsThroughCharmBridge() {
        String s = ThreadActivityProbe.buildStartScript();
        assertTrue(s.contains("window.MuseCharm"));
        assertTrue(s.contains("MuseCharm.onActivity"));
        assertTrue(s.contains("kind = 'activity'"));
    }

    @Test
    public void script_onlyRealThreadPages() {
        String s = ThreadActivityProbe.buildStartScript();
        // /thread/<id> 路径匹配且排除 new
        assertTrue(s.contains("/^\\/thread\\/([^\\/]+)\\/?$/"));
        assertTrue(s.contains("m[1] === 'new'"));
    }

    @Test
    public void script_capsuleAndStopSignals() {
        String s = ThreadActivityProbe.buildStartScript();
        assertTrue(s.contains("bg-fill-blur-thick"));
        assertTrue(s.contains("rounded-full"));
        // 标题按钮排除（BUTTON）与输入框排除（textarea/contenteditable）
        assertTrue(s.contains("e.tagName === 'BUTTON'"));
        assertTrue(s.contains("textarea, [contenteditable=\"true\"]"));
        // 停止生成兜底信号
        assertTrue(s.contains("停止|stop"));
        assertTrue(s.contains("aria-label"));
    }

    @Test
    public void script_changeOnlyWithHeartbeat() {
        String s = ThreadActivityProbe.buildStartScript();
        assertTrue(s.contains("var TICK_MS = 1000"));
        assertTrue(s.contains("var HEARTBEAT_MS = 15000"));
        assertTrue(s.contains("sig !== lastSig"));
        assertTrue(s.contains("setInterval(tick, TICK_MS)"));
    }

    @Test
    public void script_checksNativeCardForYielding() {
        String s = ThreadActivityProbe.buildStartScript();
        assertTrue(s.contains("status-avatar"));
        assertTrue(s.contains("nativeCard: nc"));
    }

    @Test
    public void script_reportsInnerWidth() {
        String s = ThreadActivityProbe.buildStartScript();
        // debug25：iw 取 window.innerWidth、进签名（宽布局开关立即重发）、进回传体
        assertTrue(s.contains("var iw = window.innerWidth || 0"));
        assertTrue(s.contains("+ '|' + iw"));
        assertTrue(s.contains("iw: iw"));
    }

    @Test
    public void script_isReadOnly() {
        String s = ThreadActivityProbe.buildStartScript();
        assertTrue(!s.contains("innerHTML"));
        assertTrue(!s.contains("appendChild"));
        assertTrue(!s.contains("removeChild"));
        assertTrue(!s.contains(".style."));
    }
}
