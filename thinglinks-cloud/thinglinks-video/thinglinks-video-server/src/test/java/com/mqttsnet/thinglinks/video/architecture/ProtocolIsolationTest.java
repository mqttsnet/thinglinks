package com.mqttsnet.thinglinks.video.architecture;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * 接入协议之间的隔离守卫。
 *
 * <p>平台同时支持 GB28181 / JT1078 / ONVIF 三种接入协议，它们通过
 * {@code DeviceAccessProtocol} 策略接口和 {@code DeviceAccessProtocolFactory} 工厂接入，
 * 彼此不应该有任何直接依赖：改一个协议不能波及另一个。
 *
 * <p>这条约束靠人自觉守不住。它被打破时不会立刻报错——直到某天有人调整包结构，
 * 另一个协议突然编译不过，才发现两者早就缠在一起了。实际发生过两次：
 * <ul>
 *   <li>协议无关的 {@code StreamInfoService} 曾放在 {@code gb28181/session/} 下，
 *       JT1078 为了构建播放地址不得不 import GB28181 的包；</li>
 *   <li>{@code ChannelTypeEnum} 从 {@code enumeration.device} 移到
 *       {@code enumeration.gb28181} 时，引着它的 ONVIF 当场编译失败。</li>
 * </ul>
 *
 * <p>本用例扫描各协议目录下的 import，一旦发现跨协议引用就失败，把问题挡在引入的那一刻。
 * 协议共用的能力应当放在中立层（{@code service/}、{@code entity}、{@code protocol/}），
 * 而不是塞进某个协议的私有目录再让别人来取。
 */
class ProtocolIsolationTest {

    /** 协议目录名 → 该协议的包前缀。 */
    private static final Map<String, String> PROTOCOL_PACKAGES = Map.of(
            "gb28181", "com.mqttsnet.thinglinks.video.gb28181.",
            "jt1078", "com.mqttsnet.thinglinks.video.jt1078.",
            "onvif", "com.mqttsnet.thinglinks.video.onvif.");

    /** 协议实现所在模块，相对测试模块的位置。 */
    private static final Path PROTOCOL_SOURCE_ROOT = Path.of(
            "..", "thinglinks-video-biz-protocol", "src", "main", "java",
            "com", "mqttsnet", "thinglinks", "video");

    private static final Pattern IMPORT_LINE =
            Pattern.compile("^\\s*import\\s+(static\\s+)?([\\w.]+)\\s*;");

    @Test
    void protocolsDoNotImportEachOther() throws IOException {
        Path root = PROTOCOL_SOURCE_ROOT;
        assertTrue(Files.isDirectory(root),
                "协议源码目录不存在，本用例的路径假设已失效: " + root.toAbsolutePath().normalize());

        List<String> violations = new ArrayList<>();
        for (String protocol : new TreeMap<>(PROTOCOL_PACKAGES).keySet()) {
            Path dir = root.resolve(protocol);
            if (!Files.isDirectory(dir)) {
                continue;
            }
            try (Stream<Path> files = Files.walk(dir)) {
                for (Path file : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                    collectCrossProtocolImports(protocol, file, violations);
                }
            }
        }

        if (!violations.isEmpty()) {
            fail("协议之间出现了直接依赖，改一个协议会波及另一个。\n"
                    + "共用能力请放到中立层（service/ 或 entity），不要放在某个协议的私有目录里：\n  "
                    + String.join("\n  ", violations));
        }
    }

    private void collectCrossProtocolImports(String owner, Path file, List<String> violations)
            throws IOException {
        List<String> lines = Files.readAllLines(file);
        for (int i = 0; i < lines.size(); i++) {
            Matcher matcher = IMPORT_LINE.matcher(lines.get(i));
            if (!matcher.find()) {
                continue;
            }
            String imported = matcher.group(2);
            for (Map.Entry<String, String> entry : PROTOCOL_PACKAGES.entrySet()) {
                if (entry.getKey().equals(owner)) {
                    continue;
                }
                if (imported.startsWith(entry.getValue())) {
                    violations.add(String.format(Locale.ROOT, "%s 引用了 %s：%s:%d → %s",
                            owner, entry.getKey(), file.getFileName(), i + 1, imported));
                }
            }
        }
    }

