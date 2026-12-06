package com.seekstars.muselauncher;

import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * CharmHarvestHelper 的接线断言：采集脚本只能真机/冒烟验，这里锁住关键
 * 片段（桥名与方法、原生卡定位、blob 候选收集、只读观察口径）不被误删。
 */
public class CharmHarvestHelperTest {

    @Test
    public void startScript_installsAndStarts() {
        String s = CharmHarvestHelper.buildStartScript();
        assertTrue(s.contains("window.__museCharmHarvest"));
        assertTrue(s.contains("version: VERSION"));
        assertTrue(s.contains("__museCharmHarvest.start()"));
        assertTrue(CharmHarvestHelper.buildStopScript().contains("__museCharmHarvest.stop()"));
    }

    @Test
    public void script_reportsThroughCharmBridge() {
        String s = CharmHarvestHelper.buildStartScript();
        assertTrue(s.contains("window.MuseCharm"));
        assertTrue(s.contains("MuseCharm.onHarvest"));
        assertTrue(s.contains("__museCharm = true"));
        assertTrue(s.contains("kind = 'harvest'"));
        assertTrue(s.contains("nativeCard: true"));
    }

    @Test
    public void script_findsNativeCardAndCharmMedia() {
        String s = CharmHarvestHelper.buildStartScript();
        assertTrue(s.contains("status-avatar"));
        assertTrue(s.contains("hatch-muse-charm-media"));
        assertTrue(s.contains("currentSrc"));
        assertTrue(s.contains("poster"));
        // 状态词表与宿主挑选口径同源（空闲/努力工作）；长词在前保证整词命中
        assertTrue(s.contains("努力工作中|空闲中|努力工作|工作中"));
    }

    @Test
    public void script_collectsResourceCandidatesOnlyForBlobOrEmptySrc() {
        String s = CharmHarvestHelper.buildStartScript();
        assertTrue(s.contains("getEntriesByType('resource')"));
        assertTrue(s.contains("mp4|webm"));
        assertTrue(s.contains("src.indexOf('blob:') === 0"));
        assertTrue(s.contains("out.length < 5"));
    }

    @Test
    public void script_isReadOnlyObserver() {
        String s = CharmHarvestHelper.buildStartScript();
        assertTrue(s.contains("new MutationObserver"));
        assertTrue(s.contains("attributeFilter: ['src', 'poster', 'class']"));
        // 只读红线：不得出现改页面 DOM/样式的 API
        assertTrue(!s.contains("innerHTML"));
        assertTrue(!s.contains("appendChild"));
        assertTrue(!s.contains("removeChild"));
        assertTrue(!s.contains(".style."));
    }
}
