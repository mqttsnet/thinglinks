package com.mqttsnet.basic.xss.converter;

import cn.hutool.core.util.StrUtil;
import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.ValueSerializer;
import tools.jackson.databind.SerializationContext;
import com.mqttsnet.basic.xss.utils.XssUtils;
import lombok.extern.slf4j.Slf4j;

/**
 * 基于xss的 json 序列化器
 * 在本项目中，没有使用该类
 *
 * @author mqttsnet
 * @date 2019/06/28
 */
@Slf4j
public class XssStringJsonSerializer extends ValueSerializer<String> {
    @Override
    public Class<String> handledType() {
        return String.class;
    }

    @Override
    public void serialize(String value, JsonGenerator jsonGenerator,
                          SerializationContext serializerProvider) {
        if (StrUtil.isEmpty(value)) {
            return;
        }
        try {
            String encodedValue = XssUtils.xssClean(value, null);
            jsonGenerator.writeString(encodedValue);
        } catch (Exception e) {
            log.error("序列化失败:[{}]", value, e);
        }
    }

}
