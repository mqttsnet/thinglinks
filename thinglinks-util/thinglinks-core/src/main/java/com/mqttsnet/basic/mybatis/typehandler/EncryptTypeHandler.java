package com.mqttsnet.basic.mybatis.typehandler;

import java.nio.charset.StandardCharsets;
import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.regex.Pattern;

import com.mqttsnet.basic.utils.Base64Utils;
import com.mqttsnet.basic.utils.aes.AesUtils;
import lombok.extern.slf4j.Slf4j;
import org.apache.ibatis.type.Alias;
import org.apache.ibatis.type.JdbcType;
import org.apache.ibatis.type.TypeHandler;

/**
 * MyBatis字段加解密处理器（AES+Base64）
 * <p>
 * 特性：
 * 1. 自动识别明文/密文（避免重复加密）
 * 2. AES + Base64处理流程
 * 3. 加解密异常通过 SQLException 反馈给数据库调用方
 * 处理流程：
 * 存储：明文 -> AES加密 -> Base64编码 -> 存入数据库
 * 读取：Base64解码 -> AES解密 -> 返回明文
 * 当前格式用于兼容已有确定性密文和等值查询，格式本身不包含独立的完整性认证标签。
 * 带加密前缀的数据在幂等写入前会使用当前密钥完成解密验证。
 * </p>
 *
 * @author mqttsnet
 */
@Alias("encrypt")
@Slf4j
public class EncryptTypeHandler implements TypeHandler<String> {

    /** 加密数据的前缀标识。 */
    private static final String ENCRYPT_MARKER = "ENC@";

    /** 带前缀的 Base64 密文格式。 */
    private static final Pattern ENCRYPTED_PATTERN = Pattern.compile("^ENC@[A-Za-z0-9+/]+={0,2}$");

    @Override
    public void setParameter(PreparedStatement ps, int i, String parameter, JdbcType jdbcType)
            throws SQLException {

        if (parameter == null) {
            setNullParameter(ps, i, jdbcType);
            return;
        }

        String valueToStore;
        try {
            valueToStore = processForStorage(parameter);
        } catch (RuntimeException e) {
            log.error("字段加密失败，参数位置: {}", i);
            throw new SQLException("字段加密失败: 参数位置 " + i, e);
        }
        ps.setString(i, valueToStore);
    }

    @Override
    public String getResult(ResultSet rs, String columnName) throws SQLException {
        String dbValue = rs.getString(columnName);
        return processFromDatabase(dbValue, columnName);
    }

    @Override
    public String getResult(ResultSet rs, int columnIndex) throws SQLException {
        String dbValue = rs.getString(columnIndex);
        return processFromDatabase(dbValue, "column_" + columnIndex);
    }

    @Override
    public String getResult(CallableStatement cs, int columnIndex) throws SQLException {
        String dbValue = cs.getString(columnIndex);
        return processFromDatabase(dbValue, "column_" + columnIndex);
    }

    /**
     * 处理待存储的数据。
     *
     * @param input 待存储的数据
     * @return 加密后的数据
     */
    private String processForStorage(String input) {
        if (hasEncryptionMarker(input)) {
            if (!isEncryptedData(input)) {
                throw new IllegalArgumentException("加密数据格式无效");
            }
            decryptEncryptedData(input);
            return input;
        }
        if (input.isEmpty()) {
            return input;
        }

        String encrypted = AesUtils.encryptWithDefaults(input);
        byte[] encryptedBytes = encrypted.getBytes(StandardCharsets.UTF_8);
        String base64Encoded = Base64Utils.encode(encryptedBytes);
        return ENCRYPT_MARKER + base64Encoded;
    }

    /**
     * 处理从数据库读取的数据。
     *
     * @param dbValue   从数据库读取的值
     * @param fieldName 字段名
     * @return 解密后的数据
     * @throws SQLException 密文无法解码或解密时抛出
     */
    private String processFromDatabase(String dbValue, String fieldName) throws SQLException {
        if (dbValue == null || dbValue.isEmpty()) {
            return dbValue;
        }

        if (!hasEncryptionMarker(dbValue)) {
            return dbValue;
        }

        try {
            if (!isEncryptedData(dbValue)) {
                throw new IllegalArgumentException("加密数据格式无效");
            }
            return decryptEncryptedData(dbValue);
        } catch (RuntimeException e) {
            log.error("字段解密失败，字段: {}", fieldName);
            throw new SQLException("字段解密失败: " + fieldName, e);
        }
    }

    /**
     * 判断数据是否带有加密标识。
     *
     * @param data 待判断的数据
     * @return 是否为加密格式
     */
    private boolean isEncryptedData(String data) {
        return data != null && ENCRYPTED_PATTERN.matcher(data).matches();
    }

    /**
     * 判断数据是否使用了加密前缀。
     *
     * @param data 待判断的数据
     * @return 是否带有加密前缀
     */
    private boolean hasEncryptionMarker(String data) {
        return data != null && data.startsWith(ENCRYPT_MARKER);
    }

    /**
     * 解码并使用当前默认密钥解密带标识的字段值。
     *
     * @param encryptedData 带加密标识的字段值
     * @return 解密后的字段值
     */
    private String decryptEncryptedData(String encryptedData) {
        String base64Part = encryptedData.substring(ENCRYPT_MARKER.length());
        byte[] decodedBytes = Base64Utils.decode(base64Part);
        String encrypted = new String(decodedBytes, StandardCharsets.UTF_8);
        return AesUtils.decryptWithDefaults(encrypted);
    }

    /**
     * 写入数据库空值。
     *
     * @param ps       数据库预编译语句
     * @param i        参数位置
     * @param jdbcType JDBC 类型
     * @throws SQLException 数据库调用异常
     */
    private void setNullParameter(PreparedStatement ps, int i, JdbcType jdbcType)
            throws SQLException {
        int sqlType = (jdbcType != null) ? jdbcType.TYPE_CODE : JdbcType.NULL.TYPE_CODE;
        ps.setNull(i, sqlType);
    }

}
