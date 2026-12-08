package com.mqttsnet.thinglinks.tds.engine;

/**
 * 建表 / 改表用的列定义。{@code type} 是<b>已翻成目标引擎方言</b>的类型串
 * （如 {@code Nullable(Float64)} / {@code DOUBLE FIELD}），XML 只负责摆位置，不做类型判断。
 *
 * @author mqttsnet
 */
public record ColumnDef(String name, String type) {
}
