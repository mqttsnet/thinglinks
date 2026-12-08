package com.mqttsnet.thinglinks.productproperty.enumeration;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * <p>
 * DataTypeEnum
 * </p>
 *
 * @author shihuan sun
 * @date 2023-04-14
 */
@Getter
@AllArgsConstructor
@NoArgsConstructor
@Schema(title = "DataTypeEnum", description = "DataTypeEnum")
public enum DataTypeEnum {

    /**
     * String类型
     */
    STRING("string", "string"),

    /**
     * int类型
     */
    INT("int", "int"),

    /**
     * decimal类型
     */
    DECIMAL("decimal", "decimal"),

    /**
     * DateTime类型
     */
    DATETIME("DateTime", "DateTime"),


    /**
     * jsonObject类型
     */
    JSONOBIECT("jsonObject", "jsonObject"),

    /**
     * boolean类型
     */
    BOOLEAN("bool", "bool");

    /**
     * 可选值
     */
    /**
     * 有量纲语义的类型：只有数值才谈得上单位与量程。
     *
     * <p>放在枚举上而不是各校验点各写一份：各处分别判定时条件容易不一致
     * （例如 {@code maxlength} 有的判 string+DateTime、有的只判 string），
     * 会产生「布尔属性带量程」「字符串属性带单位」这类脏数据。
     */
    public static final List<String> NUMERIC_TYPES = List.of(INT.value, DECIMAL.value);

    /** 有长度语义的类型 */
    public static final List<String> LENGTH_TYPES =
            List.of(STRING.value, DATETIME.value, JSONOBIECT.value);

    /** 有枚举语义的类型 */
    public static final List<String> ENUM_TYPES = List.of(STRING.value);

    /** 是否数值类型 */
    public static boolean isNumeric(String datatype) {
        return datatype != null && NUMERIC_TYPES.contains(datatype);
    }

    public static final List<String> TYPE_COLLECTION = List.of(STRING.value, INT.value, DECIMAL.value, DATETIME.value, JSONOBIECT.value, BOOLEAN.value);
    private String value;
    private String desc;

    public void setValue(String value) {
        this.value = value;
    }

    public void setDesc(String desc) {
        this.desc = desc;
    }
}
