package com.seekstars.muselauncher;

import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * PanelScrollRescue 的接线断言：救援 JS 无法在 JVM 跑（行为靠 node 冒烟 + 真机验），
 * 这里只锁脚本关键片段不被误删/误改——打标 class、样式规则、监测与命中口径、
 * DIAG 回传桥名。
 */
public class PanelScrollRescueTest {

    @Test
    public void script_containsRescueWiring() {
        String s = PanelScrollRescue.buildRescueScript();
        // 幂等标记与打标 class / 样式 id
        assertTrue(s.contains("__museScrollRescue"));
        assertTrue(s.contains("muse-scroll-rescue"));
        assertTrue(s.contains("muse-scroll-rescue-style"));
        // 救援样式本体：触摸链恢复 pan-y
        assertTrue(s.contains("touch-action:pan-y !important"));
        // 持续监测：MutationObserver + 防抖重扫
        assertTrue(s.contains("MutationObserver"));
        assertTrue(s.contains("childList:true"));
        assertTrue(s.contains("setTimeout"));
        // 命中口径：fixed + 面积门槛 + 后代真滚动容器
        assertTrue(s.contains("position!=='fixed'"));
        assertTrue(s.contains("0.4"));
        assertTrue(s.contains("querySelectorAll('*')"));
        assertTrue(s.contains("overflowY"));
        assertTrue(s.contains("scrollHeight>el.clientHeight+20"));
        // 打标动作与 DIAG 回传（含镜像 window 变量）
        assertTrue(s.contains("classList.add(CLS)"));
        assertTrue(s.contains("noteScrollRescue"));
        assertTrue(s.contains("__museScrollRescueLog"));
        assertTrue(s.contains("touchAction"));
    }
}
