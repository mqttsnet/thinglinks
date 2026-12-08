package com.mqttsnet.thinglinks.video.architecture;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.fail;

/**
 * 条件化 bean 的装配守卫。
 *
 * <p>接入协议的运行期组件大多挂着 {@code @ConditionalOnProperty}——协议没启用就不创建。
 * 一旦有个**无条件**的 {@code @Component} 注入了这种条件化 bean，编译期什么都看不出来，
 * 直到启动时 Spring 找不到依赖，整个服务起不来。
 *
 * <p>实际发生过：{@code Jt1078MediaHandler}（无条件）注入 {@code Jt1078RtpForwarder}
 * （条件为 {@code thinglinks.video.jt1078.enabled=true}），而 JT1078 默认关闭，
 * 于是 video-server 直接 APPLICATION FAILED TO START，连带所有协议都用不了。
 *
 * <p>这条约束靠人自觉守不住：加组件的人只关心自己这个协议开着的情况。
 *
 * @author mqttsnet
 */
class ConditionalBeanWiringTest {

    /**
     * 被扫描的源码根，相对本模块。
     */
    private static final List<Path> SOURCE_ROOTS = List.of(
            Path.of("../thinglinks-video-biz-protocol/src/main/java"),
            Path.of("../thinglinks-video-biz/src/main/java"),
            Path.of("../thinglinks-video-controller/src/main/java"));

    private static final Pattern BEAN_ANNOTATION =
            Pattern.compile("^@(Component|Service|RestController|Configuration)\\b", Pattern.MULTILINE);

    private static final Pattern CONDITION =
            Pattern.compile("@ConditionalOnProperty\\s*\\(([^)]*)\\)", Pattern.DOTALL);

    /**
     * 构造注入的字段：Lombok 的 {@code @RequiredArgsConstructor} 会把它们变成构造参数。
     */
    private static final Pattern FINAL_FIELD =
            Pattern.compile("^\\s*private\\s+final\\s+([A-Z][\\w.]*)\\s+\\w+\\s*;", Pattern.MULTILINE);

    @Test
    void anUnconditionalBeanMustNotDependOnAConditionalOne() throws IOException {
        Map<String, String> conditionByType = new HashMap<>();
        Map<String, String> sourceByType = new HashMap<>();
        Set<String> unconditionalBeans = new LinkedHashSet<>();

        for (Path root : SOURCE_ROOTS) {
            if (!Files.isDirectory(root)) {
                continue;
            }
            try (Stream<Path> files = Files.walk(root)) {
                for (Path file : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                    String source = Files.readString(file);
                    if (!BEAN_ANNOTATION.matcher(source).find()) {
                        continue;
                    }
                    String type = file.getFileName().toString().replace(".java", "");
                    sourceByType.put(type, source);
                    Matcher condition = CONDITION.matcher(source);
                    if (condition.find()) {
                        conditionByType.put(type, normalize(condition.group(1)));
                    } else {
                        unconditionalBeans.add(type);
                    }
                }
            }
        }

        List<String> violations = new ArrayList<>();
        for (String bean : unconditionalBeans) {
            Matcher field = FINAL_FIELD.matcher(sourceByType.get(bean));
            while (field.find()) {
                String dependency = simpleName(field.group(1));
                String dependencyCondition = conditionByType.get(dependency);
                if (dependencyCondition != null) {
                    violations.add("  %s（无条件）注入了 %s（条件: %s）"
                            .formatted(bean, dependency, dependencyCondition));
                }
            }
        }

        if (!violations.isEmpty()) {
            fail("""
                    无条件 bean 依赖了条件化 bean，条件不满足时服务会启动失败：
                    %s

                    修法二选一：给依赖方补上同样的 @ConditionalOnProperty，
                    或者把依赖改成 ObjectProvider / Optional 让它可缺席。
                    """.formatted(String.join("\n", violations)));
        }
    }

    /**
     * 取类型简单名，去掉可能的包前缀与泛型。
     *
     * @param rawType 源码里写的类型
     * @return 简单名
     */
    private String simpleName(String rawType) {
        int dot = rawType.lastIndexOf('.');
        return dot < 0 ? rawType : rawType.substring(dot + 1);
    }

    /**
     * 把条件表达式压成一行，便于在报错里展示。
     *
     * @param raw 注解参数原文
     * @return 压平后的文本
     */
    private String normalize(String raw) {
        return raw.replaceAll("\\s+", " ").trim();
    }
}
