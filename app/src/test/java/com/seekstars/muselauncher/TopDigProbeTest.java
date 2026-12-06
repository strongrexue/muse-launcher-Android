package com.seekstars.muselauncher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * TopDigProbe 的接线断言：探针 JS 只能真机验，这里锁住 SCRIPT 的关键片段
 * （活动胶囊匹配、顶部带、媒体/头像清单、命中栈、隐藏嫌疑、防重复执行，
 * 以及 v2 的 pill/medup/charm/chrome 四段与 cap 的正文排除）不被误删或
 * 改名。结果解码复用 ScrollProbe 的实现，其正确性由 ScrollProbeTest
 * 覆盖；本类另测自带 splitForLog 的截断口径。
 */
public class TopDigProbeTest {

    @Test
    public void buttonText_isTopDig() {
        assertEquals("深挖顶部", TopDigProbe.BUTTON_TEXT);
    }

    @Test
    public void script_isSelfContainedIifeWithErrorReturn() {
        String s = TopDigProbe.SCRIPT;
        assertTrue(s.startsWith("(function(){try{"));
        assertTrue(s.contains("probe-error: "));
        assertTrue(s.endsWith("})()"));
    }

    @Test
    public void script_guardsAgainstConcurrentRuns() {
        String s = TopDigProbe.SCRIPT;
        // 执行中标志：置位、正常路径清除、异常路径也清除
        assertTrue(s.contains("__museTopDigRunning"));
        assertTrue(s.contains("window.__museTopDigRunning=true"));
        assertTrue(s.contains("window.__museTopDigRunning=false"));
        assertTrue(s.contains("跳过重复执行"));
    }

    @Test
    public void script_findsActivityCapsuleByText() {
        String s = TopDigProbe.SCRIPT;
        // 一档：截图实证的活动胶囊文案
        assertTrue(s.contains("更新后端逻辑"));
        // 二档：活动类文案正则
        assertTrue(s.contains("逻辑|思考|运行|执行|更新|生成"));
        // 顶部带口径与父链/兄弟清单
        assertTrue(s.contains("BAND=160"));
        assertTrue(s.contains("cap-up"));
        assertTrue(s.contains("cap-sib"));
        assertTrue(s.contains("cap 未找到活动胶囊"));
    }

    @Test
    public void script_dumpsTopBandInventory() {
        String s = TopDigProbe.SCRIPT;
        assertTrue(s.contains("顶部带 共 "));
        assertTrue(s.contains("顶部带 已截断"));
        // 深搜含 shadow DOM（与既有探针同一棵遍历）
        assertTrue(s.contains("shadowRoot"));
        assertTrue(s.contains("document.documentElement"));
    }

    @Test
    public void script_listsMediaAndAvatarCandidates() {
        String s = TopDigProbe.SCRIPT;
        assertTrue(s.contains("媒体 IMG/VIDEO 共 "));
        assertTrue(s.contains("avatar 类名元素 共 "));
        assertTrue(s.contains("avatar"));
        // blob: 源要注明
        assertTrue(s.contains("[blob]"));
        assertTrue(s.contains("currentSrc"));
    }

    @Test
    public void script_reportsHitStacksAtTwoPoints() {
        String s = TopDigProbe.SCRIPT;
        assertTrue(s.contains("elementsFromPoint"));
        assertTrue(s.contains("stackAt(44,'stack44')"));
        assertTrue(s.contains("stackAt(90,'stack90')"));
    }

    @Test
    public void script_findsHiddenCardSuspects() {
        String s = TopDigProbe.SCRIPT;
        assertTrue(s.contains("隐藏嫌疑 共 "));
        assertTrue(s.contains("status"));
        assertTrue(s.contains("charm"));
        assertTrue(s.contains("disp:none"));
        assertTrue(s.contains("vis:hidden"));
        assertTrue(s.contains("h=0"));
    }

    @Test
    public void script_dumpsBlurPillsWithStructure() {
        String s = TopDigProbe.SCRIPT;
        // v2：全页找 bg-fill-blur 胶囊，完整 class 上限 200 字
        assertTrue(s.contains("bg-fill-blur"));
        assertTrue(s.contains("pill 共 "));
        assertTrue(s.contains("clz(pe,200)"));
        // 子元素结构深度 2，媒体节点特别标注；向上 3 层父链
        assertTrue(s.contains("-sub d"));
        assertTrue(s.contains("<MEDIA>"));
        assertTrue(s.contains("CANVAS"));
        assertTrue(s.contains("-up"));
    }

    @Test
    public void script_capExcludesMessageBody() {
        String s = TopDigProbe.SCRIPT;
        // v2：cap 候选要过 inMsg 排除——祖先链含聊天气泡/消息组的是正文
        assertTrue(s.contains("function inMsg(e)"));
        assertTrue(s.contains("hatch-chat-groupable-bubble"));
        assertTrue(s.contains("group/msg"));
        assertTrue(s.contains("!inMsg(asc[ci].e)"));
        assertTrue(s.contains("!inMsg(asc[cj].e)"));
    }

    @Test
    public void script_dumpsChromeControlsSublist() {
        String s = TopDigProbe.SCRIPT;
        // v2：top 段之外另列控件尺寸元素（高≤130 且宽≤420），按 y,x 排序
        assertTrue(s.contains("顶部 chrome 控件 共 "));
        assertTrue(s.contains("height<=130"));
        assertTrue(s.contains("width<=420"));
        assertTrue(s.contains("chrome 已截断"));
    }

    @Test
    public void script_dumpsMediaParentChains() {
        String s = TopDigProbe.SCRIPT;
        // v2：每个媒体补向上父链，定位 0×0 blob 图的容器
        assertTrue(s.contains("medup"));
        assertTrue(s.contains("medup 已截断"));
        assertTrue(s.contains("clz(mc,60)"));
    }

    @Test
    public void script_dumpsCharmElementsRegardlessOfVisibility() {
        String s = TopDigProbe.SCRIPT;
        // v2：class 含 charm 或 hatch-muse 的元素全列，为 0 也明说
        assertTrue(s.contains("charm 共 "));
        assertTrue(s.contains("hatch-muse"));
        assertTrue(s.contains("不论可见性"));
    }

    @Test
    public void script_reportsEnvLinesLikeOtherProbes() {
        String s = TopDigProbe.SCRIPT;
        assertTrue(s.contains("innerWidth"));
        assertTrue(s.contains("location.href"));
        assertTrue(s.contains("document.title"));
    }

    @Test
    public void splitForLog_truncatesAtOwnCap() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 500; i++) sb.append("行").append(i).append('\n');
        String[] lines = TopDigProbe.splitForLog(sb.toString());
        assertTrue(lines.length > 0);
        // 上限比 ScrollProbe 的 3000 大，500 行短文本不应被截断
        assertEquals(500, lines.length);
        StringBuilder big = new StringBuilder();
        for (int i = 0; i < 5000; i++) big.append("这是一行很长的深挖输出文本用于撑满上限").append('\n');
        String[] bigLines = TopDigProbe.splitForLog(big.toString());
        assertEquals("…（结果过长已截断）", bigLines[bigLines.length - 1]);
    }

    @Test
    public void splitForLog_handlesNullAndEmpty() {
        assertEquals(0, TopDigProbe.splitForLog(null).length);
        assertEquals(0, TopDigProbe.splitForLog("").length);
    }
}
