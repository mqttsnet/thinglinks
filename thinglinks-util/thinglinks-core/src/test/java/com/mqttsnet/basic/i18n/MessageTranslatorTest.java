package com.mqttsnet.basic.i18n;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class MessageTranslatorTest {

    private final MessageTranslator.Catalog catalog = new MessageTranslator.Catalog(Map.of(
            "企业已过期", "The enterprise has expired",
            "产品名称", "Product name",
            "请填写名称", "Enter the name",
            "{0}不能为空", "{0} is required",
            "{0}长度不能超过{1}", "{0} cannot exceed {1} characters",
            "目标版本不存在:product={0}, version={1}", "Version {1} of product {0} does not exist",
            "{0}失败", "{0} failed",
            "发送{0}失败", "Failed to send {0}"));

    private String en(String message) {
        return catalog.translate(message, 0);
    }

    @Test
    void 固定提示直接查表() {
        assertEquals("The enterprise has expired", en("企业已过期"));
    }

    @Test
    void 占位内容原样带入_顺序可以调换() {
        assertEquals("Version 1.0 of product p-1 does not exist", en("目标版本不存在:product=p-1, version=1.0"));
        assertEquals("Failed to send $1\\x", en("发送$1\\x失败"));
    }

    @Test
    void 占位内容本身是提示时一起转换() {
        assertEquals("Product name cannot exceed 100 characters", en("产品名称长度不能超过100"));
    }

    @Test
    void 更具体的模板优先() {
        assertEquals("Failed to send INVITE", en("发送INVITE失败"));
    }

    @Test
    void 多条校验提示逐条转换() {
        assertEquals("Enter the name; Product name is required", en("请填写名称;产品名称不能为空"));
    }

    @Test
    void 没有译文时返回原文() {
        assertEquals("三号楼配电间", en("三号楼配电间"));
        assertEquals("企业已过期", MessageTranslator.translate("企业已过期", null));
        assertEquals("企业已过期", MessageTranslator.translate("企业已过期", "zh-CN"));
        assertEquals("ok", MessageTranslator.translate("ok", "en-US"));
        assertNull(MessageTranslator.translate(null, "en-US"));
    }

    @Test
    void 打包的对照表可以加载() {
        assertEquals("The system is busy. Try again later", MessageTranslator.translate("系统繁忙，请稍候再试", "en-US"));
    }
}
