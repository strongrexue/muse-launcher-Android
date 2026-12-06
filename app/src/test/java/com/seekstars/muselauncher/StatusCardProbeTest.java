package com.seekstars.muselauncher;

import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * StatusCardProbe 的接线断言：探针 JS 只能真机验，这里锁住 SCRIPT 的关键
 * 片段（状态词表、深搜/shadow 穿越、遮挡检查、未找到分支）不被误删或改名。
 * 结果解码/分行复用 ScrollProbe 的实现，其正确性由 ScrollProbeTest 覆盖。
 */
public class StatusCardProbeTest {

    @Test
    public void script_isSelfContainedIifeWithErrorReturn() {
        String s = StatusCardProbe.SCRIPT;
        assertTrue(s.startsWith("(function(){try{"));
        assertTrue(s.contains("probe-error: "));
        assertTrue(s.endsWith("})()"));
    }

    @Test
    public void script_containsStatusWordsAndAvatarMatching() {
        String s = StatusCardProbe.SCRIPT;
        // 状态词表：与 muse.ai 状态卡文案对齐
        assertTrue(s.contains("空闲中"));
        assertTrue(s.contains("努力工作"));
        assertTrue(s.contains("工作中"));
        assertTrue(s.contains("连接中"));
        assertTrue(s.contains("制作中"));
        assertTrue(s.contains("等待中"));
        // 候选 (a)：媒体 src/data-src/poster 含 avatar
        assertTrue(s.contains("avatar"));
        assertTrue(s.contains("data-src"));
        assertTrue(s.contains("querySelectorAll('img,video')"));
        // 候选 (b)：圆形媒体判定
        assertTrue(s.contains("border-radius"));
        assertTrue(s.contains("50%"));
    }

    @Test
    public void script_deepSearchesShadowDom() {
        String s = StatusCardProbe.SCRIPT;
        assertTrue(s.contains("shadowRoot"));
        assertTrue(s.contains("getRootNode"));
        assertTrue(s.contains("document.documentElement"));
    }

    @Test
    public void script_reportsGeometryAndOcclusion() {
        String s = StatusCardProbe.SCRIPT;
        assertTrue(s.contains("getBoundingClientRect"));
        assertTrue(s.contains("z-index"));
        assertTrue(s.contains("opacity"));
        assertTrue(s.contains("visibility"));
        assertTrue(s.contains("overflow"));
        // 遮挡检查：命中栈 + 卡的深度 + 完全盖住结论
        assertTrue(s.contains("elementsFromPoint"));
        assertTrue(s.contains("卡在命中栈深度="));
        assertTrue(s.contains("卡不在命中栈内（被完全盖住）"));
        assertTrue(s.contains("零尺寸"));
        assertTrue(s.contains("中心在视口外"));
    }

    @Test
    public void script_hasNotFoundBranchWithTopRegionTable() {
        String s = StatusCardProbe.SCRIPT;
        assertTrue(s.contains("未找到状态卡候选"));
        assertTrue(s.contains("fixed/absolute 共 "));
        assertTrue(s.contains("顶部区(视口上 25%)"));
        // 页面信息三行
        assertTrue(s.contains("location.href"));
        assertTrue(s.contains("document.title"));
        assertTrue(s.contains("innerWidth"));
    }
}
