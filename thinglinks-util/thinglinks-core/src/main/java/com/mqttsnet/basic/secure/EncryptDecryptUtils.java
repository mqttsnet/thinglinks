package com.mqttsnet.basic.secure;

import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

import com.mqttsnet.basic.utils.Base64Utils;
import com.mqttsnet.basic.utils.aes.AesUtils;

/**
 * 加密解密工具类
 * 特性：
 * 1. 自动识别明文/密文（避免重复加密）
 * 2. AES + Base64处理流程
 * 3. 加解密异常直接反馈给调用方
 * 处理流程：
 * 加密：明文 -> AES加密 -> Base64编码 -> 添加ENC@前缀
 * 解密：移除ENC@前缀 -> Base64解码 -> AES解密 -> 返回明文
 * 当前格式用于兼容已有确定性密文和等值查询，格式本身不包含独立的完整性认证标签。
 * 带加密前缀的数据在幂等写入前会使用当前密钥完成解密验证。
 *
 * @author mqttsnet
 */
public class EncryptDecryptUtils {

    /** 加密数据的前缀标识。 */
    private static final String ENCRYPT_MARKER = "ENC@";

    /** 带前缀的 Base64 密文格式。 */
    private static final Pattern ENCRYPTED_PATTERN = Pattern.compile("^ENC@[A-Za-z0-9+/]+={0,2}$");

    /**
     * 加密数据。
     *
     * @param plainText 明文
     * @return 加密后的密文（带ENC@前缀）
     */
    public static String encrypt(String plainText) {
        if (hasEncryptionMarker(plainText)) {
            if (!isEncrypted(plainText)) {
                throw new IllegalArgumentException("加密数据格式无效");
            }
            decrypt(plainText);
            return plainText;
        }
        if (plainText == null || plainText.isEmpty()) {
            return plainText;
        }

        String encrypted = AesUtils.encryptWithDefaults(plainText);
        byte[] encryptedBytes = encrypted.getBytes(StandardCharsets.UTF_8);
        String base64Encoded = Base64Utils.encode(encryptedBytes);
        return ENCRYPT_MARKER + base64Encoded;
    }

    /**
     * 解密数据。
     *
     * @param cipherText 密文（带ENC@前缀）
     * @return 解密后的明文
     */
    public static String decrypt(String cipherText) {
        if (cipherText == null || cipherText.isEmpty()) {
            return cipherText;
        }

        if (!hasEncryptionMarker(cipherText)) {
            return cipherText;
        }
        if (!isEncrypted(cipherText)) {
            throw new IllegalArgumentException("加密数据格式无效");
        }

        String base64Part = cipherText.substring(ENCRYPT_MARKER.length());
        byte[] decodedBytes = Base64Utils.decode(base64Part);
        String encrypted = new String(decodedBytes, StandardCharsets.UTF_8);
        return AesUtils.decryptWithDefaults(encrypted);
    }

    /**
     * 判断数据是否带有加密标识。
     *
     * @param data 待判断的数据
     * @return 是否为加密格式
     */
    public static boolean isEncrypted(String data) {
        return data != null && ENCRYPTED_PATTERN.matcher(data).matches();
    }

    /**
     * 判断数据是否使用了加密前缀。
     *
     * @param data 待判断的数据
     * @return 是否带有加密前缀
     */
    private static boolean hasEncryptionMarker(String data) {
        return data != null && data.startsWith(ENCRYPT_MARKER);
    }
}