    /**
     * 业务层不得绕过工厂直接依赖某个协议实现。
     *
     * <p>{@code DeviceAccessProtocolFactory} 存在的意义就是让调用方只认
     * {@code DeviceAccessProtocol} 接口。一旦有人图省事写下
     * {@code @Autowired Gb28181AccessProtocol}，这段代码就只对一种协议成立——
     * 换接入方式时它不会报错，只会在运行期取不到设备或走错分支。
     *
     * <p>允许出现具体实现类名的只有三处：工厂自身（它要注册所有实现）、
     * 实现类各自的文件、以及接口的 javadoc 引用。
     */
    @Test
    void businessCodeGoesThroughTheFactoryNotConcreteProtocols() throws IOException {
        Path root = Path.of("..", "thinglinks-video-biz-protocol", "src", "main", "java",
                "com", "mqttsnet", "thinglinks", "video");
        assertTrue(Files.isDirectory(root), "协议源码目录不存在: " + root.toAbsolutePath().normalize());

        Pattern concreteProtocol = Pattern.compile(
                "\\b(Gb28181|Jt1078|Onvif|Rtsp)AccessProtocol\\b");
        Set<String> allowedFileNames = Set.of(
                "DeviceAccessProtocolFactory.java", "DeviceAccessProtocol.java",
                "Gb28181AccessProtocol.java",
                "Jt1078AccessProtocol.java", "OnvifAccessProtocol.java", "RtspAccessProtocol.java");

        List<String> violations = new ArrayList<>();
        try (Stream<Path> files = Files.walk(root)) {
            for (Path file : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                if (allowedFileNames.contains(file.getFileName().toString())) {
                    continue;
                }
                List<String> lines = Files.readAllLines(file);
                for (int i = 0; i < lines.size(); i++) {
                    String line = lines.get(i);
                    String trimmed = line.stripLeading();
                    if (trimmed.startsWith("*") || trimmed.startsWith("//") || trimmed.startsWith("/*")) {
                        continue;   // 注释里提到实现类名是允许的
                    }
                    if (concreteProtocol.matcher(line).find()) {
                        violations.add(String.format(Locale.ROOT, "%s:%d → %s",
                                file.getFileName(), i + 1, trimmed));
                    }
                }
            }
        }

        if (!violations.isEmpty()) {
            fail("业务代码直接依赖了具体协议实现，请改为经 DeviceAccessProtocolFactory 取 DeviceAccessProtocol：\n  "
                    + String.join("\n  ", violations));
        }
    }

    /**
     * 协议包名不应出现在切面表达式等字符串里。
     *
     * <p>这类引用编译器查不出来：移包之后表达式静默失配，切面不再生效，
     * 而"日志少了几条"没人会察觉。{@code LampLogAspect} 曾以字符串写死
     * {@code video.gb28181.session.StreamInfoService}，正是这个形态。
     */
    @Test
    void aspectExpressionsDoNotHardcodeProtocolPackages() throws IOException {
        Path aspectRoot = Path.of("..", "..", "thinglinks-public", "thinglinks-common-config",
                "src", "main", "java");
        if (!Files.isDirectory(aspectRoot)) {
            return;   // 该模块不在本次构建范围内，跳过
        }

        List<String> violations = new ArrayList<>();
        Set<String> protocolPrefixes = Set.copyOf(PROTOCOL_PACKAGES.values());
        try (Stream<Path> files = Files.walk(aspectRoot)) {
            for (Path file : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                List<String> lines = Files.readAllLines(file);
                for (int i = 0; i < lines.size(); i++) {
                    String line = lines.get(i);
                    if (line.stripLeading().startsWith("*") || line.stripLeading().startsWith("//")) {
                        continue;   // 注释里提到包名是允许的
                    }
                    if (!line.contains("\"")) {
                        continue;
                    }
                    for (String prefix : protocolPrefixes) {
                        if (line.contains(prefix)) {
                            violations.add(String.format(Locale.ROOT, "%s:%d 硬编码了协议包名 → %s",
                                    file.getFileName(), i + 1, line.trim()));
                        }
                    }
                }
            }
        }

        if (!violations.isEmpty()) {
            fail("字符串里硬编码了协议包名，移包时不会报错但会静默失效：\n  "
                    + String.join("\n  ", violations));
        }
    }
}
