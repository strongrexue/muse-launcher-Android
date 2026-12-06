package com.seekstars.muselauncher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 诊断日志的纯逻辑测试：行格式、环形淘汰、清空、并发写入不串行。
 * DiagLog 是静态单例，每个用例前后都清空，避免互相污染。
 */
public class DiagLogTest {

    private static final Pattern LINE_PATTERN =
            Pattern.compile("^\\d{2}:\\d{2}:\\d{2}\\.\\d{3} \\[[^]]*\\] .*$");

    @Before
    public void setUp() {
        DiagLog.clear();
    }

    @After
    public void tearDown() {
        DiagLog.clear();
    }

    @Test
    public void log_appendsFormattedLines() {
        DiagLog.log("ProxyCheck", "开始检测");
        DiagLog.log("Bridge", "启动");
        assertEquals(2, DiagLog.size());
        String[] lines = DiagLog.snapshot().split("\n");
        assertEquals(2, lines.length);
        for (String line : lines) {
            assertTrue("bad line format: " + line, LINE_PATTERN.matcher(line).matches());
        }
        assertTrue(lines[0].endsWith("[ProxyCheck] 开始检测"));
        assertTrue(lines[1].endsWith("[Bridge] 启动"));
    }

    @Test
    public void formatLine_hasTimestampTagAndMessage() {
        String line = DiagLog.formatLine(0L, "Tag", "hello");
        assertTrue(LINE_PATTERN.matcher(line).matches());
        assertTrue(line.endsWith("[Tag] hello"));
    }

    @Test
    public void ringBuffer_evictsOldestBeyondCapacity() {
        int total = DiagLog.CAPACITY + 50;
        for (int i = 0; i < total; i++) {
            DiagLog.log("T", "m" + i);
        }
        assertEquals(DiagLog.CAPACITY, DiagLog.size());
        String[] lines = DiagLog.snapshot().split("\n");
        assertEquals(DiagLog.CAPACITY, lines.length);
        // 最旧的 50 条被淘汰，第一条应为 m50、最后一条为 m(total-1)
        assertTrue(lines[0].endsWith("m50"));
        assertTrue(lines[lines.length - 1].endsWith("m" + (total - 1)));
    }

    @Test
    public void clear_emptiesBuffer() {
        DiagLog.log("T", "x");
        DiagLog.clear();
        assertEquals(0, DiagLog.size());
        assertEquals("", DiagLog.snapshot());
    }

    @Test
    public void concurrentLogging_keepsLinesIntact() throws Exception {
        int threads = 8;
        int perThread = 100;
        List<Thread> pool = new ArrayList<>();
        for (int t = 0; t < threads; t++) {
            final int id = t;
            Thread thread = new Thread(() -> {
                for (int i = 0; i < perThread; i++) {
                    DiagLog.log("T" + id, "msg-" + id + "-" + i);
                }
            });
            pool.add(thread);
            thread.start();
        }
        for (Thread thread : pool) {
            thread.join();
        }
        assertEquals(DiagLog.CAPACITY, DiagLog.size());
        for (String line : DiagLog.snapshot().split("\n")) {
            assertTrue("torn line: " + line, LINE_PATTERN.matcher(line).matches());
            assertFalse(line.contains("null"));
        }
    }
}
