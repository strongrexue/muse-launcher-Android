package com.seekstars.muselauncher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * WideLayoutHelper（debug25 旁聊宽布局）纯计算单测：thread 判定复用
 * MuseUrlHelper 口径、factor 公式、布局尺寸与 View 缩放。
 */
public class WideLayoutHelperTest {

    // ---------- thread 判定（与悬浮卡同口径） ----------

    @Test
    public void isRealThreadUrl_realThreadOnly() {
        assertTrue(WideLayoutHelper.isRealThreadUrl(
                "https://muse.ai/thread/aa23d52d-8483-4b7f-b559-b2408673ae06"));
        assertTrue(WideLayoutHelper.isRealThreadUrl("https://muse.ai/thread/abc/"));
        // 新建页、主页、非 muse 页、空/坏入参都不是真实旁聊
        assertFalse(WideLayoutHelper.isRealThreadUrl("https://muse.ai/thread/new"));
        assertFalse(WideLayoutHelper.isRealThreadUrl("https://muse.ai/"));
        assertFalse(WideLayoutHelper.isRealThreadUrl("https://muse.ai/thread/"));
        assertFalse(WideLayoutHelper.isRealThreadUrl("https://muse.ai/thread/abc/extra"));
        assertFalse(WideLayoutHelper.isRealThreadUrl("https://example.com/thread/abc"));
        assertFalse(WideLayoutHelper.isRealThreadUrl(null));
        assertFalse(WideLayoutHelper.isRealThreadUrl(""));
    }

    // ---------- factor 公式 ----------

    @Test
    public void cssWidthNow_dividesByDensity() {
        // 用户机：1080px / 2.625 ≈ 411.4 CSS px
        assertEquals(411.43, WideLayoutHelper.cssWidthNow(1080, 2.625f), 0.01);
        assertEquals(0, WideLayoutHelper.cssWidthNow(0, 2.625f), 0.0);
        assertEquals(0, WideLayoutHelper.cssWidthNow(1080, 0f), 0.0);
        assertEquals(0, WideLayoutHelper.cssWidthNow(-5, 2.0f), 0.0);
    }

    @Test
    public void computeFactor_phoneNeedsBoostTo1280() {
        double f = WideLayoutHelper.computeFactor(1080, 2.625f);
        // 1280 / (1080/2.625) ≈ 3.1111（debug29 回到 debug27 实证口径）
        assertEquals(3.1111, f, 0.001);
        assertTrue(f > 1.0);
    }

    @Test
    public void computeFactor_alreadyWideOrInvalidStaysOne() {
        // CSS 宽恰好 1280（2560px @ density 2）→ 不处理
        assertEquals(1.0, WideLayoutHelper.computeFactor(2560, 2.0f), 0.0);
        // 更宽（平板 3200px @ 2 = 1600 CSS）→ 不处理、绝不缩小
        assertEquals(1.0, WideLayoutHelper.computeFactor(3200, 2.0f), 0.0);
        // 入参非法 → 1.0（不处理）
        assertEquals(1.0, WideLayoutHelper.computeFactor(0, 2.0f), 0.0);
        assertEquals(1.0, WideLayoutHelper.computeFactor(1080, 0f), 0.0);
    }

    // ---------- 布局尺寸 / View 缩放 ----------

    @Test
    public void scaledSize_multipliesAndRounds() {
        double f = WideLayoutHelper.computeFactor(1080, 2.625f);
        assertEquals(3360, WideLayoutHelper.scaledSize(1080, f));
        assertEquals(7467, WideLayoutHelper.scaledSize(2400, f));
        // 放大后 CSS 宽回到目标 1280：scaledW / density ≈ 1280
        assertEquals(1280.0, WideLayoutHelper.scaledSize(1080, f) / 2.625, 1.0);
    }

    @Test
    public void scaledSize_noBoostOrBadBaseUnchanged() {
        assertEquals(1080, WideLayoutHelper.scaledSize(1080, 1.0));
        assertEquals(1080, WideLayoutHelper.scaledSize(1080, 0.5));
        assertEquals(0, WideLayoutHelper.scaledSize(0, 2.0));
    }

