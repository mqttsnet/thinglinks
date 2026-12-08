package com.mqttsnet.basic.cache.utils;

import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.annotation.PropertyAccessor;
import com.mqttsnet.basic.jackson.JsonUtil;
import org.springframework.data.redis.serializer.GenericJacksonJsonRedisSerializer;
import tools.jackson.databind.DefaultTyping;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.jsontype.BasicPolymorphicTypeValidator;

/**
 * 此时定义的序列化操作表示可以序列化所有类的对象，当然，这个对象所在的类一定要实现序列化接口
 *
 * @author mqttsnet
 * @date 2019-08-06 10:42
 */
public class RedisObjectSerializer extends GenericJacksonJsonRedisSerializer {

    public RedisObjectSerializer() {
        super(buildObjectMapper());
    }

    private static ObjectMapper buildObjectMapper() {
        // Jackson 3 的 ObjectMapper 不可变，在 JsonUtil 基线上用 rebuild() 追加缓存专用配置。
        //
        // 原实现使用 LaissezFaireSubTypeValidator（放行任意子类型），该类在 Jackson 3 中已收归包内可见，
        // 官方以此提示默认放行的多态反序列化存在风险。此处改用 BasicPolymorphicTypeValidator 保持与升级前
        // 等价的放行范围，未擅自收紧——收紧会导致存量缓存条目反序列化失败。
        // 后续如需加固，应先约束可反序列化的基类型范围，并配套清理存量缓存。
        return JsonUtil.newInstance().rebuild()
                .changeDefaultVisibility(vc -> vc.withVisibility(PropertyAccessor.ALL, JsonAutoDetect.Visibility.ANY))
                .activateDefaultTyping(
                        BasicPolymorphicTypeValidator.builder().allowIfBaseType(Object.class).build(),
                        DefaultTyping.NON_FINAL,
                        JsonTypeInfo.As.PROPERTY)
                .build();
    }
}
