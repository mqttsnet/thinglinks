package com.mqttsnet.thinglinks.ai.tool.catalog;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.module.SimpleModule;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.fasterxml.jackson.datatype.jsr310.ser.LocalDateSerializer;
import com.fasterxml.jackson.datatype.jsr310.ser.LocalDateTimeSerializer;
import com.fasterxml.jackson.datatype.jsr310.ser.LocalTimeSerializer;
import com.mqttsnet.basic.utils.DateUtils;

/**
 * 工具返回值的序列化配置。
 *
 * <p><b>不复用 Spring 容器里的 ObjectMapper</b>，两个原因：一是 Boot 4.1 装配的是
 * Jackson 3（{@code tools.jackson}），而这里要的是 Jackson 2；二是应用的全局序列化约定
 * （如 Long 转字符串）不该渗进给模型看的报文。
 *
 * <p>时间格式对齐平台的 {@code LampJacksonModule}（{@code yyyy-MM-dd HH:mm:ss}），
 * 不另立一套：同一个 {@code created_time} 在控制台、MCP 客户端与聊天台必须长得一样。
 * 不能直接复用那个模块——它是 {@code tools.jackson}（Jackson 3），而这里是
 * {@code com.fasterxml}（Jackson 2），这也正是本类要独立存在的原因。
 *
 * <p>这段配置属于能力层而不是 MCP 协议适配层：日期格式是工具返回值的约定，与用哪个协议出去无关。
 *
 * @author mqttsnet
 * @date 2026-08-22
 */
public final class ToolJson {

    private ToolJson() {
    }

    public static ObjectMapper create() {
        SimpleModule platformDateModule = new SimpleModule()
                .addSerializer(LocalDateTime.class, new LocalDateTimeSerializer(
                        DateTimeFormatter.ofPattern(DateUtils.DEFAULT_DATE_TIME_FORMAT)))
                .addSerializer(LocalDate.class, new LocalDateSerializer(
                        DateTimeFormatter.ofPattern(DateUtils.DEFAULT_DATE_FORMAT)))
                .addSerializer(LocalTime.class, new LocalTimeSerializer(
                        DateTimeFormatter.ofPattern(DateUtils.DEFAULT_TIME_FORMAT)));

        return new ObjectMapper()
                // 工具返回值普遍带 LocalDateTime，不注册该模块会在序列化时抛
                // "Java 8 date/time type not supported"，且只在字段非空时才触发
                .registerModule(new JavaTimeModule())
                .registerModule(platformDateModule);
    }
}
