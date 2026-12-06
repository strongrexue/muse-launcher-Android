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
        // 1280 / (1080/2.625) ≈ 3.1111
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
