package com.mqttsnet.basic.converter;

import cn.hutool.core.util.StrUtil;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ser.std.StdSerializer;
import com.mqttsnet.basic.interfaces.BaseEnum;

/**
 * 继承了BaseEnum接口的枚举值，将会统一按照以下格式序列化
 * {
 * "code": "XX",
 * "desc": "xxx"
 * }
 *
 * @author mqttsnet
 * @date 2023/5/4 下午6:45
 */
public class EnumSerializer extends StdSerializer<BaseEnum> {
    public static final EnumSerializer INSTANCE = new EnumSerializer();
    public static final String ALL_ENUM_KEY_FIELD = "code";
    public static final String ALL_ENUM_EXTRA_FIELD = "extra";
    public static final String ALL_ENUM_DESC_FIELD = "desc";

    public EnumSerializer() {
        super(BaseEnum.class);
    }

    @Override
    public void serialize(BaseEnum distance, JsonGenerator generator, SerializationContext provider)
            throws JacksonException {
        generator.writeStartObject();
        generator.writeName(ALL_ENUM_KEY_FIELD);
        generator.writeString(distance.getCode());
        generator.writeName(ALL_ENUM_DESC_FIELD);
        generator.writeString(distance.getDesc());
        if (StrUtil.isNotEmpty(distance.getExtra())) {
            generator.writeName(ALL_ENUM_EXTRA_FIELD);
            generator.writeString(distance.getExtra());
        }
        generator.writeEndObject();
    }
}
