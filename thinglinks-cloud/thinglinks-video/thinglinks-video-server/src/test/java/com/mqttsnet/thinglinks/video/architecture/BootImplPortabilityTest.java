package com.mqttsnet.thinglinks.video.architecture;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.fail;

/**
 * boot-impl 的可移植性守卫。
 *
 * <p>{@code thinglinks-video-boot-impl} 会被同时装配进 video-server 和 iot-executor 两个宿主，
 * 但它只声明依赖 {@code thinglinks-video-biz}。如果它的 bean 硬依赖了一个实现只存在于
 * {@code biz-protocol} 的类型，video-server 那边能装上，iot-executor 那边就找不到 bean，
 * 整个执行器 APPLICATION FAILED TO START——连带所有定时任务停摆。
 *
 * <p>实际发生过：{@code VideoJobHandlerFacadeImpl} 加了 {@code OnvifAlarmSubscriptionService}
 * 构造参数（实现在 biz-protocol），executor 随即起不来，媒体节点心跳停止，
 * 表现为所有播放报「流媒体服务器离线」——离故障点已经隔了三层。
 *
 * <p>正确做法是把这类依赖声明成 {@code ObjectProvider}，让它在装不到实现的宿主里可缺席。
 *
 * @author mqttsnet
 */
class BootImplPortabilityTest {

    private static final Path BOOT_IMPL =
            Path.of("../thinglinks-video-facade/thinglinks-video-boot-impl/src/main/java");

    private static final Path PROTOCOL_ONLY =
            Path.of("../thinglinks-video-biz-protocol/src/main/java");

    /**
     * 构造注入的字段。{@code ObjectProvider<X>} / {@code Optional<X>} 不在此列——
     * 它们本来就是「可缺席」的写法。
     */
    private static final Pattern HARD_FINAL_FIELD =
            Pattern.compile("^\\s*private\\s+final\\s+(?!ObjectProvider|Optional)([A-Z][\\w]*)\\s+\\w+\\s*;",
                    Pattern.MULTILINE);

    @Test
    void bootImplMustNotHardRequireBeansOnlyImplementedInProtocolModule() throws IOException {
        // 判据不是「类型定义在哪」，而是「实现装不装得到」：
        // 接口放在 biz（executor 可达）但唯一实现在 biz-protocol，照样找不到 bean。
        Set<String> implementedInProtocol = typesImplementedUnder(PROTOCOL_ONLY);
        Set<String> implementedElsewhere = typesImplementedUnder(
                Path.of("../thinglinks-video-biz/src/main/java"));
        implementedElsewhere.addAll(typesImplementedUnder(BOOT_IMPL));

        List<String> violations = new ArrayList<>();
        if (!Files.isDirectory(BOOT_IMPL)) {
            return;
        }
        try (Stream<Path> files = Files.walk(BOOT_IMPL)) {
            for (Path file : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                Matcher field = HARD_FINAL_FIELD.matcher(Files.readString(file));
                while (field.find()) {
                    String type = field.group(1);
                    if (implementedInProtocol.contains(type) && !implementedElsewhere.contains(type)) {
                        violations.add("  %s 硬依赖 %s——其唯一实现在 biz-protocol"
                                .formatted(file.getFileName(), type));
                    }
                }
            }
        }

        if (!violations.isEmpty()) {
            fail("""
                    boot-impl 硬依赖了实现只在 biz-protocol 的类型，
                    iot-executor 装配时会找不到 bean 而启动失败：
                    %s

                    改成 ObjectProvider<T> 并在使用处 getIfAvailable() 判空。
                    """.formatted(String.join("\n", violations)));
        }
    }

    /**
     * 收集某个源码根下被 implements 的接口名。
     *
     * @param root 源码根
     * @return 接口简名集合
     */
    private Set<String> typesImplementedUnder(Path root) throws IOException {
        Set<String> names = new LinkedHashSet<>();
        if (!Files.isDirectory(root)) {
            return names;
        }
        Pattern implementsClause = Pattern.compile("\\bimplements\\s+([^{]+)\\{");
        try (Stream<Path> files = Files.walk(root)) {
            for (Path file : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                Matcher m = implementsClause.matcher(Files.readString(file));
                while (m.find()) {
                    for (String raw : m.group(1).split(",")) {
                        String name = raw.trim().replaceAll("<.*", "").trim();
                        int dot = name.lastIndexOf('.');
                        if (dot >= 0) {
                            name = name.substring(dot + 1);
                        }
                        if (!name.isEmpty()) {
                            names.add(name);
                        }
                    }
                }
            }
        }
        return names;
    }

    /**
     * 收集某个源码根下声明的所有顶层类型名。
     *
     * @param root 源码根
     * @return 类型简名集合
     */
    private Set<String> typeNamesUnder(Path root) throws IOException {
        Set<String> names = new LinkedHashSet<>();
        if (!Files.isDirectory(root)) {
            return names;
        }
        try (Stream<Path> files = Files.walk(root)) {
            files.filter(p -> p.toString().endsWith(".java"))
                    .forEach(p -> names.add(p.getFileName().toString().replace(".java", "")));
        }
        return names;
    }
}
