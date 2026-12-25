package com.neusoft.activitynotice;

import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * 平台前端的加密规则：
 * - 登录密码：AES/CBC/ZeroPadding，固定 key/iv
 * - 验证码 secretKey：AES/CBC/ZeroPadding 解密
 * - 滑块 pointJson / captchaVerification：AES/ECB/PKCS7
 */
public final class CryptoUtils {
    public static final String STATIC_KEY = "neuedu_nse_12345";

    private CryptoUtils() {
    }

    public static String encryptPassword(String password) {
        return aesCbcZeroPaddingEncrypt(password, STATIC_KEY, STATIC_KEY);
    }

    public static String encryptTimestamp(long ms) {
        return aesCbcZeroPaddingEncrypt(String.valueOf(ms), STATIC_KEY, STATIC_KEY);
    }

    public static String decryptTimestamp(String encrypted) {
        return decryptSecretKey(encrypted);
    }

    public static String decryptSecretKey(String encrypted) {
        return aesCbcZeroPaddingDecrypt(encrypted, STATIC_KEY, STATIC_KEY);
    }

    public static String aesCbcZeroPaddingEncrypt(String plain, String key, String iv) {
        try {
            byte[] data = plain.getBytes(StandardCharsets.UTF_8);
            int paddedLength = data.length == 0 ? 0 : ((data.length + 15) / 16) * 16;
            byte[] padded = Arrays.copyOf(data, paddedLength);
            Cipher cipher = Cipher.getInstance("AES/CBC/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE,
                    new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "AES"),
                    new IvParameterSpec(iv.getBytes(StandardCharsets.UTF_8)));
            return Base64.encodeToString(cipher.doFinal(padded), Base64.NO_WRAP);
        } catch (Exception e) {
            return "";
        }
    }

    public static String aesCbcZeroPaddingDecrypt(String base64, String key, String iv) {
        try {
            byte[] encrypted = Base64.decode(base64, Base64.DEFAULT);
            Cipher cipher = Cipher.getInstance("AES/CBC/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE,
                    new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "AES"),
                    new IvParameterSpec(iv.getBytes(StandardCharsets.UTF_8)));
            byte[] plain = cipher.doFinal(encrypted);
            int end = plain.length;
            while (end > 0 && plain[end - 1] == 0) {
                end--;
            }
            return new String(plain, 0, end, StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    public static String aesEcbPkcs7Encrypt(String plain, String key) {
        try {
            byte[] keyBytes = key.getBytes(StandardCharsets.UTF_8);
            if (keyBytes.length != 16 && keyBytes.length != 24 && keyBytes.length != 32) {
                return "";
            }
            Cipher cipher = Cipher.getInstance("AES/ECB/PKCS5Padding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(keyBytes, "AES"));
            return Base64.encodeToString(
                    cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8)), Base64.NO_WRAP);
        } catch (Exception e) {
            return "";
        }
    }
}
