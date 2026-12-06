package com.seekstars.muselauncher;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * NAS 同步文件加密（MLSYNC1 格式，与 Windows 端同一套协议，双端互通）：
 *
 *   字节布局 = ASCII "MLSYNC1"(7) || salt(16) || nonce(12) || AES-256-GCM 密文 || tag(16)
 *   密钥 = PBKDF2-HMAC-SHA256(口令 UTF-8, salt, 200000 次, 32 字节)
 *
 * Java 的 AES/GCM/NoPadding 在加密时把 tag 拼在密文尾、解密时也要求密文尾带 tag，
 * 与 Node/WebCrypto 的 (ct || tag) 布局天然一致，无需手工拆分。
 * 本类纯 Java（仅 javax.crypto / java.security），可单元测试。
 */
final class SyncCrypto {

    static final byte[] MAGIC = "MLSYNC1".getBytes(StandardCharsets.US_ASCII);
    static final int SALT_LEN = 16;
    static final int NONCE_LEN = 12;
    static final int TAG_BITS = 128;
    static final int KEY_LEN = 32;
    static final int PBKDF2_ITERATIONS = 200_000;
    /** 合法文件最小长度：magic + salt + nonce + tag（明文为空时） */
    static final int MIN_FILE_LEN = MAGIC.length + SALT_LEN + NONCE_LEN + TAG_BITS / 8;

    private SyncCrypto() {
    }

    static SecretKeySpec deriveKey(String password, byte[] salt) throws Exception {
        PBEKeySpec spec = new PBEKeySpec(
                password.toCharArray(), salt, PBKDF2_ITERATIONS, KEY_LEN * 8);
        byte[] key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(spec).getEncoded();
        return new SecretKeySpec(key, "AES");
    }

    /** 随机 salt/nonce 加密（正式同步写盘用） */
    static byte[] encrypt(String password, byte[] plaintext) throws Exception {
        SecureRandom random = new SecureRandom();
        byte[] salt = new byte[SALT_LEN];
        byte[] nonce = new byte[NONCE_LEN];
        random.nextBytes(salt);
        random.nextBytes(nonce);
        return encrypt(password, salt, nonce, plaintext);
    }

    /** 指定 salt/nonce 加密（测试与夹具复现用，输出确定性字节） */
    static byte[] encrypt(String password, byte[] salt, byte[] nonce, byte[] plaintext)
            throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, deriveKey(password, salt),
                new GCMParameterSpec(TAG_BITS, nonce));
        byte[] ctWithTag = cipher.doFinal(plaintext);
        byte[] out = new byte[MAGIC.length + SALT_LEN + NONCE_LEN + ctWithTag.length];
        int pos = 0;
        System.arraycopy(MAGIC, 0, out, pos, MAGIC.length);
        pos += MAGIC.length;
        System.arraycopy(salt, 0, out, pos, SALT_LEN);
        pos += SALT_LEN;
        System.arraycopy(nonce, 0, out, pos, NONCE_LEN);
        pos += NONCE_LEN;
        System.arraycopy(ctWithTag, 0, out, pos, ctWithTag.length);
        return out;
    }

    /**
     * 解密 MLSYNC1 文件。
     *
     * @throws Exception 魔数不对、长度不足、口令错误或密文被篡改（GCM 校验失败）时抛出
     */
    static byte[] decrypt(String password, byte[] data) throws Exception {
        if (data == null || data.length < MIN_FILE_LEN) {
            throw new IllegalArgumentException("sync file too short");
        }
        for (int i = 0; i < MAGIC.length; i++) {
            if (data[i] != MAGIC[i]) throw new IllegalArgumentException("bad magic");
        }
        int pos = MAGIC.length;
        byte[] salt = Arrays.copyOfRange(data, pos, pos + SALT_LEN);
        pos += SALT_LEN;
        byte[] nonce = Arrays.copyOfRange(data, pos, pos + NONCE_LEN);
        pos += NONCE_LEN;
        byte[] ctWithTag = Arrays.copyOfRange(data, pos, data.length);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, deriveKey(password, salt),
                new GCMParameterSpec(TAG_BITS, nonce));
        return cipher.doFinal(ctWithTag);
    }

    /** SHA-256 小写 hex（背景图指纹 / CK 变化指纹用） */
    static String sha256Hex(byte[] data) {
        if (data == null) return "";
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(data);
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }
}
