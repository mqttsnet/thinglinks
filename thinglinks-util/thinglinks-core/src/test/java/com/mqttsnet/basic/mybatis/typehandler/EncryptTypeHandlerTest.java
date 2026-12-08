package com.mqttsnet.basic.mybatis.typehandler;

import java.lang.reflect.Field;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.mqttsnet.basic.secure.config.EncryptKeyManager;
import com.mqttsnet.basic.secure.config.EncryptKeyProperties;
import com.mqttsnet.basic.utils.aes.AesUtils;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class EncryptTypeHandlerTest {

    /** 测试使用的 AES 密钥。 */
    private static final String AES_KEY = "0123456789abcdef";

    /** 测试使用的 AES 初始化向量。 */
    private static final String AES_IV = "abcdef9876543210";

    /** 旧版类型处理器生成的固定密文。 */
    private static final String LEGACY_ENCRYPTED_VALUE =
            "ENC@ODlmYzZmYzVhYmQ5ZWExMDI5M2I5M2E0MjU0MDNhZWQ=";

    @BeforeAll
    static void configureDefaults() {
        EncryptKeyProperties.AesConfig aesConfig = new EncryptKeyProperties.AesConfig();
        aesConfig.setKey(AES_KEY);
        aesConfig.setIv(AES_IV);
        EncryptKeyProperties properties = new EncryptKeyProperties();
        properties.setAes(aesConfig);
        new AesUtils(new EncryptKeyManager(properties));
    }

    @Test
    void roundTripsValueAcrossJdbcBoundary() throws SQLException {
        EncryptTypeHandler handler = new EncryptTypeHandler();
        PreparedStatement statement = mock(PreparedStatement.class);
        String plainText = "数据库敏感字段";

        handler.setParameter(statement, 1, plainText, null);

        ArgumentCaptor<String> storedValue = ArgumentCaptor.forClass(String.class);
        verify(statement).setString(org.mockito.ArgumentMatchers.eq(1), storedValue.capture());
        assertTrue(storedValue.getValue().startsWith("ENC@"));
        assertNotEquals(plainText, storedValue.getValue());

        ResultSet resultSet = mock(ResultSet.class);
        when(resultSet.getString("secret_column")).thenReturn(storedValue.getValue());
        assertEquals(plainText, handler.getResult(resultSet, "secret_column"));
    }

    @Test
    void keepsExistingEncryptedValueUnchanged() throws SQLException {
        EncryptTypeHandler handler = new EncryptTypeHandler();
        PreparedStatement statement = mock(PreparedStatement.class);

        handler.setParameter(statement, 2, LEGACY_ENCRYPTED_VALUE, null);

        verify(statement).setString(2, LEGACY_ENCRYPTED_VALUE);
    }

    @Test
    void rejectsCorruptedEncryptedValueWithoutLoggingIt() throws SQLException {
        String corruptedValue = "ENC@c2Vuc2l0aXZlLWNpcGhlcnRleHQ=";
        EncryptTypeHandler handler = new EncryptTypeHandler();
        PreparedStatement statement = mock(PreparedStatement.class);
        ResultSet resultSet = mock(ResultSet.class);
        when(resultSet.getString("secret_column")).thenReturn(corruptedValue);
        Logger logger = (Logger) LoggerFactory.getLogger(EncryptTypeHandler.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);

        try {
            SQLException storageException = assertThrows(SQLException.class,
                    () -> handler.setParameter(statement, 6, corruptedValue, null));
            assertEquals("字段加密失败: 参数位置 6", storageException.getMessage());
            SQLException exception = assertThrows(SQLException.class,
                    () -> handler.getResult(resultSet, "secret_column"));
            assertEquals("字段解密失败: secret_column", exception.getMessage());
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }

        verifyNoInteractions(statement);
        List<String> messages = appender.list.stream()
                .map(ILoggingEvent::getFormattedMessage)
                .toList();
        assertFalse(messages.isEmpty());
        assertTrue(messages.stream().noneMatch(message -> message.contains(corruptedValue)));
        assertTrue(messages.stream().noneMatch(message -> message.contains("sensitive-ciphertext")));
    }

    @Test
    void rejectsStorageWhenDefaultConfigurationIsUnavailableWithoutLoggingPlainText() throws Exception {
        String sensitivePlainText = "plain-text-that-must-not-be-logged";
        EncryptTypeHandler handler = new EncryptTypeHandler();
        PreparedStatement statement = mock(PreparedStatement.class);
        Field defaultKeyMaterial = AesUtils.class.getDeclaredField("defaultKeyMaterial");
        defaultKeyMaterial.setAccessible(true);
        Object configuredKeyMaterial = defaultKeyMaterial.get(null);
        Logger logger = (Logger) LoggerFactory.getLogger(EncryptTypeHandler.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);

        try {
            defaultKeyMaterial.set(null, null);
            SQLException exception = assertThrows(SQLException.class,
                    () -> handler.setParameter(statement, 3, sensitivePlainText, null));
            assertEquals("字段加密失败: 参数位置 3", exception.getMessage());
        } finally {
            defaultKeyMaterial.set(null, configuredKeyMaterial);
            logger.detachAppender(appender);
            appender.stop();
        }

        verifyNoInteractions(statement);
        List<String> messages = appender.list.stream()
                .map(ILoggingEvent::getFormattedMessage)
                .toList();
        assertFalse(messages.isEmpty());
        assertTrue(messages.stream().noneMatch(message -> message.contains(sensitivePlainText)));
        assertTrue(messages.stream().noneMatch(message -> message.contains(AES_KEY)));
        assertTrue(messages.stream().noneMatch(message -> message.contains(AES_IV)));
    }

    @Test
    void rejectsMalformedEncryptedMarkerAtJdbcBoundary() throws SQLException {
        String malformedValue = "ENC@not-valid-base64*";
        EncryptTypeHandler handler = new EncryptTypeHandler();
        PreparedStatement statement = mock(PreparedStatement.class);

        SQLException storageException = assertThrows(SQLException.class,
                () -> handler.setParameter(statement, 4, malformedValue, null));
        assertEquals("字段加密失败: 参数位置 4", storageException.getMessage());
        verifyNoInteractions(statement);

        ResultSet resultSet = mock(ResultSet.class);
        when(resultSet.getString("secret_column")).thenReturn(malformedValue);
        SQLException readException = assertThrows(SQLException.class,
                () -> handler.getResult(resultSet, "secret_column"));
        assertEquals("字段解密失败: secret_column", readException.getMessage());
    }
}
