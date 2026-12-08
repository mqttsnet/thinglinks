package com.mqttsnet.thinglinks.ai.mcp;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.ai.tool.catalog.ToolGroup;
import com.mqttsnet.thinglinks.ai.tool.iot.device.ThingModelTool;
import com.mqttsnet.thinglinks.ai.tool.platform.identity.IdentityTool;
import com.mqttsnet.thinglinks.link.facade.ProductMcpFacade;
import com.mqttsnet.thinglinks.product.vo.param.ProductParamVO;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AssignableTypeFilter;

import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 装出<b>真实的</b>全部 {@link ToolGroup}，下游一律替身。
 *
 * <p>协议层的用例大多用合成工具就够了——转换逻辑与业务无关。但有两件事只有真工具能验：
 * 一是 SDK 2.x 起会拿 JSON Schema 2020-12 元模式校验每个工具的内嵌 schema（SEP-1613），
 * 不合法的那条在 {@code McpServer.build()} 抛异常，<b>表现是服务起不来</b>；
 * 二是升级前后工具清单必须一条不少，而合成工具证明不了这一点。
 *
 * <p>用扫描 + 反射而不是逐个 new：能力域是会增加的，写死一张表意味着新增的那一组
 * 悄悄不在测试里——正是 {@code ToolGroupScanningTest} 在能力层挡的同一类问题。
 *
 * @author mqttsnet
 * @date 2026-09-03
 */
final class RealToolGroups {

    private static final String PACKAGE = "com.mqttsnet.thinglinks.ai.tool.catalog";

    /**
     * 必须用真身而不是替身的那几个工具。
     *
     * <p>{@link IdentityTool} 没有下游，它读的就是 {@code ContextUtil} 那个 ThreadLocal——
     * 替身化之后 {@code check_mcp_connection} 回一个空 map，而「回调有没有跑在调用线程上」
     * 恰恰只能从它的返回值看出来，换替身等于把这条用例测空。
     */
    private static final Map<Class<?>, Supplier<?>> REAL_INSTANCES =
            Map.of(IdentityTool.class, IdentityTool::new);

    private RealToolGroups() {
    }

    /**
     * 扫出包里全部能力域并逐个装配。
     *
     * <p>按类名排序只为让工具清单的顺序稳定：{@link com.mqttsnet.thinglinks.ai.tool.catalog.ToolCatalog}
     * 保序，扫描顺序不保证，不排序的话断言消息会随机漂。
     */
    static List<ToolGroup> all() {
        ClassPathScanningCandidateComponentProvider scanner =
                new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AssignableTypeFilter(ToolGroup.class));

        List<ToolGroup> groups = new ArrayList<>();
        scanner.findCandidateComponents(PACKAGE).stream()
                .map(BeanDefinition::getBeanClassName)
                .sorted(Comparator.naturalOrder())
                .forEach(className -> groups.add(instantiate(className)));
        return List.copyOf(groups);
    }

    /**
     * 每个工具依赖的 Facade 都是替身，所以工具本身也可以直接替身——
     * 能力域只是把工具的方法引用包进 {@code ToolDefinition}，构造期不会调到它们。
     */
    private static ToolGroup instantiate(String className) {
        try {
            Class<?> type = Class.forName(className);
            Constructor<?> constructor = type.getDeclaredConstructors()[0];
            Object[] arguments = new Object[constructor.getParameterCount()];
            for (int i = 0; i < arguments.length; i++) {
                Class<?> parameterType = constructor.getParameterTypes()[i];
                Supplier<?> real = REAL_INSTANCES.get(parameterType);
                arguments[i] = real == null ? mock(parameterType) : real.get();
            }
            constructor.setAccessible(true);
            return (ToolGroup) constructor.newInstance(arguments);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("装不出能力域 " + className
                    + "，多半是它的构造参数不能被替身化", e);
        }
    }

    /**
     * 资源面单独要一个<b>真的</b> {@link ThingModelTool}：资源读取会真的走进它，
     * 替身回 null 只能证明路由通了，证明不了序列化那一段。
     */
    static ThingModelTool thingModelTool() {
        ProductMcpFacade facade = mock(ProductMcpFacade.class);
        when(facade.getThingModel(anyString())).thenReturn(R.success(ProductParamVO.builder()
                .productIdentification("demo").productName("温控器").services(List.of()).build()));
        return new ThingModelTool(facade);
    }
}
