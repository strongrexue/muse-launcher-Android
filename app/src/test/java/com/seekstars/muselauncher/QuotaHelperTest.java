package com.seekstars.muselauncher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

/**
 * 额度解析（muse2api 设置对话框 Usage 一节的三语文本规则）与探针脚本形状测试。
 * 英文夹具即 muse2api dom.py 注释中记录的真实对话框文本结构。
 */
public class QuotaHelperTest {

    private static final String EN_DIALOG =
            "Settings\n"
                    + "General\n"
                    + "Usage\n"
                    + "Free plan\n"
                    + "Weekly limit resets on Sep 30\n"
                    + "1% used\n"
                    + "Additional tokens\n"
                    + "Never expires\n"
                    + "0% used (2B tokens left)\n"
                    + "Language\n"
                    + "English\n";

    private static final String ZH_DIALOG =
            "设置\n"
                    + "通用\n"
                    + "用量\n"
                    + "免费计划\n"
                    + "每周上限将于 9月30日 重置\n"
                    + "已用 37%\n"
                    + "额外代币\n"
                    + "永不过期\n"
                    + "已用 12%（剩余 31B 代币）\n"
                    + "语言\n"
                    + "简体中文\n";

    @Test
    public void parseEnglishDialog() {
        QuotaHelper.Snapshot s = QuotaHelper.parseUsageText(EN_DIALOG);
        assertTrue(s.found);
        assertEquals("Free plan", s.plan);
        assertEquals(1, s.weeklyUsedPct, 0.001);
        assertEquals("Sep 30", s.resetsAt);
        assertEquals(0, s.extraUsedPct, 0.001);
        assertEquals("2B tokens left", s.extraLeft);
    }

    @Test
    public void parseChineseDialog() {
        QuotaHelper.Snapshot s = QuotaHelper.parseUsageText(ZH_DIALOG);
        assertTrue(s.found);
        assertEquals("免费计划", s.plan);
        assertEquals(37, s.weeklyUsedPct, 0.001);
        assertEquals("9月30日", s.resetsAt);
        assertEquals(12, s.extraUsedPct, 0.001);
        assertEquals("剩余 31B 代币", s.extraLeft);
    }

    @Test
    public void parseWithoutExtraSection() {
        QuotaHelper.Snapshot s = QuotaHelper.parseUsageText(
                "Usage\nPower plan\nWeekly limit resets on Oct 5\n62% used\nLanguage\n");
        assertTrue(s.found);
        assertEquals("Power plan", s.plan);
        assertEquals(62, s.weeklyUsedPct, 0.001);
        assertEquals("Oct 5", s.resetsAt);
        assertEquals(QuotaHelper.UNKNOWN, s.extraUsedPct, 0.001);
        assertNull(s.extraLeft);
    }

    @Test
    public void parseExtraOnlyIsNotAReading() {
        // 只有永久额度百分比、没有周百分比：按 muse2api 口径不算一次成功读取
        QuotaHelper.Snapshot s = QuotaHelper.parseUsageText(
                "Usage\nFree plan\nAdditional tokens\nNever expires\n"
                        + "5% used (3B tokens left)\nLanguage\n");
        assertFalse(s.found);
        assertEquals(QuotaHelper.UNKNOWN, s.weeklyUsedPct, 0.001);
        assertEquals(5, s.extraUsedPct, 0.001);
        assertEquals("3B tokens left", s.extraLeft);
    }

    @Test
    public void parseNoUsageSection() {
        QuotaHelper.Snapshot s = QuotaHelper.parseUsageText(
                "Settings\nGeneral\nProfile\nLanguage\n");
        assertFalse(s.found);
        assertEquals(QuotaHelper.UNKNOWN, s.weeklyUsedPct, 0.001);
        assertNull(s.plan);
    }

    @Test
    public void parseOutOfRangePctRejected() {
        QuotaHelper.Snapshot s = QuotaHelper.parseUsageText(
                "Usage\nFree plan\n137% used\nLanguage\n");
        assertFalse(s.found);
        assertEquals(QuotaHelper.UNKNOWN, s.weeklyUsedPct, 0.001);
    }

    @Test
    public void parseEmptyAndNull() {
        assertFalse(QuotaHelper.parseUsageText("").found);
        assertFalse(QuotaHelper.parseUsageText(null).found);
    }

    @Test
    public void clampPctBounds() {
        assertEquals(62.4, QuotaHelper.clampPct(62.4), 0.001);
        assertEquals(0, QuotaHelper.clampPct(0), 0.001);
        assertEquals(100, QuotaHelper.clampPct(100), 0.001);
        assertEquals(100, QuotaHelper.clampPct(137), 0.001);
        // 未知哨兵（负数）原样透传，供 UI 判空
        assertEquals(QuotaHelper.UNKNOWN, QuotaHelper.clampPct(QuotaHelper.UNKNOWN), 0.001);
    }

    @Test
    public void parseBridgePayloadRoundTrip() throws Exception {
        JSONObject payload = new JSONObject();
        payload.put("text", EN_DIALOG);
        QuotaHelper.Snapshot s = QuotaHelper.parseBridgePayload(payload.toString());
        assertTrue(s.found);
        assertEquals(1, s.weeklyUsedPct, 0.001);
        assertEquals(0, s.extraUsedPct, 0.001);
    }

    @Test
    public void parseBridgePayloadGarbage() {
        assertFalse(QuotaHelper.parseBridgePayload(null).found);
        assertFalse(QuotaHelper.parseBridgePayload("").found);
        assertFalse(QuotaHelper.parseBridgePayload("not json").found);
        assertFalse(QuotaHelper.parseBridgePayload("{\"text\":\"\"}").found);
        assertFalse(QuotaHelper.parseBridgePayload("{\"other\":1}").found);
    }

    @Test
    public void probeScriptShape() {
        String js = QuotaHelper.buildProbeScript();
        // 入口：dock 的 more 按钮（与 muse2api 相同的 data-testid）
        assertTrue(js.contains("[data-testid=\"hatch-dock-more\"]"));
        // 菜单项与对话框读取
        assertTrue(js.contains("[role=\"menuitem\"]"));
        assertTrue(js.contains("[role=\"dialog\"]"));
        // 结果经 MuseQuota 桥回传
        assertTrue(js.contains("window.MuseQuota.onQuotaResult"));
        // 重入保护与兜底回报
        assertTrue(js.contains("__museQuotaProbe"));
        assertTrue(js.contains("25000"));
    }
}
