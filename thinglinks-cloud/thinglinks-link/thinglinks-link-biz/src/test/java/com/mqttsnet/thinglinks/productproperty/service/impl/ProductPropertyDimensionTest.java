package com.mqttsnet.thinglinks.productproperty.service.impl;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 数值属性的量程必填。
 *
 * <p>前端已按数据类型隐藏了不该出现的字段，但那只是引导——导入、脚本、第三方直调都绕得过去，
 * 所以这一层必须在服务端。
 *
 * <p>这里<b>只验必填，不验拒绝</b>：字段该不该出现由录入界面决定，不由保存接口决定。
 * 拒绝会让存量里字段不干净的记录一被编辑就存不回去，代价远大于它拦下的那点噪音。
 *
 * @author mqttsnet
 * @date 2026-08-24
 */
class ProductPropertyDimensionTest {

    private static void check(String datatype, String min, String max) {
        ProductPropertyServiceImpl.checkedDimension(datatype, min, max);
    }

    @Test
    void 数值属性必须有量程() {
        assertDoesNotThrow(() -> check("int", "-20", "80"));
        assertDoesNotThrow(() -> check("decimal", "0", "60"));
    }

    /**
     * 缺量程时判不出「阈值按 42V 配、而设备实际工作在 26~29V」这类量纲错配，
     * 而那是告警误报最主要的成因。
     */
    @Test
    void 数值属性缺量程要拦住() {
        assertTrue(message(() -> check("int", null, "80")).contains("最小值"));
        assertTrue(message(() -> check("int", "-20", null)).contains("最大值"));
        assertTrue(message(() -> check("decimal", "", "")).contains("最小值"));
    }

    @Test
    void 非数值属性不要求量程() {
        assertDoesNotThrow(() -> check("string", null, null));
        assertDoesNotThrow(() -> check("bool", null, null));
        assertDoesNotThrow(() -> check("DateTime", null, null));
        assertDoesNotThrow(() -> check("jsonObject", null, null));
    }

    /**
     * 存量里确实有「布尔属性带量程」这类记录。不拦——拦了它们就再也存不回去，
     * 而用户往往只是想改个名字。
     */
    @Test
    void 非数值属性带了量程也放行() {
        assertDoesNotThrow(() -> check("bool", "0", "1"));
        assertDoesNotThrow(() -> check("string", "1", "10"));
    }

    private static String message(Runnable action) {
        return assertThrows(RuntimeException.class, action::run).getMessage();
    }
}
