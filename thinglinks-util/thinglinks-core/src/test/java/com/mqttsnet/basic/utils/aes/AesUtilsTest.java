package com.mqttsnet.basic.utils.aes;

import java.util.List;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.mqttsnet.basic.secure.EncryptDecryptUtils;
import com.mqttsnet.basic.secure.config.EncryptKeyManager;
import com.mqttsnet.basic.secure.config.EncryptKeyProperties;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AesUtilsTest {

    /** 测试使用的 AES 密钥。 */
    private static final String AES_KEY = "0123456789abcdef";

    /** 测试使用的 AES 初始化向量。 */
    private static final String AES_IV = "abcdef9876543210";

    /** 旧版类型处理器生成的固定密文。 */
    private static final String LEGACY_ENCRYPTED_VALUE =
            "ENC@ODlmYzZmYzVhYmQ5ZWExMDI5M2I5M2E0MjU0MDNhZWQ=";

    @BeforeAll
    static void configureDefaults() {
        new AesUtils(keyManager(AES_KEY, AES_IV));
    }

    @Test
    void encryptsAndDecryptsWithCustomConfiguration() {
        String plainText = "ThingLinks 加密往返测试";

        String cipherText = AesUtils.encryptWithCustom(plainText, AES_KEY, AES_IV);

        assertFalse(cipherText.isBlank());
        assertEquals(plainText, AesUtils.decryptWithCustom(cipherText, AES_KEY, AES_IV));
    }

    @Test
    void decryptsLegacyEncryptedValue() {
        assertEquals("legacy-value", EncryptDecryptUtils.decrypt(LEGACY_ENCRYPTED_VALUE));
    }

    @Test
    void encryptDecryptUtilityKeepsDeterministicLegacyFormat() {
        String firstCipher = EncryptDecryptUtils.encrypt("legacy-value");
        String secondCipher = EncryptDecryptUtils.encrypt("legacy-value");

        assertEquals(LEGACY_ENCRYPTED_VALUE, firstCipher);
        assertEquals(firstCipher, secondCipher);
    }

    @Test
    void rejectsMissingOrInvalidKeyAndIv() {
        IllegalArgumentException missingKey = assertThrows(IllegalArgumentException.class,
                () -> AesUtils.encryptWithCustom("value", null, AES_IV));
        assertEquals("AES密钥未配置", missingKey.getMessage());

        IllegalArgumentException invalidKey = assertThrows(IllegalArgumentException.class,
                () -> AesUtils.encryptWithCustom("value", "short-key", AES_IV));
        assertEquals("AES密钥长度必须为16、24或32字节", invalidKey.getMessage());

        IllegalArgumentException missingIv = assertThrows(IllegalArgumentException.class,
                () -> AesUtils.encryptWithCustom("value", AES_KEY, null));
        assertEquals("AES初始化向量未配置", missingIv.getMessage());

        IllegalArgumentException invalidIv = assertThrows(IllegalArgumentException.class,
                () -> AesUtils.encryptWithCustom("value", AES_KEY, "short-iv"));
        assertEquals("AES初始化向量长度必须为16字节", invalidIv.getMessage());
    }

    @Test
    void rejectsIncompleteDefaultConfiguration() {
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> new AesUtils(keyManager(null, AES_IV)));

        assertEquals("AES密钥未配置", exception.getMessage());
    }

    @Test
    void doesNotExposeCipherKeyOrIvInFailureLogs() {
        String sensitiveCipher = "sensitive-plain-text";
        String sensitiveKey = "topsecretkey1234";
        String sensitiveIv = "secretiv12345678";
        Logger logger = (Logger) LoggerFactory.getLogger(AesUtils.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);

        try {
            IllegalStateException exception = assertThrows(IllegalStateException.class,
                    () -> AesUtils.decryptWithCustom(sensitiveCipher, sensitiveKey, sensitiveIv));
            assertEquals("AES解密失败，请检查密文格式和密钥配置", exception.getMessage());
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }

        List<String> messages = appender.list.stream()
                .map(ILoggingEvent::getFormattedMessage)
                .toList();
        assertFalse(messages.isEmpty());
        assertTrue(messages.stream().noneMatch(message -> message.contains(sensitiveCipher)));
        assertTrue(messages.stream().noneMatch(message -> message.contains(sensitiveKey)));
        assertTrue(messages.stream().noneMatch(message -> message.contains(sensitiveIv)));
    }

    @Test
    void encryptDecryptUtilityFailsClosedForCorruptedCipher() {
        String corruptedCipher = "ENC@c2Vuc2l0aXZlLWNpcGhlcnRleHQ=";

        IllegalStateException exception = assertThrows(IllegalStateException.class,
                () -> EncryptDecryptUtils.decrypt(corruptedCipher));

        assertEquals("AES解密失败，请检查密文格式和密钥配置", exception.getMessage());
    }

    @Test
    void encryptDecryptUtilityRejectsForgedLegacyCipherOnWrite() {
        String forgedHexCipher = "00000000000000000000000000000000";
        String forgedLegacyCipher = "ENC@" + java.util.Base64.getEncoder()
                .encodeToString(forgedHexCipher.getBytes(java.nio.charset.StandardCharsets.UTF_8));

        assertThrows(IllegalStateException.class,
                () -> EncryptDecryptUtils.encrypt(forgedLegacyCipher));
    }

    @Test
    void encryptDecryptUtilityRejectsLegacyCipherFromDifferentKeyOnWrite() {
        String otherKey = "fedcba9876543210";
        String foreignCipher = AesUtils.encryptWithCustom("foreign-key-value", otherKey, AES_IV);
        String wrappedForeignCipher = "ENC@" + java.util.Base64.getEncoder()
                .encodeToString(foreignCipher.getBytes(java.nio.charset.StandardCharsets.UTF_8));

        assertThrows(IllegalStateException.class,
                () -> EncryptDecryptUtils.encrypt(wrappedForeignCipher));
    }

    @Test
    void encryptDecryptUtilityRejectsMalformedEncryptedMarker() {
        String malformedCipher = "ENC@not-valid-base64*";

        IllegalArgumentException decryptException = assertThrows(IllegalArgumentException.class,
                () -> EncryptDecryptUtils.decrypt(malformedCipher));
        IllegalArgumentException encryptException = assertThrows(IllegalArgumentException.class,
                () -> EncryptDecryptUtils.encrypt(malformedCipher));

        assertEquals("加密数据格式无效", decryptException.getMessage());
        assertEquals("加密数据格式无效", encryptException.getMessage());
    }

    private static EncryptKeyManager keyManager(String key, String iv) {
        EncryptKeyProperties.AesConfig aesConfig = new EncryptKeyProperties.AesConfig();
        aesConfig.setKey(key);
        aesConfig.setIv(iv);
        EncryptKeyProperties properties = new EncryptKeyProperties();
        properties.setAes(aesConfig);
        return new EncryptKeyManager(properties);
    }
}
