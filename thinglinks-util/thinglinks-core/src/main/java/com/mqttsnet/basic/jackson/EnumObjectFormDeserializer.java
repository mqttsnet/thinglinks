package com.mqttsnet.basic.jackson;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.converter.EnumSerializer;
import com.mqttsnet.basic.utils.StrPool;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.deser.std.DelegatingDeserializer;
import tools.jackson.databind.util.TokenBuffer;

/**
 * 枚举反序列化包装器：在官方枚举反序列化器之上补两条兼容规则，其余一律委托给官方实现。
 * <p>
 * 继承 {@link DelegatingDeserializer} 而非直接实现 {@link ValueDeserializer}，是为了完整转发
 * createContextual、getNullValue / getEmptyValue / getAbsentValue、logicalType、deserializeWithType
 * 等全部回调。其中 createContextual 尤为关键：官方枚举反序列化器是 contextual 的，字段上的
 * {@code @JsonFormat}（大小写不敏感、READ_ENUMS_USING_TO_STRING 等）与 {@code @JsonEnumDefaultValue}
 * 都依赖这条回调生效，只覆写 deserialize 会让它们静默失效。
 * <p>
 * 采用「包装」而非「替换」，也是为了保留官方的 {@code @JsonValue}、别名、EnumNaming、未知值降级等行为，
 * 这些在自行重写时极易遗漏。
 * <p>
 * 补充的两条规则：
 * <ol>
 *   <li>接受对象形态的枚举报文 {@code {"code":"XX","desc":"..."}}，取 code 字段还原。
 *       这是 {@link EnumSerializer} 序列化输出的形态，二者构成往返闭环。</li>
 *   <li>空白字符串与字面量 {@code "null"} 统一还原为 null，而非抛出反序列化异常。</li>
 * </ol>
 *
 * @author mqttsnet
 */
public class EnumObjectFormDeserializer extends DelegatingDeserializer {

    public EnumObjectFormDeserializer(ValueDeserializer<?> delegate) {
        super(delegate);
    }

    @Override
    protected ValueDeserializer<?> newDelegatingInstance(ValueDeserializer<?> newDelegatee) {
        return new EnumObjectFormDeserializer(newDelegatee);
    }

    @Override
    public Object deserialize(JsonParser p, DeserializationContext ctxt) throws JacksonException {
        if (p.hasToken(JsonToken.START_OBJECT)) {
            JsonNode node = ctxt.readTree(p);
            JsonNode codeNode = node.get(EnumSerializer.ALL_ENUM_KEY_FIELD);
            String name = codeNode != null ? codeNode.asString() : node.asString();
            return isNullLiteral(name) ? null : delegateFromString(name, ctxt, p);
        }
        if (p.hasToken(JsonToken.VALUE_STRING) && isNullLiteral(p.getString())) {
            return null;
        }
        return super.deserialize(p, ctxt);
    }

    /**
     * 把已取出的文本重新包装成一个字符串 token 交给官方反序列化器，
     * 从而复用其全部查找与降级逻辑。
     */
    private Object delegateFromString(String text, DeserializationContext ctxt, JsonParser src) {
        TokenBuffer buffer = TokenBuffer.forGeneration();
        buffer.writeString(text);
        try (JsonParser replay = buffer.asParser(ctxt, src)) {
            replay.nextToken();
            return super.deserialize(replay, ctxt);
        }
    }

    private boolean isNullLiteral(String text) {
        return StrUtil.isBlank(text) || StrPool.NULL.equals(text);
    }
}
