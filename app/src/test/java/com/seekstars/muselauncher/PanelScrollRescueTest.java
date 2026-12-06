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
        // v2 打标行追加 data-* 属性名清单（确认手势库用）
        assertTrue(s.contains("dataAttrs"));
        assertTrue(s.contains("data-attrs="));
        assertTrue(s.contains("indexOf('data-')===0"));
        // v2 手势守卫：捕获阶段注册、受保护手势判定、只挡传播不 preventDefault
        assertTrue(s.contains("findRescueScroller"));
        assertTrue(s.contains("addEventListener('touchstart'"));
        assertTrue(s.contains("addEventListener('pointerdown'"));
        assertTrue(s.contains("addEventListener('touchmove'"));
        assertTrue(s.contains("addEventListener('pointermove'"));
        assertTrue(s.contains("addEventListener('wheel'"));
        assertTrue(s.contains("{capture:true,passive:false}"));
        assertTrue(s.contains("stopPropagation()"));
        assertTrue(s.contains("stopImmediatePropagation()"));
        assertTrue(s.contains("changedTouches"));
        assertTrue(s.contains("pointerId"));
        assertTrue(s.contains("canScrollY"));
        // 守卫拦截回传（节流文案）
        assertTrue(s.contains("守卫已拦截手势（页面 JS 未收到 move）"));
        assertTrue(s.contains("guardReports>=3"));
    }
}
