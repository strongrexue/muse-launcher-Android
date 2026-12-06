package com.seekstars.muselauncher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * UpdateChecker 纯逻辑测试：pmo 感知版本号比较 + 本仓库 Release JSON 解析。
 */
public class UpdateCheckerTest {

    // ---------- 版本号比较 ----------

    @Test
    public void compare_pmoSequenceBreaksTie() {
        assertTrue(UpdateChecker.compareVersions("1.5.6-pmo2", "1.5.6-pmo1") > 0);
        assertTrue(UpdateChecker.compareVersions("1.5.6-pmo1", "1.5.6-pmo2") < 0);
        assertTrue(UpdateChecker.isNewerVersion("v1.5.6-pmo2", "1.5.6-pmo1"));
        assertFalse(UpdateChecker.isNewerVersion("1.5.6-pmo1", "1.5.6-pmo2"));
    }

    @Test
    public void compare_equalVersions_notNewer() {
        assertEquals(0, UpdateChecker.compareVersions("1.5.6-pmo1", "1.5.6-pmo1"));
        assertEquals(0, UpdateChecker.compareVersions("v1.5.6-pmo1", "1.5.6-pmo1"));
        assertFalse(UpdateChecker.isNewerVersion("1.5.6-pmo1", "1.5.6-pmo1"));
        assertFalse(UpdateChecker.isNewerVersion("v1.5.6-pmo1", "1.5.6-pmo1"));
    }

    @Test
    public void compare_numericPartsDominatePmo() {
        // 数字段优先：1.5.7（无后缀）也比 1.5.6-pmo9 新
        assertTrue(UpdateChecker.compareVersions("1.5.7", "1.5.6-pmo9") > 0);
        assertTrue(UpdateChecker.compareVersions("1.6.0-pmo1", "1.5.9-pmo9") > 0);
        assertTrue(UpdateChecker.compareVersions("1.10.0-pmo1", "1.9.9-pmo9") > 0);
        // 旧数字段 + 大 pmo 序号仍然是旧版
        assertTrue(UpdateChecker.isNewerVersion("1.5.6-pmo1", "1.5.5-pmo9"));
        assertFalse(UpdateChecker.isNewerVersion("1.5.5-pmo9", "1.5.6-pmo1"));
    }

    @Test
    public void compare_missingSuffixCountsAsZero() {
        assertTrue(UpdateChecker.compareVersions("1.5.6-pmo1", "1.5.6") > 0);
        assertTrue(UpdateChecker.compareVersions("1.5.6", "1.5.6-pmo1") < 0);
        assertEquals(0, UpdateChecker.compareVersions("1.5.6", "1.5.6.0"));
    }

    @Test
    public void compare_invalidVersions_neverNewer() {
        assertFalse(UpdateChecker.isNewerVersion("", "1.5.6-pmo1"));
        assertFalse(UpdateChecker.isNewerVersion("junk", "1.5.6-pmo1"));
        assertFalse(UpdateChecker.isNewerVersion("1.5.6-pmo1", "junk"));
        assertEquals(0, UpdateChecker.compareVersions("junk", "also-junk"));
        assertTrue(UpdateChecker.compareVersions("1.0", "junk") > 0);
    }

    // ---------- Release JSON 解析 ----------

    @Test
    public void parseLatestRelease_picksExactAssetName() {
        String json = "{"
                + "\"tag_name\":\"v1.5.6-pmo1\","
                + "\"name\":\"v1.5.6-pmo1\","
                + "\"html_url\":\"https://github.com/wdw6733/muse-launcher/releases/tag/v1.5.6-pmo1\","
                + "\"body\":\"## 本次更新\\n- 账号列表支持拖动排序\\n- 应用内检查更新\","
                + "\"assets\":["
                + "{\"name\":\"app-debug.apk\",\"size\":9000000,\"browser_download_url\":\"https://example.com/debug.apk\"},"
                + "{\"name\":\"muse-launcher-android.apk\",\"size\":1500000,\"browser_download_url\":\"https://github.com/wdw6733/muse-launcher/releases/download/v1.5.6-pmo1/muse-launcher-android.apk\"}"
                + "]}";
        AppUpdateHelper.ReleaseInfo info = UpdateChecker.parseLatestRelease(json);
        assertNotNull(info);
        assertEquals("v1.5.6-pmo1", info.tagName);
        assertEquals("1.5.6-pmo1", info.versionName);
        assertEquals("muse-launcher-android.apk", info.apkName);
        assertEquals("https://github.com/wdw6733/muse-launcher/releases/download/v1.5.6-pmo1/muse-launcher-android.apk",
                info.apkUrl);
        assertEquals(1500000L, info.apkSizeBytes);
        assertTrue(info.notes.contains("账号列表支持拖动排序"));
        // 解析出的版本与当前版本走同一套比较：pmo1 对 pmo1 不算新，pmo2 才算
        assertFalse(UpdateChecker.isNewerVersion(info.versionName, "1.5.6-pmo1"));
        assertTrue(UpdateChecker.isNewerVersion("1.5.6-pmo2", info.versionName));
    }

    @Test
    public void parseLatestRelease_rejectsDraftAndInvalid() {
        assertNull(UpdateChecker.parseLatestRelease("{\"draft\":true,\"tag_name\":\"v9.9\"}"));
        assertNull(UpdateChecker.parseLatestRelease("not-json"));
        assertNull(UpdateChecker.parseLatestRelease(""));
        assertNull(UpdateChecker.parseLatestRelease(null));
    }

    @Test
    public void repoConstants_pointAtOwnRepo() {
        assertEquals("https://api.github.com/repos/wdw6733/muse-launcher/releases/latest",
                UpdateChecker.RELEASES_API_URL);
        assertEquals(UpdateChecker.RELEASES_API_URL, AppUpdateHelper.RELEASES_API_URL);
        assertEquals("muse-launcher-android.apk", UpdateChecker.APK_ASSET_NAME);
    }
}
