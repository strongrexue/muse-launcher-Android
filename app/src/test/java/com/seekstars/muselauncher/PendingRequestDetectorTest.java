package com.seekstars.muselauncher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

/** 待确认请求检测：结果解析（双层编码/去重/截断）与选项文本匹配口径 */
public class PendingRequestDetectorTest {

    /** 把脚本返回的 JSON 按 evaluateJavascript 回调的编码方式包一层（JSON 字符串字面量） */
    private static String wrapAsCallbackValue(String json) {
        return "\"" + json.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    private static final String SAMPLE_JSON =
            "{\"requests\":["
                    + "{\"question\":\"要继续吗？\",\"options\":[\"继续\",\"停一下\"],\"kind\":\"options\"},"
                    + "{\"question\":\"批准请求\",\"options\":[\"允许\",\"拒绝\"],\"kind\":\"approval\"}"
                    + "]}";

    @Test
    public void parse_doubleEncodedCallbackValue() {
        List<PendingRequestDetector.PendingRequest> list =
                PendingRequestDetector.parseResult(wrapAsCallbackValue(SAMPLE_JSON));
        assertEquals(2, list.size());
        assertEquals("要继续吗？", list.get(0).question);
        assertEquals(Arrays.asList("继续", "停一下"), list.get(0).options);
        assertEquals(PendingRequestDetector.KIND_OPTIONS, list.get(0).kind);
        assertEquals(PendingRequestDetector.KIND_APPROVAL, list.get(1).kind);
    }

    @Test
    public void parse_bareJsonAlsoAccepted() {
        List<PendingRequestDetector.PendingRequest> list =
                PendingRequestDetector.parseResult(SAMPLE_JSON);
        assertEquals(2, list.size());
    }

    @Test
    public void parse_nullAndGarbageAreEmpty() {
        assertTrue(PendingRequestDetector.parseResult(null).isEmpty());
        assertTrue(PendingRequestDetector.parseResult("null").isEmpty());
        assertTrue(PendingRequestDetector.parseResult("").isEmpty());
        assertTrue(PendingRequestDetector.parseResult("\"not json\"").isEmpty());
        assertTrue(PendingRequestDetector.parseResult("{\"requests\":[]}").isEmpty());
    }

    @Test
    public void parse_dedupesAndSkipsEmptyOptions() {
        String json = "{\"requests\":["
                + "{\"question\":\"Q\",\"options\":[\"A\",\"B\"],\"kind\":\"options\"},"
                + "{\"question\":\"Q\",\"options\":[\"A\",\"B\"],\"kind\":\"options\"},"
                + "{\"question\":\"Q2\",\"options\":[],\"kind\":\"options\"},"
                + "{\"question\":\"Q3\",\"options\":[\"  \"],\"kind\":\"options\"}"
                + "]}";
        List<PendingRequestDetector.PendingRequest> list =
                PendingRequestDetector.parseResult(wrapAsCallbackValue(json));
        assertEquals(1, list.size());
        assertEquals("Q", list.get(0).question);
    }

    @Test
    public void parse_normalizesWhitespace() {
        String json = "{\"requests\":[{\"question\":\"  多  词  问题 \","
                + "\"options\":[\" 选项  一 \"],\"kind\":\"options\"}]}";
        List<PendingRequestDetector.PendingRequest> list =
                PendingRequestDetector.parseResult(wrapAsCallbackValue(json));
        assertEquals(1, list.size());
        assertEquals("多 词 问题", list.get(0).question);
        assertEquals("选项 一", list.get(0).options.get(0));
    }

    @Test
    public void parse_capsAtMaxRequests() {
        StringBuilder sb = new StringBuilder("{\"requests\":[");
        for (int i = 0; i < PendingRequestDetector.MAX_REQUESTS + 3; i++) {
            if (i > 0) sb.append(',');
            sb.append("{\"question\":\"Q").append(i)
                    .append("\",\"options\":[\"A\",\"B\"],\"kind\":\"options\"}");
        }
        sb.append("]}");
        List<PendingRequestDetector.PendingRequest> list =
                PendingRequestDetector.parseResult(wrapAsCallbackValue(sb.toString()));
        assertEquals(PendingRequestDetector.MAX_REQUESTS, list.size());
    }

    @Test
    public void findOptionIndex_exactThenCaseInsensitive() {
        PendingRequestDetector.PendingRequest req = new PendingRequestDetector.PendingRequest(
                "q", Arrays.asList("Yes, do it", "停一下"), PendingRequestDetector.KIND_OPTIONS);
        assertEquals(1, PendingRequestDetector.findOptionIndex(req, "停一下"));
        assertEquals(0, PendingRequestDetector.findOptionIndex(req, "  Yes,  do it "));
        assertEquals(0, PendingRequestDetector.findOptionIndex(req, "yes, do it"));
        assertEquals(-1, PendingRequestDetector.findOptionIndex(req, "不存在的选项"));
        assertEquals(-1, PendingRequestDetector.findOptionIndex(req, ""));
        assertEquals(-1, PendingRequestDetector.findOptionIndex(null, "x"));
    }

    @Test
    public void scripts_embedCoreAndArguments() {
        String detect = PendingRequestDetector.buildDetectScript();
        assertTrue(detect.contains("detectAll()"));
        assertTrue(detect.contains("APPROVAL_CARD_SEL"));
        String click = PendingRequestDetector.buildClickScript(1, 2, "选\"我\"");
        assertTrue(click.contains("clickPending(1, 2,"));
        // 选项文本必须被安全引用，不能裸拼进脚本
        assertTrue(click.contains("\\\"我\\\""));
        // 检测脚本有缓存，两次构建同一实例
        assertTrue(detect == PendingRequestDetector.buildDetectScript());
    }

    @Test
    public void pendingRequest_equalityForChangeDetection() {
        PendingRequestDetector.PendingRequest a = new PendingRequestDetector.PendingRequest(
                "q", Arrays.asList("A", "B"), "options");
        PendingRequestDetector.PendingRequest b = new PendingRequestDetector.PendingRequest(
                "q", Arrays.asList("A", "B"), "options");
        PendingRequestDetector.PendingRequest c = new PendingRequestDetector.PendingRequest(
                "q", Arrays.asList("A", "C"), "options");
        assertEquals(a, b);
        assertEquals(a.hashCode(), b.hashCode());
        assertTrue(!a.equals(c));
    }
}
