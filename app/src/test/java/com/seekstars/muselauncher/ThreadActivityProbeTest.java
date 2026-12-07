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
    public void script_detectsStatusPanelWithRect() {
        String s = ThreadActivityProbe.buildStartScript();
        // debug29：面板判据——弹层文本同含「预定任务」+「审批」，或
        // role=dialog 含「预定任务」；弹层定位 fixed/absolute（class
        // token 或 computed）；命中取面积最小者并带出 rect
        assertTrue(s.contains("function panelInfo(iw)"));
        assertTrue(s.contains("txt.indexOf('预定任务')"));
        assertTrue(s.contains("txt.indexOf('审批')"));
        assertTrue(s.contains("e.getAttribute('role') === 'dialog'"));
        assertTrue(s.contains("function isOverlayPos(e)"));
        assertTrue(s.contains("' fixed '"));
        assertTrue(s.contains("getComputedStyle"));
        assertTrue(s.contains("area < bestArea"));
        assertTrue(s.contains("Math.round(or.left)"));
        // panelOpen 进签名（翻转才发）与回传体；rect 四字段齐全
        assertTrue(s.contains("(po ? '1' : '0')"));
        assertTrue(s.contains("panelOpen: po"));
        assertTrue(s.contains("panelRectL: panel ? panel.l : 0"));
        assertTrue(s.contains("panelRectT: panel ? panel.t : 0"));
        assertTrue(s.contains("panelRectW: panel ? panel.w : 0"));
        assertTrue(s.contains("panelRectH: panel ? panel.h : 0"));
    }

    @Test
    public void script_panelHeaderVisibilityDebug31() {
        String s = ThreadActivityProbe.buildStartScript();
        // 误报收紧：仅宽布局判定面板打开（窄 iw 聊天文本不误报）
        assertTrue(s.contains("function panelInfo(iw)"));
        assertTrue(s.contains("iw < 768"));
        assertTrue(s.contains("var panel = panelInfo(iw)"));
        // rect 爬最外层容器：parentElement 上爬 + inset-y-0 识别 + 宽度上限
        assertTrue(s.contains("function panelOuter(innerEl, innerRect)"));
        assertTrue(s.contains("innerEl.parentElement"));
        assertTrue(s.contains("' inset-y-0 '"));
        assertTrue(s.contains("innerRect.width * 1.6"));
        // 打开跳变滚顶：wasPanelOpen 门控 + scrollTop 置 0
        // （debug32 起带 tabEl 参数并在打开后重试，见下方 debug32 断言）
        assertTrue(s.contains("function scrollPanelToTop(root, tabEl)"));
        assertTrue(s.contains("if (po && !wasPanelOpen)"));
        assertTrue(s.contains("nodes[k].scrollTop = 0"));
        assertTrue(s.contains("wasPanelOpen = po"));
        // 页签检测：role=tab / aria-label 页签词 / 短文本精确命中
        assertTrue(s.contains("function findTabs(root, panelRect)"));
        assertTrue(s.contains("role === 'tab'"));
        assertTrue(s.contains("TAB_RE"));
        assertTrue(s.contains("动态|审批|预定任务|身份|邮箱"));
        // 回传字段：tabs + 首个页签 rect + 滚顶前后
        assertTrue(s.contains("panelTabs: panel ? panel.tabs : 0"));
        assertTrue(s.contains("panelTabL: panel ? panel.tabL : 0"));
        assertTrue(s.contains("panelScrollBefore: lastPanelScrollBefore"));
        assertTrue(s.contains("panelScrollAfter: lastPanelScrollAfter"));
    }

    @Test
    public void script_panelSelfCorrectDebug32() {
        String s = ThreadActivityProbe.buildStartScript();
        // 滚顶重试：打开 tick 后再重试两 tick（约 1s/2s），关面板清零
        assertTrue(s.contains("panelScrollRetry = 2"));
        assertTrue(s.contains("else if (po && panelScrollRetry > 0)"));
        assertTrue(s.contains("if (!po) panelScrollRetry = 0"));
        // 滚顶对象扩大：祖先链 + document 滚动元素，只置 scrollTop>0
        assertTrue(s.contains("root.parentElement"));
        assertTrue(s.contains("document.scrollingElement"));
        assertTrue(s.contains("document.documentElement"));
        assertTrue(s.contains("document.body"));
        assertTrue(s.contains("(nodes[k].scrollTop || 0) > 0"));
        // 页签在视口外时 scrollIntoView 到顶部
        assertTrue(s.contains("scrollIntoView({ block: 'start' })"));
        // 页签外找：面板内找不到再到 document 内找相邻 role/aria 页签
        assertTrue(s.contains("function collectTabs(root, panelRect, allowText)"));
        assertTrue(s.contains("collectTabs(document, panelRect, false)"));
        assertTrue(s.contains("function nearPanel(r, pr)"));
        // 几何变化重发：rect/tab 超 4px 或页签数变化 → geomChanged 入发条件
        assertTrue(s.contains("function panelGeomChanged(panel)"));
        assertTrue(s.contains("Math.abs(g[i] - lastPanelGeom[i]) > 4"));
        assertTrue(s.contains("sig !== lastSig || geomChanged"));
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
