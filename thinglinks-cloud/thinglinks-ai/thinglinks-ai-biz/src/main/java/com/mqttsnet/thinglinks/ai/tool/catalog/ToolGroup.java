package com.mqttsnet.thinglinks.ai.tool.catalog;

import java.util.List;

/**
 * 一个能力域的工具注册。
 *
 * <p>拆出这个接口是为了让装配层不再认识具体工具:它注入{@code List<ToolGroup>}把各组拼起来,
 * 加工具只动所属的那一组。拆之前 36 个工具的注册全平铺在一个类里,加一个要改四处
 * (import、构造参数、注册清单、方法体),而且同域的工具在文件里是散开的。
 *
 * <p>实现类按能力域分,不按下游服务分——与{@code ai.tool}的分包口径一致。
 *
 * <p><b>实现必须标 {@code @Component}</b>：{@link ToolCatalog} 注入的是
 * {@code List<ToolGroup>}，漏标的那一组不会报错，只是不在列表里——服务照常启动，
 * 工具静默少几个。这条由 {@code ToolGroupScanningTest} 守着。
 *
 * @author mqttsnet
 * @date 2026-08-22
 */
public interface ToolGroup {

    /**
     * 本组注册的全部工具。
     *
     * <p>返回的顺序就是工具清单里的顺序。
     */
    List<ToolDefinition> definitions();
}
