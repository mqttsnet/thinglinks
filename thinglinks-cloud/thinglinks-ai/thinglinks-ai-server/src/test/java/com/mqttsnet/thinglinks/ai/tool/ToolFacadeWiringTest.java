package com.mqttsnet.thinglinks.ai.tool;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 工具依赖的每个 Facade，都必须在 ai-server 的运行时 classpath 上有 cloud-impl 实现。
 *
 * <p><b>典型错误</b>：给工具接入 rule 时只往 ai-biz 加了 {@code thinglinks-rule-api}——
 * 编译完全通过（ai-biz 只需要接口），但 ai-server 少了 {@code thinglinks-rule-cloud-impl}，
 * 启动时才因为找不到 {@code RuleOpenInnerFacade} 的实现而整个上下文失败。
 * 编译期、单元测试都照不到这一层，只有启动时才暴露。
 *
 * <p>所以这里按类名直接断言实现类可加载。断言的是「模块依赖有没有配全」这件事本身，
 * 用 {@code Class.forName} 而不是启动容器，是为了让它跑得足够快、能留在常规测试里。
 *
 * <p>新工具接入新的下游服务时，把对应的 Facade 与实现类加进下面这张表。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
class ToolFacadeWiringTest {

    /**
     * key = 工具侧注入的 Facade 接口，value = 对应 cloud-impl 里的实现类。
     * 两个都写全名：接口来自 {@code *-api}，实现来自 {@code *-cloud-impl}，
     * 只依赖前者正是这个用例要挡的错误。
     */
    private static final Map<String, String> FACADE_TO_IMPL = Map.ofEntries(
            Map.entry("com.mqttsnet.thinglinks.rule.facade.RuleOpenInnerFacade",
                    "com.mqttsnet.thinglinks.rule.facade.impl.RuleOpenInnerFacadeImpl"),
            Map.entry("com.mqttsnet.thinglinks.link.facade.ProductMcpFacade",
                    "com.mqttsnet.thinglinks.link.facade.impl.ProductMcpFacadeImpl"),
            Map.entry("com.mqttsnet.thinglinks.rule.facade.RuleMcpFacade",
                    "com.mqttsnet.thinglinks.rule.facade.impl.RuleMcpFacadeImpl"),
            Map.entry("com.mqttsnet.thinglinks.link.facade.DeviceMcpFacade",
                    "com.mqttsnet.thinglinks.link.facade.impl.DeviceMcpFacadeImpl"),
            Map.entry("com.mqttsnet.thinglinks.link.facade.DeviceOpenInnerFacade",
                    "com.mqttsnet.thinglinks.link.facade.impl.DeviceOpenInnerFacadeImpl"),
            Map.entry("com.mqttsnet.thinglinks.link.facade.ProductOpenInnerFacade",
                    "com.mqttsnet.thinglinks.link.facade.impl.ProductOpenInnerFacadeImpl"),
            Map.entry("com.mqttsnet.thinglinks.link.facade.OtaOpenInnerFacade",
                    "com.mqttsnet.thinglinks.link.facade.impl.OtaOpenInnerFacadeImpl"),
            Map.entry("com.mqttsnet.thinglinks.view.facade.ViewProjectMcpFacade",
                    "com.mqttsnet.thinglinks.view.facade.impl.ViewProjectMcpFacadeImpl"),
            Map.entry("com.mqttsnet.thinglinks.oauth.facade.StpPermissionFacade",
                    "com.mqttsnet.thinglinks.oauth.facade.impl.StpPermissionFacadeImpl"),
            Map.entry("com.mqttsnet.thinglinks.system.facade.DefTenantFacade",
                    "com.mqttsnet.thinglinks.system.facade.impl.DefTenantFacadeImpl"),
            Map.entry("com.mqttsnet.thinglinks.system.facade.DefUserFacade",
                    "com.mqttsnet.thinglinks.system.facade.impl.DefUserFacadeImpl"),
            Map.entry("com.mqttsnet.thinglinks.system.facade.DefApplicationFacade",
                    "com.mqttsnet.thinglinks.system.facade.impl.DefApplicationFacadeImpl"),
            Map.entry("com.mqttsnet.thinglinks.system.facade.DefLoginLogFacade",
                    "com.mqttsnet.thinglinks.system.facade.impl.DefLoginLogFacadeImpl"),
            Map.entry("com.mqttsnet.thinglinks.base.facade.BaseEmployeeFacade",
                    "com.mqttsnet.thinglinks.base.facade.impl.BaseEmployeeFacadeImpl"),
            Map.entry("com.mqttsnet.thinglinks.base.facade.BaseOperationLogFacade",
                    "com.mqttsnet.thinglinks.base.facade.impl.BaseOperationLogFacadeImpl"),
            Map.entry("com.mqttsnet.thinglinks.msg.facade.MsgFacade",
                    "com.mqttsnet.thinglinks.msg.facade.impl.MsgFacadeImpl"));

    @Test
    void 每个工具依赖的Facade都有可用的实现在运行时classpath上() {
        List<String> missing = FACADE_TO_IMPL.entrySet().stream()
                .filter(entry -> !loadable(entry.getValue()))
                .map(entry -> {
                    String facade = entry.getKey();
                    String simple = facade.substring(facade.lastIndexOf('.') + 1);
                    return simple + " 缺实现 " + entry.getValue();
                })
                .sorted()
                .toList();

        assertTrue(missing.isEmpty(),
                () -> "ai-server 的 pom 少了对应的 *-cloud-impl 依赖，启动时会因找不到 Facade 实现而失败：\n  "
                        + String.join("\n  ", missing));
    }

    /**
     * 反过来也要成立：接口在而实现不在，才是这个用例要抓的形态。
     * 接口本身都加载不了说明表写错了（类名拼错、模块改名），用例会静默永远通过。
     */
    @Test
    void 表里的Facade接口本身都能加载() {
        String broken = FACADE_TO_IMPL.keySet().stream()
                .filter(facade -> !loadable(facade))
                .collect(Collectors.joining(", "));

        assertTrue(broken.isEmpty(),
                () -> "这些 Facade 接口加载不了，FACADE_TO_IMPL 里的类名可能已经过时：" + broken);
    }

    private static boolean loadable(String className) {
        try {
            Class.forName(className, false, ToolFacadeWiringTest.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }
}
