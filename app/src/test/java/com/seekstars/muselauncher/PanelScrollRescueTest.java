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

    @Test
    public void script_containsManualDriveWiring() {
        String s = PanelScrollRescue.buildRescueScript();
        // v3 驱动状态机落点
        assertTrue(s.contains("onDriveStart"));
        assertTrue(s.contains("onDriveMove"));
        assertTrue(s.contains("onDriveEnd"));
        assertTrue(s.contains("onDriveWheel"));
        assertTrue(s.contains("drvTouch"));
        assertTrue(s.contains("DRIVE_PX=8"));
        // window 捕获阶段注册（传播路径最上游）；start/end 尽量 passive、move/wheel 必须 non-passive
        assertTrue(s.contains("window.addEventListener('touchstart',onDriveStart,{capture:true,passive:true})"));
        assertTrue(s.contains("window.addEventListener('touchmove',onDriveMove,{capture:true,passive:false})"));
        assertTrue(s.contains("window.addEventListener('touchend',onDriveEnd,{capture:true,passive:true})"));
        assertTrue(s.contains("window.addEventListener('touchcancel',onDriveEnd,{capture:true,passive:true})"));
        assertTrue(s.contains("window.addEventListener('wheel',onDriveWheel,{capture:true,passive:false})"));
        // 驱动本体：按位移直接设 scrollTop + 夹紧边界
        assertTrue(s.contains("startTop:sc.scrollTop"));
        assertTrue(s.contains("var nt=g.startTop+dy"));
        assertTrue(s.contains("if(nt<0)nt=0;else if(nt>max)nt=max"));
        // 惯性：rAF 逐帧 + *0.95 衰减 + 可停
        assertTrue(s.contains("startFling"));
        assertTrue(s.contains("flingStep"));
        assertTrue(s.contains("stopFling"));
        assertTrue(s.contains("requestAnimationFrame(flingStep)"));
        assertTrue(s.contains("f.v*=0.95"));
        // 滚轮驱动：deltaMode 行/页换算像素
        assertTrue(s.contains("deltaMode"));
        assertTrue(s.contains("if(dm===1)dy*=16;else if(dm===2)dy*=sc.clientHeight"));
        // 驱动态允许 preventDefault（v2 守卫不许、v3 驱动必须有，别误删）
        assertTrue(s.contains("e.preventDefault()"));
        // DIAG 驱动接管回传（节流文案）
        assertTrue(s.contains("驱动已接管手势滚动"));
        assertTrue(s.contains("driveReports>=3"));
    }
}
