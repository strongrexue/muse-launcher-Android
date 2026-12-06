package com.seekstars.muselauncher;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.json.JSONObject;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * NAS 同步协议测试：MLSYNC1 互通夹具（Windows/Node 侧生成的同一份文件）、
 * 加解密往返、合并规则、账号编解码的新字段往返。
 */
public class NasSyncTest {

    private static final String FIXTURE_PASSWORD = "test-sync-key-1234";

    // ---------- 夹具 ----------

    private static byte[] fixtureBytes(String name) throws Exception {
        InputStream in = NasSyncTest.class.getResourceAsStream("/" + name);
        if (in == null) {
            String[] candidates = {
                    "app/src/test/resources/" + name,
                    "src/test/resources/" + name,
                    "../app/src/test/resources/" + name,
            };
            for (String path : candidates) {
                File f = new File(path);
                if (f.isFile()) {
                    in = new FileInputStream(f);
                    break;
                }
            }
        }
        assertNotNull("fixture not found: " + name, in);
        try (InputStream input = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = input.read(buf)) != -1) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }

    @Test
    public void fixture_decryptsToSemanticEqualJson() throws Exception {
        byte[] bin = fixtureBytes("sync-fixture.bin");
        String plainText = new String(fixtureBytes("sync-fixture-plain.json"),
                StandardCharsets.UTF_8);
        byte[] decrypted = SyncCrypto.decrypt(FIXTURE_PASSWORD, bin);
        SyncAccount.Doc doc = SyncAccount.docFromJson(
                new String(decrypted, StandardCharsets.UTF_8));
        assertNotNull(doc);
        JSONObject expected = new JSONObject(plainText);
        assertEquals(expected.getString("deviceId"), doc.deviceId);
        assertEquals(expected.getLong("updatedAt"), doc.updatedAt);
        assertEquals(expected.getJSONArray("accounts").length(), doc.accounts.size());
        for (int i = 0; i < doc.accounts.size(); i++) {
            JSONObject e = expected.getJSONArray("accounts").getJSONObject(i);
            SyncAccount a = doc.accounts.get(i);
            assertEquals(e.getString("id"), a.id);
            assertEquals(e.getString("name"), a.name);
            assertEquals(e.getString("tags"), a.tags);
            assertEquals(e.getString("avatar"), a.avatar);
            assertEquals(e.getString("proxyHome"), a.proxyHome);
            assertEquals(e.getString("proxyOutside"), a.proxyOutside);
            assertEquals(e.getString("proxyMode"), a.proxyMode);
            assertEquals(e.getBoolean("hasBackground"), a.hasBackground);
            assertEquals(e.getString("bgSha256"), a.bgSha256);
            assertEquals(e.getLong("bgUpdatedAt"), a.bgUpdatedAt);
            assertEquals(e.getString("ck"), a.ck);
            assertEquals(e.getLong("ckUpdatedAt"), a.ckUpdatedAt);
            assertEquals(e.getLong("updatedAt"), a.updatedAt);
            assertEquals(e.getBoolean("deleted"), a.deleted);
        }
    }

    @Test
    public void fixture_reencryptWithSameSaltNonce_reproducesBytes() throws Exception {
        // AES-GCM 在 (key, nonce, 明文) 确定下输出确定：用夹具头里的 salt/nonce
        // 重加密解密出的明文，必须逐字节还原夹具文件——双向证明格式与 KDF 都对齐。
        byte[] bin = fixtureBytes("sync-fixture.bin");
        byte[] plain = SyncCrypto.decrypt(FIXTURE_PASSWORD, bin);
        byte[] salt = Arrays.copyOfRange(bin, 7, 7 + 16);
        byte[] nonce = Arrays.copyOfRange(bin, 7 + 16, 7 + 16 + 12);
        byte[] reEncrypted = SyncCrypto.encrypt(FIXTURE_PASSWORD, salt, nonce, plain);
        assertArrayEquals(bin, reEncrypted);
    }

    // ---------- 加解密 ----------

    @Test
    public void encryptDecrypt_roundTrip() throws Exception {
        byte[] plain = "{\"version\":1}你好".getBytes(StandardCharsets.UTF_8);
        byte[] encrypted = SyncCrypto.encrypt("p@ss w0rd", plain);
        assertTrue(encrypted.length > plain.length);
        assertEquals("MLSYNC1", new String(encrypted, 0, 7, StandardCharsets.US_ASCII));
        assertArrayEquals(plain, SyncCrypto.decrypt("p@ss w0rd", encrypted));
    }

    @Test
    public void decrypt_wrongPasswordOrTampered_fails() throws Exception {
        byte[] encrypted = SyncCrypto.encrypt("right", "data".getBytes(StandardCharsets.UTF_8));
        try {
            SyncCrypto.decrypt("wrong", encrypted);
            fail("wrong password must fail");
        } catch (Exception expected) {
        }
        byte[] tampered = encrypted.clone();
        tampered[tampered.length - 1] ^= 0x01;
        try {
            SyncCrypto.decrypt("right", tampered);
            fail("tampered ciphertext must fail");
        } catch (Exception expected) {
        }
        try {
            SyncCrypto.decrypt("right", "SHORT".getBytes(StandardCharsets.UTF_8));
            fail("short file must fail");
        } catch (Exception expected) {
        }
    }

    @Test
    public void sha256Hex_matchesKnownDigest() {
        // 空串的 SHA-256 是公开已知值（夹具里 bgSha256 用的正是它）
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
                SyncCrypto.sha256Hex(new byte[0]));
    }

    // ---------- 合并规则 ----------

    private static SyncAccount rec(String id) {
        SyncAccount a = new SyncAccount();
        a.id = id;
        return a;
    }

    @Test
    public void merge_fieldsFromNewerSide() {
        SyncAccount l = rec("a");
        l.name = "old";
        l.updatedAt = 100;
        SyncAccount r = rec("a");
        r.name = "new";
        r.updatedAt = 200;
        SyncMerger.Result res = SyncMerger.merge(
                new ArrayList<>(List.of(l)), new ArrayList<>(List.of(r)));
        assertEquals(1, res.merged.size());
        assertEquals("new", res.merged.get(0).name);
        assertEquals(200, res.merged.get(0).updatedAt);
        // 合并结果与远端完全一致（远端本来就是新版），不需要回写
        assertFalse(res.docChanged);

        // 反过来本地更新：合并结果与远端不一致，需要回写
        SyncMerger.Result res2 = SyncMerger.merge(
                new ArrayList<>(List.of(r)), new ArrayList<>(List.of(l)));
        assertEquals("new", res2.merged.get(0).name);
        assertTrue(res2.docChanged);
    }

    @Test
    public void merge_localWinsTie() {
        SyncAccount l = rec("a");
        l.name = "local";
        l.updatedAt = 100;
        SyncAccount r = rec("a");
        r.name = "remote";
        r.updatedAt = 100;
        SyncMerger.Result res = SyncMerger.merge(
                new ArrayList<>(List.of(l)), new ArrayList<>(List.of(r)));
        assertEquals("local", res.merged.get(0).name);
        // 本地胜出且内容与远端不同 → 回写把本地版本推上去
        assertTrue(res.docChanged);
    }

    @Test
    public void merge_ckIndependentOfFields() {
        // 字段本地新、CK 远端新：字段取本地，CK 取远端并产生导入动作
        SyncAccount l = rec("a");
        l.name = "local-name";
        l.updatedAt = 300;
        l.ck = "hatch_sess=LOCAL";
        l.ckUpdatedAt = 100;
        SyncAccount r = rec("a");
        r.name = "remote-name";
        r.updatedAt = 200;
        r.ck = "hatch_sess=REMOTE";
        r.ckUpdatedAt = 400;
        SyncMerger.Result res = SyncMerger.merge(
                new ArrayList<>(List.of(l)), new ArrayList<>(List.of(r)));
        SyncAccount m = res.merged.get(0);
        assertEquals("local-name", m.name);
        assertEquals("hatch_sess=REMOTE", m.ck);
        assertEquals(400, m.ckUpdatedAt);
        assertTrue(res.importCkIds.contains("a"));
    }

    @Test
    public void merge_emptyRemoteCk_neverWipesLocal() {
        SyncAccount l = rec("a");
        l.ck = "hatch_sess=LOCAL";
        l.ckUpdatedAt = 100;
        SyncAccount r = rec("a");
        r.ck = "";
        r.ckUpdatedAt = 999;
        SyncMerger.Result res = SyncMerger.merge(
                new ArrayList<>(List.of(l)), new ArrayList<>(List.of(r)));
        assertEquals("hatch_sess=LOCAL", res.merged.get(0).ck);
        assertFalse(res.importCkIds.contains("a"));
    }

    @Test
    public void merge_unknownLocalCk_keepsRemote() {
        SyncAccount l = rec("a");
        l.ck = "";
        l.ckKnown = false; // 档案读不到
        l.ckUpdatedAt = 500;
        SyncAccount r = rec("a");
        r.ck = "hatch_sess=REMOTE";
        r.ckUpdatedAt = 100;
        SyncMerger.Result res = SyncMerger.merge(
                new ArrayList<>(List.of(l)), new ArrayList<>(List.of(r)));
        assertEquals("hatch_sess=REMOTE", res.merged.get(0).ck);
        assertTrue(res.importCkIds.contains("a"));
    }

    @Test
    public void merge_tombstoneWins_andSkipsCkImport() {
        SyncAccount l = rec("a");
        l.name = "alive";
        l.updatedAt = 100;
        l.ck = "hatch_sess=LOCAL";
        l.ckUpdatedAt = 100;
        SyncAccount r = rec("a");
        r.deleted = true;
        r.updatedAt = 200;
        r.ck = "hatch_sess=REMOTE";
        r.ckUpdatedAt = 300;
        SyncMerger.Result res = SyncMerger.merge(
                new ArrayList<>(List.of(l)), new ArrayList<>(List.of(r)));
        assertTrue(res.merged.get(0).deleted);
        assertFalse(res.importCkIds.contains("a"));
        // 墓碑本就来自远端文档，合并结果与远端一致，不需要回写（本地删号由应用层执行）
        assertFalse(res.docChanged);
    }

    @Test
    public void merge_backgroundDirections() {
        // 本地背景更新 → 上传；远端背景更新 → 下载；sha 相同 → 都不传
        SyncAccount l = rec("a");
        l.hasBackground = true;
        l.bgSha256 = "aaa";
        l.bgUpdatedAt = 200;
        SyncAccount r = rec("a");
        r.hasBackground = true;
        r.bgSha256 = "bbb";
        r.bgUpdatedAt = 100;
        SyncMerger.Result res = SyncMerger.merge(
                new ArrayList<>(List.of(l)), new ArrayList<>(List.of(r)));
        assertTrue(res.uploadBgIds.contains("a"));
        assertFalse(res.downloadBgIds.contains("a"));
        assertEquals("aaa", res.merged.get(0).bgSha256);

        SyncMerger.Result res2 = SyncMerger.merge(
                new ArrayList<>(List.of(r)), new ArrayList<>(List.of(l)));
        assertTrue(res2.downloadBgIds.contains("a"));
        assertFalse(res2.uploadBgIds.contains("a"));

        SyncAccount r2 = rec("a");
        r2.hasBackground = true;
        r2.bgSha256 = "aaa";
        r2.bgUpdatedAt = 50;
        SyncMerger.Result res3 = SyncMerger.merge(
                new ArrayList<>(List.of(l)), new ArrayList<>(List.of(r2)));
        assertFalse(res3.uploadBgIds.contains("a"));
        assertFalse(res3.downloadBgIds.contains("a"));
    }

    @Test
    public void merge_avatarDirections() {
        // 本地头像更新 → 上传；远端头像更新 → 下载；sha 相同 → 都不传（与背景同规则）
        SyncAccount l = rec("a");
        l.hasAvatar = true;
        l.avatarSha256 = "aaa";
        l.avatarUpdatedAt = 200;
        SyncAccount r = rec("a");
        r.hasAvatar = true;
        r.avatarSha256 = "bbb";
        r.avatarUpdatedAt = 100;
        SyncMerger.Result res = SyncMerger.merge(
                new ArrayList<>(List.of(l)), new ArrayList<>(List.of(r)));
        assertTrue(res.uploadAvIds.contains("a"));
        assertFalse(res.downloadAvIds.contains("a"));
        assertEquals("aaa", res.merged.get(0).avatarSha256);
        assertEquals(200, res.merged.get(0).avatarUpdatedAt);

        SyncMerger.Result res2 = SyncMerger.merge(
                new ArrayList<>(List.of(r)), new ArrayList<>(List.of(l)));
        assertTrue(res2.downloadAvIds.contains("a"));
        assertFalse(res2.uploadAvIds.contains("a"));

        SyncAccount r2 = rec("a");
        r2.hasAvatar = true;
        r2.avatarSha256 = "aaa";
        r2.avatarUpdatedAt = 50;
        SyncMerger.Result res3 = SyncMerger.merge(
                new ArrayList<>(List.of(l)), new ArrayList<>(List.of(r2)));
        assertFalse(res3.uploadAvIds.contains("a"));
        assertFalse(res3.downloadAvIds.contains("a"));
    }

    @Test
    public void merge_avatarClearPropagates() {
        // 远端把头像清掉且时间戳更新：合并结果无头像、无传输，本地据此删文件
        SyncAccount l = rec("a");
        l.hasAvatar = true;
        l.avatarSha256 = "aaa";
        l.avatarUpdatedAt = 100;
        SyncAccount r = rec("a");
        r.hasAvatar = false;
        r.avatarSha256 = "";
        r.avatarUpdatedAt = 300;
        SyncMerger.Result res = SyncMerger.merge(
                new ArrayList<>(List.of(l)), new ArrayList<>(List.of(r)));
        assertFalse(res.merged.get(0).hasAvatar);
        assertEquals("", res.merged.get(0).avatarSha256);
        assertEquals(300, res.merged.get(0).avatarUpdatedAt);
        assertFalse(res.uploadAvIds.contains("a"));
        assertFalse(res.downloadAvIds.contains("a"));

        // 反过来本地清除更新：同样无传输，远端据此清文件
        SyncMerger.Result res2 = SyncMerger.merge(
                new ArrayList<>(List.of(r)), new ArrayList<>(List.of(l)));
        assertFalse(res2.merged.get(0).hasAvatar);
        assertFalse(res2.uploadAvIds.contains("a"));
        assertFalse(res2.downloadAvIds.contains("a"));
    }

    @Test
    public void merge_avatarIndependentOfFieldsAndBg() {
        // 头像时间戳独立：字段/背景都取本地时，头像仍可单独取远端
        SyncAccount l = rec("a");
        l.name = "local-name";
        l.updatedAt = 500;
        l.hasBackground = true;
        l.bgSha256 = "bg-local";
        l.bgUpdatedAt = 500;
        l.hasAvatar = true;
        l.avatarSha256 = "av-local";
        l.avatarUpdatedAt = 100;
        SyncAccount r = rec("a");
        r.name = "remote-name";
        r.updatedAt = 100;
        r.hasAvatar = true;
        r.avatarSha256 = "av-remote";
        r.avatarUpdatedAt = 400;
        SyncMerger.Result res = SyncMerger.merge(
                new ArrayList<>(List.of(l)), new ArrayList<>(List.of(r)));
        SyncAccount m = res.merged.get(0);
        assertEquals("local-name", m.name);
        assertEquals("bg-local", m.bgSha256);
        assertEquals("av-remote", m.avatarSha256);
        assertTrue(res.downloadAvIds.contains("a"));
        assertFalse(res.downloadBgIds.contains("a"));
    }

    @Test
    public void merge_union_avatarTransfers() {
        SyncAccount l = rec("local-1");
        l.hasAvatar = true;
        l.avatarSha256 = "aaa";
        SyncAccount r = rec("remote-1");
        r.hasAvatar = true;
        r.avatarSha256 = "bbb";
        SyncAccount tomb = rec("remote-2");
        tomb.deleted = true;
        tomb.hasAvatar = true;
        tomb.avatarSha256 = "ccc";
        SyncMerger.Result res = SyncMerger.merge(
                new ArrayList<>(List.of(l)), new ArrayList<>(List.of(r, tomb)));
        assertTrue(res.uploadAvIds.contains("local-1"));
        assertTrue(res.downloadAvIds.contains("remote-1"));
        assertFalse(res.downloadAvIds.contains("remote-2")); // 墓碑不拉头像
        assertFalse(res.uploadAvIds.contains("remote-2"));
    }

    @Test
    public void merge_union_localOnlyAndRemoteOnly() {
        SyncAccount l = rec("local-1");
        l.hasBackground = true;
        l.bgSha256 = "aaa";
        SyncAccount r = rec("remote-1");
        r.hasBackground = true;
        r.bgSha256 = "bbb";
        SyncAccount tomb = rec("remote-2");
        tomb.deleted = true;
        SyncMerger.Result res = SyncMerger.merge(
                new ArrayList<>(List.of(l)), new ArrayList<>(List.of(r, tomb)));
        assertEquals(3, res.merged.size());
        assertTrue(res.docChanged); // 本地独有条目需要回写远端
        assertTrue(res.uploadBgIds.contains("local-1"));
        assertTrue(res.downloadBgIds.contains("remote-1"));
        assertFalse(res.downloadBgIds.contains("remote-2")); // 墓碑不拉背景
    }

    // ---------- 防重复合并（去重） ----------

    private static SyncAccount dupRec(String id, String name, String home, String outside,
                                      long updatedAt, String ck, long ckUpdatedAt) {
        SyncAccount a = rec(id);
        a.name = name;
        a.proxyHome = home;
        a.proxyOutside = outside;
        a.updatedAt = updatedAt;
        a.ck = ck;
        a.ckUpdatedAt = ckUpdatedAt;
        return a;
    }

    private static SyncAccount byId(SyncMerger.Result res, String id) {
        for (SyncAccount a : res.merged) {
            if (a.id.equals(id)) return a;
        }
        return null;
    }

    @Test
    public void dedupe_sameNameSameProxies_mergesAndTombstones() {
        // 两端各建过同一个号：本地 acc-a 字段旧但 CK 新，远端 acc-b 字段新但 CK 旧
        SyncAccount l = dupRec("acc-a", "Worker_02", "http://h:1", "http://o:2",
                100, "hatch_sess=A", 500);
        SyncAccount r = dupRec("acc-b", "Worker_02", "http://h:1", "http://o:2",
                200, "hatch_sess=B", 300);
        SyncMerger.Result res = SyncMerger.merge(
                new ArrayList<>(List.of(l)), new ArrayList<>(List.of(r)));
        assertEquals(2, res.merged.size());
        // 幸存者 = updatedAt 较新的 acc-b，保留其 id
        SyncAccount survivor = byId(res, "acc-b");
        assertFalse(survivor.deleted);
        assertEquals(200, survivor.updatedAt);
        // CK 取组内 ckUpdatedAt 较新的一方（acc-a 的 500），并给幸存者产生导入动作
        assertEquals("hatch_sess=A", survivor.ck);
        assertEquals(500, survivor.ckUpdatedAt);
        assertTrue(res.importCkIds.contains("acc-b"));
        // 败者转墓碑（updatedAt 盖为当前时间，让删除能传播）
        SyncAccount loser = byId(res, "acc-a");
        assertTrue(loser.deleted);
        assertTrue(loser.updatedAt >= 200);
        assertFalse(res.importCkIds.contains("acc-a"));
        assertEquals(List.of("Worker_02"), res.dedupedNames);
        assertTrue(res.docChanged);
    }

    @Test
    public void dedupe_localSurvivor_adoptsNewerRemoteCk() {
        // 幸存者在本地（字段更新），CK 却是远端那份更新 → CK 换成远端的并产生导入
        SyncAccount l = dupRec("acc-a", "W", "http://h:1", "", 300, "hatch_sess=L", 100);
        SyncAccount r = dupRec("acc-b", "W", "http://h:1", "", 200, "hatch_sess=R", 400);
        SyncMerger.Result res = SyncMerger.merge(
                new ArrayList<>(List.of(l)), new ArrayList<>(List.of(r)));
        SyncAccount survivor = byId(res, "acc-a");
        assertFalse(survivor.deleted);
        assertEquals("hatch_sess=R", survivor.ck);
        assertEquals(400, survivor.ckUpdatedAt);
        assertTrue(res.importCkIds.contains("acc-a"));
        assertTrue(byId(res, "acc-b").deleted);
        assertEquals(List.of("W"), res.dedupedNames);
    }

    @Test
    public void dedupe_sameNameDifferentProxy_notMerged() {
        SyncAccount l = dupRec("acc-a", "W", "http://h:1", "http://o:2", 100, "", 0);
        SyncAccount r = dupRec("acc-b", "W", "http://h:1", "http://o:3", 200, "", 0);
        SyncMerger.Result res = SyncMerger.merge(
                new ArrayList<>(List.of(l)), new ArrayList<>(List.of(r)));
        assertFalse(byId(res, "acc-a").deleted);
        assertFalse(byId(res, "acc-b").deleted);
        assertTrue(res.dedupedNames.isEmpty());
    }

    @Test
    public void dedupe_differentNameSameProxy_notMerged() {
        SyncAccount l = dupRec("acc-a", "W1", "http://h:1", "http://o:2", 100, "", 0);
        SyncAccount r = dupRec("acc-b", "W2", "http://h:1", "http://o:2", 200, "", 0);
        SyncMerger.Result res = SyncMerger.merge(
                new ArrayList<>(List.of(l)), new ArrayList<>(List.of(r)));
        assertFalse(byId(res, "acc-a").deleted);
        assertFalse(byId(res, "acc-b").deleted);
        assertTrue(res.dedupedNames.isEmpty());
    }

    @Test
    public void dedupe_nameCaseSensitive_notMerged() {
        SyncAccount l = dupRec("acc-a", "Worker", "http://h:1", "", 100, "", 0);
        SyncAccount r = dupRec("acc-b", "worker", "http://h:1", "", 200, "", 0);
        SyncMerger.Result res = SyncMerger.merge(
                new ArrayList<>(List.of(l)), new ArrayList<>(List.of(r)));
        assertFalse(byId(res, "acc-a").deleted);
        assertFalse(byId(res, "acc-b").deleted);
        assertTrue(res.dedupedNames.isEmpty());
    }

    @Test
    public void dedupe_threeRecords_oneSurvivor() {
        SyncAccount a = dupRec("acc-a", "W", "http://h:1", "", 100, "", 0);
        SyncAccount c = dupRec("acc-c", "W", "http://h:1", "", 300, "", 0);
        SyncAccount b = dupRec("acc-b", "W", "http://h:1", "", 200, "", 0);
        SyncMerger.Result res = SyncMerger.merge(
                new ArrayList<>(List.of(a, c)), new ArrayList<>(List.of(b)));
        assertEquals(3, res.merged.size());
        assertFalse(byId(res, "acc-c").deleted);
        assertTrue(byId(res, "acc-a").deleted);
        assertTrue(byId(res, "acc-b").deleted);
        assertEquals(List.of("W"), res.dedupedNames);
    }

    @Test
    public void dedupe_existingTombstoneNotCounted() {
        // 一边是存活、一边已是墓碑：不是重复账号，不触发去重（墓碑照常传播删除）
        SyncAccount l = dupRec("acc-a", "W", "http://h:1", "", 100, "", 0);
        SyncAccount r = dupRec("acc-b", "W", "http://h:1", "", 200, "", 0);
        r.deleted = true;
        SyncMerger.Result res = SyncMerger.merge(
                new ArrayList<>(List.of(l)), new ArrayList<>(List.of(r)));
        assertFalse(byId(res, "acc-a").deleted);
        assertTrue(byId(res, "acc-b").deleted);
        assertTrue(res.dedupedNames.isEmpty());
    }

    @Test
    public void dedupe_survivorAdoptsNewerAvatarFromLoser() {
        // 同名同代理的两条本地记录：幸存者（updatedAt 新）头像旧，败者头像新 →
        // 幸存者收编败者的头像组，败者转墓碑且退出头像传输集合（与背景同口径）
        SyncAccount s = dupRec("acc-s", "W", "http://h:1", "", 300, "", 0);
        s.hasAvatar = true;
        s.avatarSha256 = "old";
        s.avatarUpdatedAt = 100;
        SyncAccount l = dupRec("acc-l", "W", "http://h:1", "", 100, "", 0);
        l.hasAvatar = true;
        l.avatarSha256 = "new";
        l.avatarUpdatedAt = 200;
        SyncMerger.Result res = SyncMerger.merge(
                new ArrayList<>(List.of(s, l)), new ArrayList<>());
        SyncAccount survivor = byId(res, "acc-s");
        assertFalse(survivor.deleted);
        assertTrue(survivor.hasAvatar);
        assertEquals("new", survivor.avatarSha256);
        assertEquals(200, survivor.avatarUpdatedAt);
        assertTrue(byId(res, "acc-l").deleted);
        assertFalse(res.uploadAvIds.contains("acc-l"));
        assertFalse(res.downloadAvIds.contains("acc-l"));
        // 幸存者本地现值仍是旧图、合并结果已是新图：按与背景相同的重整规则走下载
        assertTrue(res.downloadAvIds.contains("acc-s"));
        assertFalse(res.uploadAvIds.contains("acc-s"));
    }

    // ---------- 记录 JSON / 标签 ----------

    @Test
    public void syncAccount_jsonRoundTrip() throws Exception {
        SyncAccount a = rec("acc-x");
        a.name = "muse01";
        a.tags = "主力,电商";
        a.avatar = "m";
        a.proxyHome = "http://h:1";
        a.proxyOutside = "http://o:2";
        a.proxyMode = "home";
        a.hasBackground = true;
        a.bgSha256 = "abc";
        a.bgUpdatedAt = 11;
        a.hasAvatar = true;
        a.avatarSha256 = "def";
        a.avatarUpdatedAt = 14;
        a.ck = "hatch_sess=V";
        a.ckUpdatedAt = 12;
        a.updatedAt = 13;
        SyncAccount back = SyncAccount.fromJson(a.toJson());
        assertTrue(a.sameContentAs(back));
        assertEquals(List.of("主力", "电商"), SyncAccount.tagsFromString(back.tags));
        assertEquals("主力,电商", SyncAccount.tagsToString(List.of("主力", "电商")));
    }

    @Test
    public void syncAccount_legacyJsonWithoutAvatarFields_defaultsNoAvatar() throws Exception {
        // 旧端写出的文档没有头像图片字段：解析为无头像，不影响其余字段
        SyncAccount back = SyncAccount.fromJson(
                new JSONObject("{\"id\":\"acc-old\",\"name\":\"old\",\"hasBackground\":true}"));
        assertNotNull(back);
        assertFalse(back.hasAvatar);
        assertEquals("", back.avatarSha256);
        assertEquals(0, back.avatarUpdatedAt);
        assertTrue(back.hasBackground);
    }

    @Test
    public void doc_jsonRoundTrip() throws Exception {
        SyncAccount.Doc doc = new SyncAccount.Doc();
        doc.deviceId = "dev-1";
        doc.updatedAt = 42;
        doc.accounts.add(rec("a"));
        SyncAccount.Doc back = SyncAccount.docFromJson(SyncAccount.docToJson(doc));
        assertNotNull(back);
        assertEquals("dev-1", back.deviceId);
        assertEquals(42, back.updatedAt);
        assertEquals(1, back.accounts.size());
    }

    // ---------- 本地账号编解码新字段 ----------

    @Test
    public void accountCodec_syncFieldsRoundTrip() {
        Account a = new Account(7, "muse07");
        a.syncId = "acc-7";
        a.updatedAt = 1000;
        a.ckUpdatedAt = 2000;
        a.bgUpdatedAt = 3000;
        a.avatarUpdatedAt = 4000;
        String json = AccountJsonCodec.toJson(new ArrayList<>(List.of(a)));
        List<Account> back = AccountJsonCodec.fromJsonOrNull(json);
        assertNotNull(back);
        assertEquals(1, back.size());
        assertEquals("acc-7", back.get(0).syncId);
        assertEquals(1000, back.get(0).updatedAt);
        assertEquals(2000, back.get(0).ckUpdatedAt);
        assertEquals(3000, back.get(0).bgUpdatedAt);
        assertEquals(4000, back.get(0).avatarUpdatedAt);
    }

    @Test
    public void accountCodec_legacyJson_defaultsZero() {
        List<Account> back = AccountJsonCodec.fromJsonOrNull(
                "[{\"id\":3,\"name\":\"old\"}]");
        assertNotNull(back);
        assertEquals(1, back.size());
        assertEquals("", back.get(0).syncId);
        assertEquals(0, back.get(0).updatedAt);
        assertEquals(0, back.get(0).ckUpdatedAt);
        assertEquals(0, back.get(0).bgUpdatedAt);
        assertEquals(0, back.get(0).avatarUpdatedAt);
    }

    // ---------- 账号顺序合并 ----------

    @Test
    public void mergeOrder_newerSideWins() {
        // 远端顺序更新 → 远端胜出，合并结果与远端一致、不需要回写
        SyncMerger.OrderResult res = SyncMerger.mergeOrder(
                List.of("a", "b", "c"), 100,
                List.of("c", "b", "a"), 200);
        assertEquals(List.of("c", "b", "a"), res.winnerOrder);
        assertEquals(200, res.orderUpdatedAt);
        assertFalse(res.docChanged);

        // 本地顺序更新 → 本地胜出，需要回写把本地顺序推上去
        SyncMerger.OrderResult res2 = SyncMerger.mergeOrder(
                List.of("c", "b", "a"), 300,
                List.of("a", "b", "c"), 200);
        assertEquals(List.of("c", "b", "a"), res2.winnerOrder);
        assertEquals(300, res2.orderUpdatedAt);
        assertTrue(res2.docChanged);

        // 平局取本地（防两端来回翻动）
        SyncMerger.OrderResult res3 = SyncMerger.mergeOrder(
                List.of("b", "a"), 100,
                List.of("a", "b"), 100);
        assertEquals(List.of("b", "a"), res3.winnerOrder);
        assertTrue(res3.docChanged);
    }

    @Test
    public void mergeOrder_notProvidedStaysUntouched() {
        // 两边都没提供顺序（旧文档/从未排序）：winner 为 null，本地顺序不动，也不回写
        SyncMerger.OrderResult res = SyncMerger.mergeOrder(null, 0, null, 0);
        assertEquals(null, res.winnerOrder);
        assertEquals(0, res.orderUpdatedAt);
        assertFalse(res.docChanged);

        // 只有远端提供（本机从未排过序）：远端胜出，不需要回写
        SyncMerger.OrderResult res2 = SyncMerger.mergeOrder(
                null, 0,
                List.of("b", "a"), 50);
        assertEquals(List.of("b", "a"), res2.winnerOrder);
        assertFalse(res2.docChanged);

        // 只有本地提供：本地胜出且需要回写（把顺序首次推上文档）
        SyncMerger.OrderResult res3 = SyncMerger.mergeOrder(
                List.of("b", "a"), 50,
                null, 0);
        assertEquals(List.of("b", "a"), res3.winnerOrder);
        assertTrue(res3.docChanged);
    }

    @Test
    public void applyOrder_appendsMissingAndIgnoresDeleted() {
        // 期望顺序只提了 c、a：b 未提及按原相对顺序追加尾部
        assertEquals(List.of("c", "a", "b"),
                SyncMerger.applyOrder(List.of("a", "b", "c"), List.of("c", "a")));
        // 期望里的 x 已删除/不存在 → 忽略；当前为空的相对顺序保持
        assertEquals(List.of("b", "a"),
                SyncMerger.applyOrder(List.of("a", "b"), List.of("x", "b", "a")));
        // 期望为 null（未提供）→ 原样返回
        assertEquals(List.of("a", "b"),
                SyncMerger.applyOrder(List.of("a", "b"), null));
        // 期望为空列表 → 原样返回
        assertEquals(List.of("a", "b"),
                SyncMerger.applyOrder(List.of("a", "b"), List.of()));
    }

    @Test
    public void doc_orderFieldsRoundTrip() throws Exception {
        SyncAccount.Doc doc = new SyncAccount.Doc();
        doc.deviceId = "dev-1";
        doc.updatedAt = 42;
        doc.accounts.add(rec("a"));
        doc.accountOrder = List.of("b", "a");
        doc.orderUpdatedAt = 777;
        String json = SyncAccount.docToJson(doc);
        assertTrue(json.contains("\"accountOrder\""));
        SyncAccount.Doc back = SyncAccount.docFromJson(json);
        assertNotNull(back);
        assertEquals(List.of("b", "a"), back.accountOrder);
        assertEquals(777, back.orderUpdatedAt);

        // 未提供顺序的文档不写出这两个字段，解析回来也是未提供
        SyncAccount.Doc plain = new SyncAccount.Doc();
        plain.deviceId = "dev-1";
        plain.accounts.add(rec("a"));
        String plainJson = SyncAccount.docToJson(plain);
        assertFalse(plainJson.contains("accountOrder"));
        SyncAccount.Doc plainBack = SyncAccount.docFromJson(plainJson);
        assertNotNull(plainBack);
        assertEquals(null, plainBack.accountOrder);
        assertEquals(0, plainBack.orderUpdatedAt);
    }
}
