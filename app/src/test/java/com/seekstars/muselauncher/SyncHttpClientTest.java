package com.seekstars.muselauncher;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;

/** SyncHttpClient 纯逻辑：认证用户名回退 + 连接失败分类（供人话报错映射） */
public class SyncHttpClientTest {

    @Test
    public void filePaths_docBgAvatar() {
        assertEquals("/sync.bin", SyncHttpClient.DOC_PATH);
        assertEquals("/bg_acc-1.jpg", SyncHttpClient.bgPath("acc-1"));
        assertEquals("/av_acc-1.png", SyncHttpClient.avPath("acc-1"));
    }

    @Test
    public void resolveAuthUser_blankFallsBackToProtocolDefault() {
        assertEquals("muse", SyncHttpClient.resolveAuthUser(null));
        assertEquals("muse", SyncHttpClient.resolveAuthUser(""));
        assertEquals("muse", SyncHttpClient.resolveAuthUser("   "));
    }

    @Test
    public void resolveAuthUser_configuredValueWinsAndTrims() {
        assertEquals("alice", SyncHttpClient.resolveAuthUser("alice"));
        assertEquals("bob", SyncHttpClient.resolveAuthUser("  bob  "));
    }

    @Test
    public void classify_cleartextBlocked() {
        IOException e = new IOException(
                "Cleartext HTTP traffic to 192.168.1.10 not permitted");
        assertEquals(SyncHttpClient.FailureKind.CLEARTEXT_BLOCKED,
                SyncHttpClient.classify(e));
    }

    @Test
    public void classify_timeout() {
        assertEquals(SyncHttpClient.FailureKind.TIMEOUT,
                SyncHttpClient.classify(new SocketTimeoutException("timeout")));
        assertEquals(SyncHttpClient.FailureKind.TIMEOUT,
                SyncHttpClient.classify(new IOException("Read timed out")));
    }

    @Test
    public void classify_unknownHost() {
        assertEquals(SyncHttpClient.FailureKind.UNKNOWN_HOST,
                SyncHttpClient.classify(new UnknownHostException("nas.local")));
        assertEquals(SyncHttpClient.FailureKind.UNKNOWN_HOST,
                SyncHttpClient.classify(new IOException(
                        "Unable to resolve host \"nas.local\": No address associated with hostname")));
    }

    @Test
    public void classify_refused() {
        assertEquals(SyncHttpClient.FailureKind.REFUSED,
                SyncHttpClient.classify(new ConnectException("Connection refused")));
    }

    @Test
    public void classify_other() {
        assertEquals(SyncHttpClient.FailureKind.OTHER,
                SyncHttpClient.classify(new IOException("unexpected end of stream")));
        assertEquals(SyncHttpClient.FailureKind.OTHER,
                SyncHttpClient.classify(new IOException()));
    }
}
