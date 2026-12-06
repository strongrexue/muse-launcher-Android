package com.seekstars.muselauncher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import org.junit.Assume;
import org.junit.Test;

/**
 * FullSpoofProbe 的接线断言：组合伪装（桌面 UA + EnvSpoof 三项 + userAgentData）
 * 只能真机验，这里锁住关键件不被误删或改名——按钮文案、UAD 脚本的规格值
 * （brands/mobile/platform/高熵值/toJSON）、组合脚本必须是 EnvSpoof 脚本
 * 原样打头拼接（防另抄一份漂移副本）、模式行/OFF 行格式、扫描延时，以及
 * MainActivity 侧的组合调度接线（三探针互斥字面量、按钮创建、Client 挂点）。
 * MainActivity 接线断言直接读源码文件，找不到文件时 Assume 跳过（不误报失败）。
 */
public class FullSpoofProbeTest {

    @Test
    public void buttonText_isSpecLiteral() {
        assertEquals("测全伪装", FullSpoofProbe.BUTTON_TEXT);
    }

    @Test
    public void offLine_andScanDelay_literals() {
        assertEquals("全伪装探针 OFF 已恢复", FullSpoofProbe.OFF_LINE);
        assertEquals(2500L, FullSpoofProbe.SCAN_DELAY_MS);
    }

    @Test
    public void uadScript_isIdempotentAndRecordsResult() {
        String s = FullSpoofProbe.UAD_SCRIPT;
        assertTrue(s.startsWith("(function(){try{"));
        assertTrue(s.contains("__museFullSpoofUadInstalled"));
        assertTrue(s.contains("window.__museFullSpoof={uad:ok}"));
        // 成败同时回写进 EnvSpoof 的结果对象，模式行两处都读得到
        assertTrue(s.contains("window.__museEnvSpoof.uad=ok"));
        assertTrue(s.endsWith("})()"));
    }

    @Test
    public void uadScript_spoofsSpecValues() {
        String s = FullSpoofProbe.UAD_SCRIPT;
        assertTrue(s.contains("Object.defineProperty(navigator,'userAgentData'"));
        assertTrue(s.contains("get:function(){return uad;}"));
        // brands：Chromium 143 + Google Chrome 143
        assertTrue(s.contains("{brand:'Chromium',version:'143'}"));
        assertTrue(s.contains("{brand:'Google Chrome',version:'143'}"));
        assertTrue(s.contains("mobile:false"));
        assertTrue(s.contains("platform:'Windows'"));
        // getHighEntropyValues 返回桌面高熵值的 Promise
        assertTrue(s.contains("getHighEntropyValues:function(){return Promise.resolve({"));
        assertTrue(s.contains("architecture:'x86'"));
        assertTrue(s.contains("bitness:'64'"));
        assertTrue(s.contains("model:''"));
        assertTrue(s.contains("platformVersion:'10.0.0'"));
        assertTrue(s.contains("toJSON:function(){return {};}"));
        // 装完当场回读 platform/mobile 验证，不是无条件报真
        assertTrue(s.contains("v.platform==='Windows'&&v.mobile===false"));
    }

    @Test
    public void combinedScript_isEnvSpoofPlusUadNoDriftCopy() {
        // 组合脚本必须由 EnvSpoof 原脚本常量拼接而成，禁止另写一份漂移副本；
        // 两段之间以分号分隔（直接相邻会被解析成函数调用链而抛错，冒烟实测）
        assertEquals(EnvSpoofProbe.SPOOF_SCRIPT + ";" + FullSpoofProbe.UAD_SCRIPT,
                FullSpoofProbe.COMBINED_SCRIPT);
        assertTrue(FullSpoofProbe.COMBINED_SCRIPT.startsWith(EnvSpoofProbe.SPOOF_SCRIPT));
        assertTrue(FullSpoofProbe.COMBINED_SCRIPT.contains("__museEnvSpoofInstalled"));
        assertTrue(FullSpoofProbe.COMBINED_SCRIPT.contains("__museFullSpoofUadInstalled"));
    }