    @Test
    public void viewScale_isInverseOfFactor() {
        double f = WideLayoutHelper.computeFactor(1080, 2.625f);
        assertEquals(1.0 / f, WideLayoutHelper.viewScale(f), 0.001);
        // 放大布局再按倒数缩放，视觉尺寸恰好贴回屏幕
        assertEquals(1080.0, WideLayoutHelper.scaledSize(1080, f)
                * WideLayoutHelper.viewScale(f), 1.0);
        assertEquals(1.0f, WideLayoutHelper.viewScale(1.0), 0.0f);
        assertEquals(1.0f, WideLayoutHelper.viewScale(0.5), 0.0f);
    }

    // ---------- debug26：宽布局应用态判据 + 悬浮卡闸门 ----------

    @Test
    public void isWideApplied_scaleClearlyBelowOne() {
        // 用户机应用后 scaleX = 1/3.1111 ≈ 0.321
        double f = WideLayoutHelper.computeFactor(1080, 2.625f);
        assertTrue(WideLayoutHelper.isWideApplied(WideLayoutHelper.viewScale(f)));
        assertTrue(WideLayoutHelper.isWideApplied(0.998f));
        // 恢复态/未应用恒为 1.0；阈值 0.999 本身不算应用
        assertFalse(WideLayoutHelper.isWideApplied(1.0f));
        assertFalse(WideLayoutHelper.isWideApplied(0.999f));
    }

    @Test
    public void shouldHideCard_followsWideStateOnly() {
        assertTrue(WideLayoutHelper.shouldHideCard(true));
        assertFalse(WideLayoutHelper.shouldHideCard(false));
        // 组合口径（refreshThreadStatusCard 闸门的实际入参形态）：
        // 宽布局态 → 卡必隐藏；正常态 → 不强制隐藏、走原有显示逻辑
        assertTrue(WideLayoutHelper.shouldHideCard(
                WideLayoutHelper.isWideApplied(0.321f)));
        assertFalse(WideLayoutHelper.shouldHideCard(
                WideLayoutHelper.isWideApplied(1.0f)));
    }

    // ---------- debug29：布局宽度应用判据（取景放大不干扰） ----------

    @Test
    public void isWideLayoutApplied_explicitPxWidthOnly() {
        // 应用分支写入的明确像素宽（用户机 1080×3.1111 ≈ 3360）
        assertTrue(WideLayoutHelper.isWideLayoutApplied(3360));
        assertTrue(WideLayoutHelper.isWideLayoutApplied(1));
        // MATCH_PARENT(-1) / WRAP_CONTENT(-2) / 未设(0) 都不算应用
        assertFalse(WideLayoutHelper.isWideLayoutApplied(-1));
        assertFalse(WideLayoutHelper.isWideLayoutApplied(-2));
        assertFalse(WideLayoutHelper.isWideLayoutApplied(0));
    }

    // ---------- debug29 面板模式：状态进/出判定 ----------

    @Test
    public void shouldEnterPanelMode_onlyRealThreadAndNotAlreadyIn() {
        String t = "https://muse.ai/thread/aa23d52d-8483-4b7f-b559-b2408673ae06";
        assertTrue(WideLayoutHelper.shouldEnterPanelMode(t, false));
        // 已在面板模式不重复进入
        assertFalse(WideLayoutHelper.shouldEnterPanelMode(t, true));
        // 非真实旁聊（主页/new/外站/空）不进入
        assertFalse(WideLayoutHelper.shouldEnterPanelMode("https://muse.ai/", false));
        assertFalse(WideLayoutHelper.shouldEnterPanelMode("https://muse.ai/thread/new", false));
        assertFalse(WideLayoutHelper.shouldEnterPanelMode(null, false));
    }

    @Test
    public void shouldExitOnUrlChange_onlyWhenThreadChanges() {
        String tid = "aa23d52d-8483-4b7f-b559-b2408673ae06";
        String same = "https://muse.ai/thread/" + tid;
        // 同旁聊（含带 query 的同路径）不退出
        assertFalse(WideLayoutHelper.shouldExitOnUrlChange(tid, same));
        assertFalse(WideLayoutHelper.shouldExitOnUrlChange(tid, same + "?from=panel"));
        // 跳到别的旁聊 / 回主页 / 新建页 / 外站 → 退出
        assertTrue(WideLayoutHelper.shouldExitOnUrlChange(tid,
                "https://muse.ai/thread/bb34e52d-8483-4b7f-b559-b2408673ae06"));
        assertTrue(WideLayoutHelper.shouldExitOnUrlChange(tid, "https://muse.ai/"));
        assertTrue(WideLayoutHelper.shouldExitOnUrlChange(tid, "https://muse.ai/thread/new"));
        assertTrue(WideLayoutHelper.shouldExitOnUrlChange(tid, "https://example.com/"));
        assertTrue(WideLayoutHelper.shouldExitOnUrlChange(tid, null));
        // 没有进入时的 threadId（异常态）不误退
        assertFalse(WideLayoutHelper.shouldExitOnUrlChange(null, "https://muse.ai/"));
        assertFalse(WideLayoutHelper.shouldExitOnUrlChange("", "https://muse.ai/"));
    }

