package com.mqttsnet.thinglinks.generator.utils;

import com.mqttsnet.basic.base.request.DownloadVO;
import com.mqttsnet.basic.database.properties.DatabaseProperties;
import com.mqttsnet.thinglinks.generator.enumeration.ProjectTypeEnum;
import com.mqttsnet.thinglinks.generator.vo.save.ProjectGeneratorVO;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.function.UnaryOperator;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProjectTemplateCompatibilityTest {

    @Test
    void cloudProjectUsesSpringBoot4ApplicationAndHttpServiceDependencies() throws IOException {
        Map<String, String> files = generateCloudProject();

        String application = file(files,
                "thinglinks-demo/thinglinks-demo-server/src/main/java/com/mqttsnet/thinglinks/DemoServerApplication.java");
        assertFalse(application.contains("EnableFeignClients"));
        assertFalse(application.contains("EnableDiscoveryClient"));
        assertFalse(application.contains("org.springframework.boot.SpringApplication"));
        assertFalse(application.contains("org.springframework.context.annotation.Configuration"));
        assertEquals(1, count(application, "import java.net.UnknownHostException;"));

        String cloudPom = file(files,
                "thinglinks-demo/thinglinks-demo-facade/thinglinks-demo-cloud-impl/pom.xml");
        assertTrue(cloudPom.contains("<artifactId>spring-boot-restclient</artifactId>"));
        assertFalse(cloudPom.contains("spring-cloud-starter-openfeign"));

        String bizPom = file(files, "thinglinks-demo/thinglinks-demo-biz/pom.xml");
        assertTrue(bizPom.contains("<artifactId>spring-boot-starter-web</artifactId>"));
        assertFalse(bizPom.contains("<artifactId>spring-boot-starter-tomcat</artifactId>"));
    }

    @Test
    void cloudProjectReliesOnSharedConfigurationInsteadOfGeneratingDuplicates() throws IOException {
        Map<String, String> files = generateCloudProject();
        String configPath = "thinglinks-demo/thinglinks-demo-server/src/main/java/com/mqttsnet/thinglinks/demo/config/";

        assertFalse(files.containsKey(configPath + "DemoWebConfiguration.java"));
        assertFalse(files.containsKey(configPath + "DemoExceptionConfiguration.java"));
        assertFalse(files.containsKey(configPath + "DemoMybatisConfiguration.java"));
    }

    /**
     * 基础包与业务包相同时不应生成重复的扫描项，且共享包一律引用 BizConstant 常量：
     * 写死字面量后常量再改，已生成的服务扫不到新包，编译期发现不了。
     */
    @Test
    void componentScanIsDeduplicatedWhenParentEqualsBusinessPackage() throws IOException {
        Map<String, String> files = generateCloudProject();

        String application = file(files,
                "thinglinks-demo/thinglinks-demo-server/src/main/java/com/mqttsnet/thinglinks/DemoServerApplication.java");
        assertTrue(application.contains("@ComponentScan({UTIL_PACKAGE, BUSINESS_PACKAGE})"),
                () -> "共享扫描包未引用 BizConstant 常量:\n" + application);
        assertTrue(application.contains(
                "import static com.mqttsnet.thinglinks.common.constant.BizConstant.UTIL_PACKAGE;"));
        assertTrue(application.contains(
                "import static com.mqttsnet.thinglinks.common.constant.BizConstant.BUSINESS_PACKAGE;"));
    }

    /**
     * 共享配置（全局异常处理、Web 配置、Mybatis 数据权限与租户列拦截器）都在
     * com.mqttsnet.thinglinks 下，自定义基础包时扫描范围必须仍然覆盖它，
     * 否则生成的服务能启动但缺少这些能力。
     */
    @Test
    void componentScanCoversSharedConfigurationWithCustomParentPackage() throws IOException {
        Map<String, String> files = generateCloudProject(builder -> builder
                .parent("com.acme.platform")
                .groupId("com.acme.platform"));

        String application = file(files,
                "thinglinks-demo/thinglinks-demo-server/src/main/java/com/acme/platform/DemoServerApplication.java");
        // 共享包走常量，自定义基础包无常量可用，退回字面量
        assertTrue(application.contains("@ComponentScan({UTIL_PACKAGE, BUSINESS_PACKAGE, \"com.acme.platform\"})"),
                () -> "自定义基础包时丢失共享配置扫描:\n" + application);
    }

    /**
     * Dockerfile 与 server 模块的 pom.xml 同级，三个变量按服务填充；
     * 其余内容与 card / tds 逐字节一致。ENTRYPOINT 里的 ${...} 是 shell 变量，
     * 必须原样保留——被 FreeMarker 当插值吃掉的话镜像能构建但启动参数全空。
     */
    @Test
    void dockerfileIsGeneratedWithServiceSpecificValues() throws IOException {
        Map<String, String> files = generateCloudProject();

        String dockerfile = file(files, "thinglinks-demo/thinglinks-demo-server/Dockerfile");
        assertTrue(dockerfile.contains("WORKDIR /data01/mqttsnet/thinglinks/thinglinks-demo"));
        assertTrue(dockerfile.contains("COPY target/thinglinks-demo-server.jar /app.jar"));
        assertTrue(dockerfile.contains("EXPOSE 18888"));
        assertTrue(dockerfile.contains("http://localhost:18888/actuator/health"));
        // 端口不能被千分位格式化成 18,888
        assertFalse(dockerfile.contains("18,888"));
        assertTrue(dockerfile.contains("-Xms${JVM_XMS}"),
                () -> "shell 变量被 FreeMarker 吃掉了:\n" + dockerfile);
        assertTrue(dockerfile.contains("-Dspring.profiles.active=${SPRING_PROFILES_ACTIVE}"));
    }

    /**
     * 服务名取构建期 artifactId，不写死：写死后 artifact 改名 yml 不跟，
     * 服务用旧名注册进 Nacos，网关 lb:// 找不到，且启动不报错。
     */
    @Test
    void applicationNameComesFromArtifactIdInsteadOfBeingHardCoded() throws IOException {
        Map<String, String> files = generateCloudProject();

        String applicationYaml = file(files,
                "thinglinks-demo/thinglinks-demo-server/src/main/resources/application.yml");
        assertTrue(applicationYaml.contains("name: '@project.artifactId@'"),
                () -> "spring.application.name 被写死:\n" + applicationYaml);
    }

    /**
     * server 模块只保留全部微服务都需要的基础依赖，与 card / tds 等最简服务一致。
     * 调用其它服务所需的 xxx-cloud-impl 由使用方按需添加，不在模板里预置。
     */
    @Test
    void serverPomOnlyDeclaresSharedBaselineDependencies() throws IOException {
        Map<String, String> files = generateCloudProject();
        String serverPom = file(files, "thinglinks-demo/thinglinks-demo-server/pom.xml");

        assertTrue(serverPom.contains("<artifactId>thinglinks-demo-controller</artifactId>"));
        assertTrue(serverPom.contains("<artifactId>thinglinks-oauth-api</artifactId>"));
        assertTrue(serverPom.contains("<artifactId>thinglinks-oauth-cloud-impl</artifactId>"));
        assertTrue(serverPom.contains("<artifactId>thinglinks-common-config</artifactId>"));
        assertTrue(serverPom.contains("<artifactId>thinglinks-data-scope-sdk</artifactId>"));
        assertTrue(serverPom.contains("<artifactId>thinglinks-all-cloud</artifactId>"));

        assertFalse(serverPom.contains("thinglinks-login-user-cloud-impl"));
        assertFalse(serverPom.contains("thinglinks-base-cloud-impl"));
    }

    /**
     * 端口和接口文档分组归 Nacos dataId，不写死在 application.yml。
     */
    @Test
    void portAndSpringdocLiveInNacosDataIdInsteadOfApplicationYaml() throws IOException {
        Map<String, String> files = generateCloudProject();

        String applicationYaml = file(files,
                "thinglinks-demo/thinglinks-demo-server/src/main/resources/application.yml");
        assertFalse(applicationYaml.contains("springdoc:"));
        // nacos.port 仍在，这里只断言没有顶层 server 段
        assertFalse(applicationYaml.lines().anyMatch(line -> line.equals("server:")));

        String dataId = file(files,
                "thinglinks-demo/thinglinks-demo-server/src/main/resources/thinglinks-demo-server.yml");
        assertTrue(dataId.contains("springdoc:"));
        assertTrue(dataId.contains("port: 18888"));
        assertTrue(dataId.contains("packages-to-scan: com.mqttsnet.thinglinks"));
    }

    @Test
    void cloudProjectUsesCurrentNacosAndGatewayConfigurationNamespaces() throws IOException {
        Map<String, String> files = generateCloudProject();

        String applicationYaml = file(files,
                "thinglinks-demo/thinglinks-demo-server/src/main/resources/application.yml");
        assertTrue(applicationYaml.contains("server-addr: ${thinglinks.nacos.ip}:${thinglinks.nacos.port}"));
        assertFalse(applicationYaml.contains("nacos:rabbitmq.yml"));

        String gatewayYaml = file(files,
                "thinglinks-demo/thinglinks-demo-server/src/main/resources/thinglinks-gateway-server.yml");
        assertTrue(gatewayYaml.contains("gateway:\n      server:\n        webflux:\n          routes:"));
        assertTrue(gatewayYaml.contains("- StripPrefix=1"));
    }

    private static Map<String, String> generateCloudProject() throws IOException {
        return generateCloudProject(builder -> builder);
    }

    private static Map<String, String> generateCloudProject(
            UnaryOperator<ProjectGeneratorVO.ProjectGeneratorVOBuilder> customizer) throws IOException {
        ProjectGeneratorVO request = customizer.apply(ProjectGeneratorVO.builder()
                        .author("mqttsnet")
                        .type(ProjectTypeEnum.CLOUD)
                        .outputDir("")
                        .projectPrefix("thinglinks")
                        .serviceName("demo")
                        .moduleName("demo")
                        .parent("com.mqttsnet.thinglinks")
                        .groupId("com.mqttsnet.thinglinks")
                        .utilParent("com.mqttsnet.basic")
                        .utilGroupId("com.mqttsnet.basic")
                        .version("1.0.9")
                        .description("模板测试服务")
                        .serverPort(18888)
                        .seata(false))
                .build();

        DownloadVO download = ProjectUtils.download(request, new DatabaseProperties());
        Map<String, String> files = unzip(download.getData());
        assertFalse(files.isEmpty());
        return files;
    }

    private static Map<String, String> unzip(byte[] data) throws IOException {
        Map<String, String> files = new HashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(data), StandardCharsets.UTF_8)) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (!entry.isDirectory()) {
                    ByteArrayOutputStream content = new ByteArrayOutputStream();
                    zip.transferTo(content);
                    files.put(entry.getName(), content.toString(StandardCharsets.UTF_8));
                }
                zip.closeEntry();
            }
        }
        return files;
    }

    private static String file(Map<String, String> files, String name) {
        String content = files.get(name);
        assertNotNull(content, () -> "缺少生成文件: " + name);
        return content;
    }

    private static long count(String source, String target) {
        return source.lines().filter(line -> line.equals(target)).count();
    }
}
