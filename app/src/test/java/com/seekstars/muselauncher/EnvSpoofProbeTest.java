package com.seekstars.muselauncher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * EnvSpoofProbe 的接线断言：伪装脚本 / 模式行格式只能真机验，这里锁住关键
 * 字面量（按钮文案、目标宽度、伪装脚本三项与规则串、模式行/OFF 行、扫描
 * 延时、源规则）不被误删或改名。注册挂点与扫描调度在 MainActivity，
 * 其正确性由编译与真机诊断验。
 */
public class EnvSpoofProbeTest {

    @Test
    public void buttonText_isSpecLiteral() {
        assertEquals("测环境伪装", EnvSpoofProbe.BUTTON_TEXT);
    }

    @Test
    public void targetWidth_is1280AndEmbeddedInScript() {
        assertEquals(1280, EnvSpoofProbe.TARGET_WIDTH);
        // 目标宽度必须真的拼进伪装脚本，而不是只写在常量里没用上
        assertTrue(EnvSpoofProbe.SPOOF_SCRIPT.contains("1280"));
        assertTrue(EnvSpoofProbe.SPOOF_SCRIPT.contains("var W=1280"));
    }

    @Test
    public void originRule_isMuseAiOnly() {
        assertEquals("https://muse.ai", EnvSpoofProbe.ORIGIN_RULE);
    }

    @Test
    public void spoofScript_isIdempotentAndRecordsResults() {
        String s = EnvSpoofProbe.SPOOF_SCRIPT;
        assertTrue(s.startsWith("(function(){try{"));
        assertTrue(s.contains("__museEnvSpoofInstalled"));
        assertTrue(s.contains("window.__museEnvSpoof=res"));
        assertTrue(s.contains("iw:false,mq:false,mtp:false"));
        assertTrue(s.endsWith("})()"));
    }

    @Test
    public void spoofScript_spoofsInnerWidthWithVerifiedGetter() {
        String s = EnvSpoofProbe.SPOOF_SCRIPT;
        assertTrue(s.contains("Object.defineProperty(window,'innerWidth'"));
        assertTrue(s.contains("get:function(){return W;}"));
        assertTrue(s.contains("res.iw=(window.innerWidth===W)"));
    }

    @Test
    public void spoofScript_spoofsMaxTouchPointsWithVerifiedGetter() {
        String s = EnvSpoofProbe.SPOOF_SCRIPT;
        assertTrue(s.contains("Object.defineProperty(navigator,'maxTouchPoints'"));
        assertTrue(s.contains("get:function(){return 0;}"));
        assertTrue(s.contains("res.mtp=(navigator.maxTouchPoints===0)"));
    }

    @Test
    public void spoofScript_wrapsMatchMediaWithSpecRules() {
        String s = EnvSpoofProbe.SPOOF_SCRIPT;
        assertTrue(s.contains("window.matchMedia=function(q)"));
        // 规则串：pointer / hover 四向 + min-width / max-width 阈值判定
        assertTrue(s.contains("pointer:fine"));
        assertTrue(s.contains("pointer:coarse"));
        assertTrue(s.contains("hover:hover"));
        assertTrue(s.contains("hover:none"));
        assertTrue(s.contains("/min-width:([0-9.]+)px/"));
        assertTrue(s.contains("/max-width:([0-9.]+)px/"));
        assertTrue(s.contains("parseFloat(m[1])<=W"));
        assertTrue(s.contains("parseFloat(m[1])<W?false:null"));
        // 判不了的查询委托原生，且成败用引用比对验证，不是无条件报真
        assertTrue(s.contains("nativeMq?nativeMq(q):fakeMql(q,false)"));
        assertTrue(s.contains("res.mq=(window.matchMedia!==origMq)"));
        assertFalse(s.contains("res.mq=true"));
    }

    @Test
    public void spoofScript_fakeMqlHasListenerSurface() {
        String s = EnvSpoofProbe.SPOOF_SCRIPT;
        assertTrue(s.contains("function fakeMql(q,matches)"));
        assertTrue(s.contains("media:String(q)"));
        assertTrue(s.contains("matches:!!matches"));
        assertTrue(s.contains("onchange:null"));
        assertTrue(s.contains("addEventListener:function"));
        assertTrue(s.contains("removeEventListener:function"));
        assertTrue(s.contains("addListener:function"));
        assertTrue(s.contains("removeListener:function"));
        assertTrue(s.contains("dispatchEvent:function"));
    }

    @Test
    public void modeScript_readsBackAllSignals() {
        String s = EnvSpoofProbe.MODE_SCRIPT;
        assertTrue(s.startsWith("(function(){try{"));
        assertTrue(s.contains("window.__museEnvSpoof"));
        assertTrue(s.contains("iw:'+!!sp.iw+',mq:'+!!sp.mq+',mtp:'+!!sp.mtp"));
        assertTrue(s.contains("window.matchMedia('(min-width: 768px)').matches"));
        assertTrue(s.contains("navigator.maxTouchPoints"));
        assertTrue(s.contains("iw="));
        assertTrue(s.contains("mq768="));
        assertTrue(s.contains("mtp="));
        assertTrue(s.contains("spoof="));
        assertTrue(s.contains("probe-error: "));
        assertTrue(s.endsWith("})()"));
    }

    @Test
    public void formatModeLine_composesSpecFormat() {
        assertEquals("环境伪装探针 ON iw=1280 mq768=true mtp=0 spoof=iw:true,mq:true,mtp:true",
                EnvSpoofProbe.formatModeLine(
                        "iw=1280\nmq768=true\nmtp=0\nspoof=iw:true,mq:true,mtp:true"));
    }

    @Test
    public void formatModeLine_toleratesMissingReadback() {
        assertEquals("环境伪装探针 ON iw=? mq768=? mtp=? spoof=?",
                EnvSpoofProbe.formatModeLine(null));
        String err = EnvSpoofProbe.formatModeLine("probe-error: boom");
        assertTrue(err.contains("iw=?"));
        assertTrue(err.contains("spoof=?"));
    }

    @Test
    public void offLine_andScanDelay_literals() {
        assertEquals("环境伪装探针 OFF 已恢复", EnvSpoofProbe.OFF_LINE);
        assertEquals(2500L, EnvSpoofProbe.SCAN_DELAY_MS);
    }
}
