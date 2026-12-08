package com.mqttsnet.thinglinks.ai.tool.catalog;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AssignableTypeFilter;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 每个 {@link ToolGroup} 实现都必须能被组件扫描发现。
 *
 * <p>这是拆分带来的新失败面，且是静默的：{@link ToolCatalog} 注入的是
 * {@code List<ToolGroup>}，漏标 {@code @Component} 的那一组不会报错，
 * 只是不在列表里——服务照常启动，<b>每个出口</b>拿到的工具都静默少几个，
 * 而少掉的那几个恰恰没人会去工具清单里逐个数。
 *
 * <p>拆分前不存在这个问题：36 个工具写死在一次注册调用里，漏一个是编译错误。
 * 用扫描换来的可扩展性，代价就是这条得靠测试守。
 *
 * @author mqttsnet
 * @date 2026-08-22
 */
class ToolGroupScanningTest {

    private static final String PACKAGE = "com.mqttsnet.thinglinks.ai.tool.catalog";

    /**
     * 扫出包里全部 {@link ToolGroup} 实现，<b>不看注解</b>——正是要拿它和「Spring 认得的那些」比。
     */
    private static Set<Class<?>> allImplementations() {
        ClassPathScanningCandidateComponentProvider scanner =
                new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AssignableTypeFilter(ToolGroup.class));
        Set<Class<?>> found = new java.util.LinkedHashSet<>();
        for (BeanDefinition definition : scanner.findCandidateComponents(PACKAGE)) {
            try {
                found.add(Class.forName(definition.getBeanClassName()));
            } catch (ClassNotFoundException e) {
                throw new IllegalStateException("扫到了加载不了的类：" + definition.getBeanClassName(), e);
            }
        }
        return found;
    }

    @Test
    void 每个能力域都标了组件注解否则会被静默漏掉() {
        List<String> missing = allImplementations().stream()
                .filter(type -> type.getAnnotation(Component.class) == null)
                .map(Class::getSimpleName)
                .sorted()
                .toList();

        assertTrue(missing.isEmpty(),
                () -> "这些 ToolGroup 没标 @Component，组件扫描发现不了，"
                        + "它们注册的工具会在工具清单里静默消失：" + missing);
    }

    /**
     * 反过来也要成立：包里新增了一组，而 {@link ToolCatalogTest} 的清单没跟上，
     * 那边的几条断言就照不到新组的工具（描述过短、没进编排说明都验不到）。
     */
    @Test
    void 扫到的能力域与测试清单一致() {
        Set<String> scanned = new TreeSet<>(allImplementations().stream()
                .map(Class::getSimpleName).toList());
        Set<String> inTest = new TreeSet<>(ToolCatalogTest.toolGroups().stream()
                .map(group -> group.getClass().getSimpleName()).toList());

        assertEquals(scanned, inTest,
                "包里的 ToolGroup 与 ToolCatalogTest 的清单对不上，"
                        + "新增的那一组没有被任何断言覆盖");
    }
}