    @Test
    public void modeScript_readsBackAllSignals() {
        String s = FullSpoofProbe.MODE_SCRIPT;
        assertTrue(s.startsWith("(function(){try{"));
        // UA 只回读前 60 字
        assertTrue(s.contains("navigator.userAgent"));
        assertTrue(s.contains("substring(0,60)"));
        assertTrue(s.contains("window.innerWidth"));
        assertTrue(s.contains("window.matchMedia('(min-width: 768px)').matches"));
        assertTrue(s.contains("navigator.maxTouchPoints"));
        // uad 回读 platform/mobile，spoof 回读四项成败（含 uad）
        assertTrue(s.contains("navigator.userAgentData"));
        assertTrue(s.contains("String(u.platform)+'/'+String(u.mobile)"));
        assertTrue(s.contains("window.__museFullSpoof"));
        assertTrue(s.contains("uad:'+!!(fu&&fu.uad)"));
        assertTrue(s.contains("ua="));
        assertTrue(s.contains("iw="));
        assertTrue(s.contains("mq768="));
        assertTrue(s.contains("mtp="));
        assertTrue(s.contains("uad="));
        assertTrue(s.contains("spoof="));
        assertTrue(s.contains("probe-error: "));
        assertTrue(s.endsWith("})()"));
    }

    @Test
    public void formatModeLine_composesSpecFormat() {
        assertEquals("全伪装探针 ON ua=Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
                        + "AppleWebKit/537.3 iw=1280 mq768=true mtp=0 uad=Windows/false "
                        + "spoof=iw:true,mq:true,mtp:true,uad:true",
                FullSpoofProbe.formatModeLine(
                        "ua=Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.3\n"
                                + "iw=1280\nmq768=true\nmtp=0\nuad=Windows/false\n"
                                + "spoof=iw:true,mq:true,mtp:true,uad:true"));
    }

    @Test
    public void formatModeLine_toleratesMissingReadback() {
        assertEquals("全伪装探针 ON ua=? iw=? mq768=? mtp=? uad=? spoof=?",
                FullSpoofProbe.formatModeLine(null));
        String err = FullSpoofProbe.formatModeLine("probe-error: boom");
        assertTrue(err.contains("ua=?"));
        assertTrue(err.contains("uad=?"));
        assertTrue(err.contains("spoof=?"));
    }

    /**
     * MainActivity 组合调度接线：第六钮创建、与三探针互斥的字面量（三处
     * 「开其它探针前先关全伪装」+ 本探针 toggle 里关其余三探针）、组合脚本
     * 注册、Client 两处挂点。读不到源码文件时跳过（测试工作目录不在 app/ 时）。
     */
    @Test
    public void mainActivityWiring_combinationAndMutualExclusion() throws Exception {
        String src = readMainActivitySource();
        Assume.assumeTrue("MainActivity.java 源码不在预期路径，跳过接线断言", src != null);
        // 第六钮创建 + 点击走 toggle
        assertTrue(src.contains("if (BuildConfig.DIAG) setupDiagFullSpoofButton();"));
        assertTrue(src.contains("btn.setOnClickListener(v -> toggleFullSpoofProbe());"));
        // 互斥：其余三探针的 toggle 里各有一处「先关全伪装」
        assertEquals(3, countOccurrences(src,
                "if (fullSpoofProbeOn) stopFullSpoofProbe();"));
        // 本探针 toggle 里关其余三探针
        assertTrue(src.contains("if (desktopProbeOn) stopDesktopModeProbe();"));
        assertTrue(src.contains("if (wideViewportProbeOn) stopWideViewportProbe();"));
        assertTrue(src.contains("if (envSpoofProbeOn) stopEnvSpoofProbe();"));
        // 组合脚本经 document-start 注册，UA 复用 DesktopModeProbe 的桌面 UA
        assertTrue(src.contains("FullSpoofProbe.COMBINED_SCRIPT"));
        assertTrue(src.contains("DesktopModeProbe.DESKTOP_UA"));
        // Client 挂点：回退注入（onPageStarted）+ 自动扫描（onPageFinished）
        assertTrue(src.contains("maybeInjectFullSpoofFallback(view);"));
        assertTrue(src.contains("maybeRunFullSpoofProbeScan(view);"));
    }

    private static int countOccurrences(String haystack, String needle) {
        int count = 0;
        int idx = 0;
        while ((idx = haystack.indexOf(needle, idx)) >= 0) {
            count++;
            idx += needle.length();
        }
        return count;
    }

    private static String readMainActivitySource() {
        String[] candidates = {
                // 测试线的工作目录是 app/（见 run_tests.sh）
                "src/main/java/com/seekstars/muselauncher/MainActivity.java",
                // 兜底：工作目录在仓库根时
                "app/src/main/java/com/seekstars/muselauncher/MainActivity.java",
        };
        for (String path : candidates) {
            try {
                File f = new File(path);
                if (f.isFile()) {
                    return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
                }
            } catch (Exception ignored) {
            }
        }
        return null;
    }
}