    // ---------- debug29 取景放大：缩放/平移换算 ----------

    @Test
    public void frameScale_panelAboutScreenWidthIsNearOne() {
        double f = WideLayoutHelper.computeFactor(1080, 2.625f); // ≈3.1111
        double screenCss = WideLayoutHelper.cssWidthNow(1080, 2.625f); // ≈411.43
        // 面板宽 400 CSS px（官方 App 全屏面板在桌面布局里的边栏宽度量级）
        // → scale2 = 411.43/400 ≈ 1.029，接近 1:1 原大
        assertEquals(411.43 / 400, WideLayoutHelper.frameScale(400, screenCss, f), 0.001);
    }

    @Test
    public void frameScale_clampsBothEnds() {
        double f = WideLayoutHelper.computeFactor(1080, 2.625f);
        double screenCss = WideLayoutHelper.cssWidthNow(1080, 2.625f);
        // 面板很窄（200）→ 原始 2.057 过放，钳到上限 1.6
        assertEquals(1.6, WideLayoutHelper.frameScale(200, screenCss, f), 0.0);
        assertEquals(WideLayoutHelper.FRAME_SCALE_MAX,
                WideLayoutHelper.frameScale(200, screenCss, f), 0.0);
        // 面板比布局还宽（2000 > 1280）→ 原始 0.206，钳到下限 1/factor（不比宽布局更小）
        assertEquals(1.0 / f, WideLayoutHelper.frameScale(2000, screenCss, f), 0.0001);
        // 入参非法 → 退回宽布局缩放本身
        assertEquals(1.0 / f, WideLayoutHelper.frameScale(0, screenCss, f), 0.0001);
        assertEquals(1.0 / f, WideLayoutHelper.frameScale(400, 0, f), 0.0001);
    }

    @Test
    public void frameTranslation_alignsPanelEdgeToScreenOrigin() {
        double f = WideLayoutHelper.computeFactor(1080, 2.625f);
        double screenCss = WideLayoutHelper.cssWidthNow(1080, 2.625f);
        double s = WideLayoutHelper.frameScale(400, screenCss, f);
        float density = 2.625f;
        // 右侧边栏面板：left=880, top=100（1280 布局口径）
        float tx = WideLayoutHelper.frameTranslation(880, s, density);
        float ty = WideLayoutHelper.frameTranslation(100, s, density);
        // 换算自检：屏幕坐标 = CSS坐标 × density × scale + translation
        // 左缘 → 0、上缘 → 0、右缘 → 恰好屏幕物理宽 1080
        assertEquals(0.0, 880 * density * s + tx, 0.5);
        assertEquals(0.0, 100 * density * s + ty, 0.5);
        assertEquals(1080.0, (880 + 400) * density * s + tx, 0.5);
        // 已知数值：tx ≈ -2376、ty ≈ -270
        assertEquals(-2376.0, tx, 1.0);
        assertEquals(-270.0, ty, 1.0);
        // density 非法 → 不平移
        assertEquals(0f, WideLayoutHelper.frameTranslation(880, s, 0f), 0.0f);
    }

    // ---------- debug32 取景自校正：并集 rect + 重取景判定 ----------

    @Test
    public void frameRectUnion_tabInsideWithHeaderRoomKeepsPanel() {
        // 真机形态：panel 920,0 360x3120，首个页签在 944,220——
        // tabT-panelT=220 恰为头部预留，上缘不推高、并集=panel 本身
        WideLayoutHelper.FrameRect fr = WideLayoutHelper.frameRectUnion(
                920, 0, 360, 3120, 5, 944, 220, 62, 48);
        assertEquals(920, fr.l);
        assertEquals(0, fr.t);
        assertEquals(360, fr.w);
        assertEquals(3120, fr.h);
    }

