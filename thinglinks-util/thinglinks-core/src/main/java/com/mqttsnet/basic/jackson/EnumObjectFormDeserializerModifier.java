package com.mqttsnet.basic.jackson;

import tools.jackson.databind.BeanDescription;
import tools.jackson.databind.DeserializationConfig;
import tools.jackson.databind.JavaType;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.deser.ValueDeserializerModifier;

/**
 * 为所有枚举类型套上 {@link EnumObjectFormDeserializer} 包装。
 * <p>
 * 该能力此前由一个与 jackson-databind 同包名的 EnumDeserializer 副本提供，依赖类加载顺序覆盖官方类，
 * 每次 Jackson 升级内部 API 变动都会编译失败。改用官方扩展点后不再触碰 Jackson 内部实现。
 *
 * @author mqttsnet
 */
public class EnumObjectFormDeserializerModifier extends ValueDeserializerModifier {

    @Override
    public ValueDeserializer<?> modifyEnumDeserializer(DeserializationConfig config,
                                                       JavaType type,
                                                       BeanDescription.Supplier beanDescRef,
                                                       ValueDeserializer<?> deserializer) {
        return new EnumObjectFormDeserializer(deserializer);
    }
}
