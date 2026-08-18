package org.dao.doraemon.database.crypto.util;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Objects;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * AES-对称加密算法（ECB、CBC模式）
 * <p>
 * 关于 ECB: 本组件的查询条件加密(把入参加密后再去做等值比较)要求"同一明文每次加密得到同一密文",
 * 所以 ECB 这种确定性加密是刻意选择, 而不是疏忽. 代价是相同明文产生相同密文, 会泄露数据分布.
 * 若要兼顾安全与等值查询, 业界做法是另建一列 HMAC 盲索引用于查询、数据本身用 CBC/GCM 加密.
 *
 * @since 1.0
 */
public final class AESUtil {

    private static final int AES_128_KEY_BYTES = 16;
    private static final int IV_BYTES = 16;

    /**
     * @deprecated 这是仅供本地演示的密钥, 且以明文公开在源码中, 用它加密等于没有加密.
     * 请通过 {@link org.dao.doraemon.database.crypto.config.DefaultCryptoServiceConfig#AES_KEY}
     * 配置真实密钥, 并用 {@code DefaultCryptoServiceConfig.getAesKey()} 获取.
     * 保留该常量仅为兼容既有代码, 后续版本会移除.
     */
    @Deprecated
    public static final String key128 = "adefgtuigyt11111";

    private AESUtil() {
        throw new UnsupportedOperationException("do not instance!");
    }

    // String类型加密:
    public static String encryptECB(String key, String input) throws GeneralSecurityException {
        byte[] bytes = AESUtil.encryptECB(key, input.getBytes(StandardCharsets.UTF_8));
        return Base64.getEncoder().encodeToString(bytes);
    }

    // 加密:
    public static byte[] encryptECB(String key, byte[] input) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/ECB/PKCS5Padding");
        cipher.init(Cipher.ENCRYPT_MODE, AESUtil.toKeySpec(key));
        return cipher.doFinal(input);
    }

    // 解密:
    public static String decryptECB(String key, String input) throws GeneralSecurityException {
        byte[] bytes = AESUtil.decryptECB(key, Base64.getDecoder().decode(input));
        return new String(bytes, StandardCharsets.UTF_8);
    }

    // 解密:
    public static byte[] decryptECB(String key, byte[] input) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/ECB/PKCS5Padding");
        cipher.init(Cipher.DECRYPT_MODE, AESUtil.toKeySpec(key));
        return cipher.doFinal(input);
    }

    // 加密:
    public static byte[] encryptCBC(String key, byte[] input) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
        // CBC模式需要生成一个16 bytes的initialization vector:
        // 注意不要用 SecureRandom.getInstanceStrong().generateSeed(): 它在 Linux 上对应
        // /dev/random, 熵不足时会阻塞挂死线程.
        byte[] iv = new byte[IV_BYTES];
        new SecureRandom().nextBytes(iv);
        cipher.init(Cipher.ENCRYPT_MODE, AESUtil.toKeySpec(key), new IvParameterSpec(iv));
        byte[] data = cipher.doFinal(input);
        // IV不需要保密，把IV和密文一起返回:
        return AESUtil.join(iv, data);
    }

    // 解密:
    public static byte[] decryptCBC(String key, byte[] input) throws GeneralSecurityException {
        if (Objects.isNull(input) || input.length <= IV_BYTES) {
            throw new GeneralSecurityException("CBC 密文长度不合法, 至少需要 " + (IV_BYTES + 1) + " 字节");
        }
        // 把input分割成IV和密文:
        byte[] iv = new byte[IV_BYTES];
        byte[] data = new byte[input.length - IV_BYTES];
        System.arraycopy(input, 0, iv, 0, IV_BYTES);
        System.arraycopy(input, IV_BYTES, data, 0, data.length);
        // 解密:
        Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
        cipher.init(Cipher.DECRYPT_MODE, AESUtil.toKeySpec(key), new IvParameterSpec(iv));
        return cipher.doFinal(data);
    }

    public static byte[] join(byte[] bs1, byte[] bs2) {
        byte[] r = new byte[bs1.length + bs2.length];
        System.arraycopy(bs1, 0, r, 0, bs1.length);
        System.arraycopy(bs2, 0, r, bs1.length, bs2.length);
        return r;
    }

    private static SecretKey toKeySpec(String key) throws GeneralSecurityException {
        if (Objects.isNull(key)) {
            throw new GeneralSecurityException("AES 密钥不能为空");
        }
        byte[] keyBytes = key.getBytes(StandardCharsets.UTF_8);
        if (keyBytes.length != AES_128_KEY_BYTES) {
            throw new GeneralSecurityException(
                "AES-128 密钥必须是 16 字节, 当前为 " + keyBytes.length + " 字节");
        }
        return new SecretKeySpec(keyBytes, "AES");
    }
}
