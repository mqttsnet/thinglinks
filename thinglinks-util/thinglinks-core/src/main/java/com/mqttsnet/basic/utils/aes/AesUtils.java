package com.mqttsnet.basic.utils.aes;

import java.nio.charset.StandardCharsets;

import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import cn.hutool.crypto.Mode;
import cn.hutool.crypto.Padding;
import cn.hutool.crypto.symmetric.AES;
import com.mqttsnet.basic.secure.config.EncryptKeyManager;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;


/**
 * AES加密和解密工具类（支持IV向量）
 *
 * <p>此工具类提供了AES加密和解密功能，支持使用IV（初始化向量）以及Base64编码和解码操作。
 * 加密和解密使用AES算法，采用CBC模式和PKCS5Padding填充。</p>
 * <p>CBC 方法承载已有确定性密文的兼容读写，密文格式本身不包含独立的完整性认证标签。</p>
 * <p>
 * 提供两种使用方式：
 * * 1. 默认模式：使用配置注入的密钥和IV
 * * 2. 自定义模式：动态传入密钥和IV
 *
 * @author mqttsnet
 */
@Slf4j
@Component
public class AesUtils {

    /** AES 默认分组模式。 */
    private static final Mode DEFAULT_MODE = Mode.CBC;

    /** AES 默认填充方式。 */
    private static final Padding DEFAULT_PADDING = Padding.PKCS5Padding;

    /** Spring 配置提供的默认密钥材料。 */
    private static volatile KeyMaterial defaultKeyMaterial;

    public AesUtils(EncryptKeyManager keyManager) {
        EncryptKeyManager.KeyConfig config = keyManager.getConfig(EncryptKeyManager.Algorithm.AES);
        KeyMaterial validatedKeyMaterial = validateKeyMaterial(config.key(), config.iv());
        defaultKeyMaterial = validatedKeyMaterial;
    }

    /**
     * AES解密（使用默认密钥和IV）
     *
     * @param data 待解密数据
     * @return 解密后的字符串
     */
    public static String decryptWithDefaults(String data) {
        return decrypt(data, getDefaultKeyMaterial());
    }

    /**
     * AES解密（使用自定义密钥和IV）
     *
     * @param data 待解密数据
     * @param key  自定义密钥
     * @param iv   自定义初始化向量
     * @return 解密后的字符串
     */
    public static String decryptWithCustom(String data, String key, String iv) {
        return decrypt(data, validateKeyMaterial(key, iv));
    }

    /**
     * AES加密（使用默认密钥和IV）
     *
     * @param param 待加密参数
     * @return 加密后的字符串
     */
    public static String encryptWithDefaults(String param) {
        return encrypt(param, getDefaultKeyMaterial());
    }

    /**
     * AES加密（使用自定义密钥和IV）
     *
     * @param param 待加密参数
     * @param key   自定义密钥
     * @param iv    自定义初始化向量
     * @return 加密后的字符串
     */
    public static String encryptWithCustom(String param, String key, String iv) {
        return encrypt(param, validateKeyMaterial(key, iv));
    }

    /**
     * 使用指定密钥材料解密数据。
     *
     * @param data        待解密数据
     * @param keyMaterial 密钥与初始化向量
     * @return 解密后的字符串
     */
    private static String decrypt(String data, KeyMaterial keyMaterial) {
        if (data == null || data.isBlank()) {
            throw new IllegalArgumentException("待解密数据不能为空");
        }

        try {
            AES aes = createAes(keyMaterial);
            byte[] decryptedBytes = aes.decrypt(data);
            return new String(decryptedBytes, StandardCharsets.UTF_8);
        } catch (Exception e) {
            log.warn("AES解密失败，请检查密文格式和密钥配置");
            throw new IllegalStateException("AES解密失败，请检查密文格式和密钥配置", e);
        }
    }

    /**
     * 使用指定密钥材料加密数据。
     *
     * @param param       待加密参数
     * @param keyMaterial 密钥与初始化向量
     * @return 十六进制密文
     */
    private static String encrypt(String param, KeyMaterial keyMaterial) {
        if (param == null) {
            throw new IllegalArgumentException("待加密数据不能为null");
        }

        try {
            return createAes(keyMaterial).encryptHex(param);
        } catch (Exception e) {
            log.warn("AES加密失败，请检查待加密数据和密钥配置");
            throw new IllegalStateException("AES加密失败，请检查待加密数据和密钥配置", e);
        }
    }

    /**
     * 创建使用 CBC 模式的 AES 实例。
     *
     * @param keyMaterial 密钥与初始化向量
     * @return AES 实例
     */
    private static AES createAes(KeyMaterial keyMaterial) {
        return new AES(DEFAULT_MODE, DEFAULT_PADDING,
                new SecretKeySpec(keyMaterial.key(), "AES"),
                new IvParameterSpec(keyMaterial.iv()));
    }

    /**
     * 获取配置注入的默认密钥材料。
     *
     * @return 默认密钥材料
     */
    private static KeyMaterial getDefaultKeyMaterial() {
        KeyMaterial configuredKeyMaterial = defaultKeyMaterial;
        if (configuredKeyMaterial == null) {
            throw new IllegalStateException("AES默认密钥和初始化向量未配置");
        }
        return configuredKeyMaterial;
    }

    /**
     * 校验并转换 AES 密钥材料。
     *
     * @param key AES 密钥
     * @param iv  AES 初始化向量
     * @return 经过校验的密钥材料
     */
    private static KeyMaterial validateKeyMaterial(String key, String iv) {
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("AES密钥未配置");
        }
        byte[] keyBytes = key.getBytes(StandardCharsets.UTF_8);
        if (keyBytes.length != 16 && keyBytes.length != 24 && keyBytes.length != 32) {
            throw new IllegalArgumentException("AES密钥长度必须为16、24或32字节");
        }

        if (iv == null || iv.isBlank()) {
            throw new IllegalArgumentException("AES初始化向量未配置");
        }
        byte[] ivBytes = iv.getBytes(StandardCharsets.UTF_8);
        if (ivBytes.length != 16) {
            throw new IllegalArgumentException("AES初始化向量长度必须为16字节");
        }
        return new KeyMaterial(keyBytes, ivBytes);
    }

    /** AES 运算使用的密钥与初始化向量。 */
    private record KeyMaterial(
            /** AES 密钥字节。 */ byte[] key,
            /** AES 初始化向量字节。 */ byte[] iv) {
    }
}
