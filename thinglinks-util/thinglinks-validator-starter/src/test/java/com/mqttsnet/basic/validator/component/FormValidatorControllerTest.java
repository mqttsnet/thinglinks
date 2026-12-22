package com.mqttsnet.basic.validator.component;

import com.mqttsnet.basic.validator.model.ConstraintInfo;
import com.mqttsnet.basic.validator.model.FieldValidatorDesc;
import org.junit.jupiter.api.Test;

import java.util.Collection;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class FormValidatorControllerTest {

    private static final String CHINESE = "AES初始化向量未配置";

    private static String message(Collection<FieldValidatorDesc> fields) {
        return (String) fields.iterator().next().getConstraints().getFirst().getAttrs().get("message");
    }

    private static List<FieldValidatorDesc> fields(String message) {
        ConstraintInfo constraint = new ConstraintInfo().setType("Range").setAttrs(Map.of("message", message, "max", 20));
        return List.of(new FieldValidatorDesc().setField("name").setFieldType("String").setConstraints(List.of(constraint)));
    }

    @Test
    void 没有译文时保留原文和其他属性() {
        Collection<FieldValidatorDesc> result = FormValidatorController.translateMessages(fields("没有收录的提示"), "en-US");
        assertEquals("没有收录的提示", message(result));
        assertEquals(20, result.iterator().next().getConstraints().getFirst().getAttrs().get("max"));
        assertEquals("name", result.iterator().next().getField());
    }

    @Test
    void 转换后不改动缓存里的原文() {
        List<FieldValidatorDesc> source = fields(CHINESE);
        String english = message(FormValidatorController.translateMessages(source, "en-US"));
        assertEquals(CHINESE, message(source));
        assertEquals(CHINESE, message(FormValidatorController.translateMessages(source, "zh-CN")));
        assertEquals(false, english.equals(CHINESE));
    }
}