    @Test
    public void frameRectUnion_tabAbovePanelExtendsTopWithReserve() {
        // 页签在 panel rect 上方（panel 只框到列表）：上缘抬到
        // tabT-预留，把头像+名字一并框进来
        WideLayoutHelper.FrameRect fr = WideLayoutHelper.frameRectUnion(
                920, 300, 360, 900, 5, 944, 80, 62, 48);
        assertEquals(920, fr.l);
        assertEquals(80 - WideLayoutHelper.FRAME_HEADER_RESERVE_CSS, fr.t);
        assertEquals(360, fr.w);
        assertEquals(1200 - fr.t, fr.h);
    }

    @Test
    public void frameRectUnion_tabLeftOfPanelExtendsLeft() {
        // 页签栏在 panel 左侧（桌面两栏形态）：左缘取页签、宽取并集
        WideLayoutHelper.FrameRect fr = WideLayoutHelper.frameRectUnion(
                920, 0, 360, 900, 5, 700, 220, 62, 48);
        assertEquals(700, fr.l);
        assertEquals(0, fr.t);
        assertEquals(1280 - 700, fr.w);
        assertEquals(900, fr.h);
    }

    @Test
    public void frameRectUnion_noTabOrFarTabKeepsPanel() {
        // 无页签 / 页签无效 → panel 原样
        WideLayoutHelper.FrameRect fr = WideLayoutHelper.frameRectUnion(
                920, 0, 360, 900, 0, 0, 0, 0, 0);
        assertEquals(920, fr.l);
        assertEquals(360, fr.w);
        // 页签离面板太远（左侧隔 >360，疑似误认聊天内容）→ 不并入
        fr = WideLayoutHelper.frameRectUnion(920, 0, 360, 900, 5, 100, 220, 62, 48);
        assertEquals(920, fr.l);
        assertEquals(360, fr.w);
        // 页签在面板上方太远（隔 >480）→ 不并入
        fr = WideLayoutHelper.frameRectUnion(920, 900, 360, 900, 5, 944, 100, 62, 48);
        assertEquals(900, fr.t);
        assertEquals(900, fr.h);
    }

    @Test
    public void shouldReframe_firstAlwaysThenOnlyOnRealChange() {
        WideLayoutHelper.FrameRect fr = new WideLayoutHelper.FrameRect(920, 0, 360, 3120);
        // 首次必取景
        assertTrue(WideLayoutHelper.shouldReframe(0,
                0, 0, 0, 0, 0, 0, 0, 0, 0, fr, 5, 944, 220, 62, 48));
        // 无变化 / 小抖动（≤4）不重取
        assertFalse(WideLayoutHelper.shouldReframe(1,
                920, 0, 360, 3120, 5, 944, 220, 62, 48, fr, 5, 946, 222, 62, 48));
        // rect 变化超阈值（动画结束落位）→ 重取
        WideLayoutHelper.FrameRect moved = new WideLayoutHelper.FrameRect(880, 0, 400, 3120);
        assertTrue(WideLayoutHelper.shouldReframe(1,
                920, 0, 360, 3120, 5, 944, 220, 62, 48, moved, 5, 944, 220, 62, 48));
        // 页签数变化（头部迟到渲染，0→5）→ 重取
        assertTrue(WideLayoutHelper.shouldReframe(1,
                920, 0, 360, 3120, 0, 0, 0, 0, 0, fr, 5, 944, 220, 62, 48));
        // 页签落在上次取景框之外（左侧）→ 重取
        assertTrue(WideLayoutHelper.shouldReframe(1,
                920, 0, 360, 3120, 5, 944, 220, 62, 48, fr, 5, 700, 220, 62, 48));
        // 达到次数上限 → 不再重取（防抖动循环）
        assertFalse(WideLayoutHelper.shouldReframe(WideLayoutHelper.FRAME_MAX_COUNT,
                920, 0, 360, 3120, 5, 944, 220, 62, 48, moved, 5, 944, 220, 62, 48));
    }

    // ---------- debug26：文字缩放应用/恢复 ----------

    @Test
    public void textZoom_wideBoostsTo150AndNormalRestores100() {
        assertEquals(150, WideLayoutHelper.TEXT_ZOOM_WIDE);
        assertEquals(100, WideLayoutHelper.TEXT_ZOOM_NORMAL);
        // updateWideLayout 应用分支 / 恢复分支的取值
        assertEquals(WideLayoutHelper.TEXT_ZOOM_WIDE, WideLayoutHelper.textZoomFor(true));
        assertEquals(WideLayoutHelper.TEXT_ZOOM_NORMAL, WideLayoutHelper.textZoomFor(false));
    }
}
