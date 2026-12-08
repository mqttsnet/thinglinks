package com.mqttsnet.thinglinks.generator.utils;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.io.IoUtil;
import cn.hutool.core.map.MapUtil;
import cn.hutool.core.text.NamingCase;
import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.base.request.DownloadVO;
import com.mqttsnet.basic.database.properties.DatabaseProperties;
import com.mqttsnet.basic.database.properties.MultiTenantType;
import com.mqttsnet.basic.utils.DateUtils;
import com.mqttsnet.basic.utils.StrPool;
import com.mqttsnet.basic.validator.annotation.EnableFormValidator;
import com.mqttsnet.thinglinks.common.ServerApplication;
import com.mqttsnet.thinglinks.common.constant.BizConstant;
import com.mqttsnet.thinglinks.generator.enumeration.ProjectTypeEnum;
import com.mqttsnet.thinglinks.generator.vo.save.ProjectGeneratorVO;
import freemarker.template.Template;
import freemarker.template.TemplateException;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.io.IOUtils;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.StringWriter;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static com.mqttsnet.thinglinks.generator.utils.GenCodeConstant.API_SERVICE_SUFFIX;
import static com.mqttsnet.thinglinks.generator.utils.GenCodeConstant.APPLICATION_SUFFIX;
import static com.mqttsnet.thinglinks.generator.utils.GenCodeConstant.BIZ_SERVICE_SUFFIX;
import static com.mqttsnet.thinglinks.generator.utils.GenCodeConstant.BOOT_IMPL_SERVICE_SUFFIX;
import static com.mqttsnet.thinglinks.generator.utils.GenCodeConstant.CLOUD_IMPL_SERVICE_SUFFIX;
import static com.mqttsnet.thinglinks.generator.utils.GenCodeConstant.CONTROLLER_SERVICE_SUFFIX;
import static com.mqttsnet.thinglinks.generator.utils.GenCodeConstant.DOCKERFILE_NAME;
import static com.mqttsnet.thinglinks.generator.utils.GenCodeConstant.DOCKER_FORMAT;
import static com.mqttsnet.thinglinks.generator.utils.GenCodeConstant.ENTITY_SERVICE_SUFFIX;
import static com.mqttsnet.thinglinks.generator.utils.GenCodeConstant.FACADE_SERVICE_SUFFIX;
import static com.mqttsnet.thinglinks.generator.utils.GenCodeConstant.GATEWAY_SERVER_SUFFIX;
import static com.mqttsnet.thinglinks.generator.utils.GenCodeConstant.JAVA_FORMAT;
import static com.mqttsnet.thinglinks.generator.utils.GenCodeConstant.POM_FORMAT;
import static com.mqttsnet.thinglinks.generator.utils.GenCodeConstant.POM_NAME;
import static com.mqttsnet.thinglinks.generator.utils.GenCodeConstant.RESOURCE_YML_FORMAT;
import static com.mqttsnet.thinglinks.generator.utils.GenCodeConstant.ROOT;
import static com.mqttsnet.thinglinks.generator.utils.GenCodeConstant.RUN_APPLICATION_SUFFIX;
import static com.mqttsnet.thinglinks.generator.utils.GenCodeConstant.SERVER_SERVICE_SUFFIX;
import static com.mqttsnet.thinglinks.generator.utils.GenCodeConstant.SERVICE_SERVER_YML_SUFFIX;
import static com.mqttsnet.thinglinks.generator.utils.GenCodeConstant.SRC_MAIN_JAVA;
import static com.mqttsnet.thinglinks.generator.utils.GenCodeConstant.SRC_MAIN_RESOURCE;
import static com.mqttsnet.thinglinks.generator.utils.GenCodeConstant.SRC_TEST_JAVA;
import static com.mqttsnet.thinglinks.generator.utils.GenCodeConstant.SRC_TEST_RESOURCE;

/**
 * 项目生成 工具类
 *
 * @author tangyh
 * @version v1.0
 * @date 2022/4/2 7:35 PM
 * @create [2022/4/2 7:35 PM ] [tangyh] [初始创建]
 */
@Slf4j
public class ProjectUtils {

    private static final String[] MAVEN_PATH = new String[]{
            SRC_MAIN_JAVA, SRC_MAIN_RESOURCE, SRC_TEST_JAVA, SRC_TEST_RESOURCE
    };

    private static final List<String> CLOUD_MODULE = CollUtil.newArrayList(
            ENTITY_SERVICE_SUFFIX, BIZ_SERVICE_SUFFIX,
            CONTROLLER_SERVICE_SUFFIX, SERVER_SERVICE_SUFFIX
    );
    private static final List<String> BOOT_MODULE = CollUtil.newArrayList(
            ENTITY_SERVICE_SUFFIX, BIZ_SERVICE_SUFFIX, CONTROLLER_SERVICE_SUFFIX
    );
    private static final List<String> FACADE_MODULE = CollUtil.newArrayList(
            API_SERVICE_SUFFIX, BOOT_IMPL_SERVICE_SUFFIX, CLOUD_IMPL_SERVICE_SUFFIX
    );
    private static final Map<ProjectTypeEnum, List<String>> TYPE_MODULE_MAP = new HashMap();

    static {
        TYPE_MODULE_MAP.put(ProjectTypeEnum.CLOUD, CLOUD_MODULE);
        TYPE_MODULE_MAP.put(ProjectTypeEnum.BOOT, BOOT_MODULE);
    }

    /**
     * 扫描包名与 {@link BizConstant} 常量的对应关系。
     *
     * <p>能对上常量的一律生成常量引用而不是字面量：这两个包名是全部服务共享的约定，
     * 写死成字符串以后常量改了，已生成的服务扫不到新包，且编译期无从发现。
     */
    private static final Map<String, String> COMPONENT_SCAN_CONSTANTS = Map.of(
            BizConstant.UTIL_PACKAGE, "UTIL_PACKAGE",
            BizConstant.BUSINESS_PACKAGE, "BUSINESS_PACKAGE");

    private static Map<String, Object> getImportPackages(ProjectGeneratorVO vo) {
        Map<String, Object> map = new HashMap<>();
        Set<String> applicationImport = new TreeSet<>();
        applicationImport.add(EnableFormValidator.class.getCanonicalName());
        applicationImport.add(ServerApplication.class.getCanonicalName());
        map.put("applicationImport", applicationImport);

        // 自定义基础包无常量可用，退回字面量
        Set<String> staticImport = new TreeSet<>();
        List<String> expressions = new ArrayList<>();
        for (String scanPackage : resolveComponentScanPackages(vo)) {
            String constant = COMPONENT_SCAN_CONSTANTS.get(scanPackage);
            if (constant == null) {
                expressions.add("\"" + scanPackage + "\"");
            } else {
                staticImport.add(BizConstant.class.getCanonicalName() + StrPool.DOT + constant);
                expressions.add(constant);
            }
        }
        map.put("componentScanStaticImport", staticImport);
        map.put("componentScanExpressions", expressions);
        return map;
    }

    /**
     * 计算生成服务的组件扫描范围。
     *
     * <p>除了生成项目自身的包，还必须包含 {@link BizConstant#BUSINESS_PACKAGE} 和
     * {@link BizConstant#UTIL_PACKAGE}：全局异常处理与 Web 配置由 {@code thinglinks-common-config}
     * 提供、Mybatis 与数据源配置由 {@code thinglinks-datasource-config} 提供，两者的配置类同在
     * 上述包下靠组件扫描生效；扫不到这两个包，生成的服务会缺少数据权限拦截器、租户列拦截器
     * 和全局异常处理。
     *
     * <p>返回结果去重，并去掉被其它包名覆盖的子包，避免生成重复的扫描项。
     */
    private static List<String> resolveComponentScanPackages(ProjectGeneratorVO vo) {
        Set<String> candidates = new LinkedHashSet<>();
        candidates.add(BizConstant.UTIL_PACKAGE);
        candidates.add(BizConstant.BUSINESS_PACKAGE);
        if (StrUtil.isNotBlank(vo.getUtilParent())) {
            candidates.add(vo.getUtilParent().trim());
        }
        if (StrUtil.isNotBlank(vo.getParent())) {
            candidates.add(vo.getParent().trim());
        }

        List<String> packages = new ArrayList<>();
        for (String candidate : candidates) {
            boolean coveredByOther = candidates.stream()
                    .anyMatch(other -> !other.equals(candidate) && candidate.startsWith(other + StrPool.DOT));
            if (!coveredByOther) {
                packages.add(candidate);
            }
        }
        return packages;
    }

    /**
     * 生成项目结构，仅仅生成项目结构和pom.xml，不会生成代码。
     *
     * 1. 单体版
     * - thinglinks-xx-entity
     * - thinglinks-xx-biz
     * - thinglinks-xx-controller
     *
     * 2. 微服务版
     * - thinglinks-xx-entity
     * - thinglinks-xx-biz
     * - thinglinks-xx-controller
     * - thinglinks-xx-facade
     * - thinglinks-xx-api
     * - thinglinks-xx-boot-impl
     * - thinglinks-xx-cloud-impl
     * - thinglinks-xx-server
     *
     *
     * @param vo                 vo
     * @param databaseProperties databaseProperties
     * @author mqttsnet
     * @date 2022/6/14 9:07 PM
     * @create [2022/6/14 9:07 PM ] [mqttsnet] [初始创建]
     * @update [2022/6/14 9:07 PM ] [mqttsnet] [变更描述]
     */
    public static void generator(ProjectGeneratorVO vo, DatabaseProperties databaseProperties) {
        String serviceName = vo.getServiceName();
        String serviceNameUpper = StrUtil.upperFirst(NamingCase.toCamelCase(serviceName, '-'));

        vo.setApplicationName(StrUtil.format("{}-{}-server", vo.getProjectPrefix(), serviceName));
        Map<String, Object> objectMap = buildObjectMap(vo, databaseProperties, serviceName, serviceNameUpper);

        ProjectTypeEnum type = vo.getType();
        String outputDir = vo.getOutputDir();
        String projectPrefix = vo.getProjectPrefix();
        String parent = vo.getParent();
        String parentPath = StrUtil.replace(parent, StrPool.DOT, File.separator);

        // 服务 thinglinks-base
        String service = projectPrefix + StrUtil.DASHED + serviceName;

        List<String> moduleList = TYPE_MODULE_MAP.get(type);
        for (String moduleName : moduleList) {
            // thinglinks-base-entity
            String module = service + StrUtil.DASHED + moduleName;
            String modulePath = Paths.get(outputDir, service, module).toString();

            // 创建 maven 结构
            mkMaven(modulePath);
            // 创建 基础包
            mkBasePackage(modulePath, parentPath);
            // 生成 pom.xml
            writePom(objectMap, StrUtil.format(POM_FORMAT, moduleName), modulePath);
        }

        if (ProjectTypeEnum.CLOUD.eq(type.getCode())) {
            // facade层
            String facadeModule = service + StrUtil.DASHED + FACADE_SERVICE_SUFFIX;
            String facadeModulePath = Paths.get(outputDir, service, facadeModule).toString();
            // 创建目录
            mkdir(facadeModulePath);
            // 生成 pom.xml
            writePom(objectMap, StrUtil.format(POM_FORMAT, FACADE_SERVICE_SUFFIX), facadeModulePath);

            for (String moduleName : FACADE_MODULE) {
                // thinglinks-base-entity
                String module = service + StrUtil.DASHED + moduleName;
                String modulePath = Paths.get(outputDir, service, facadeModule, module).toString();

                // 创建 maven 结构
                mkMaven(modulePath);
                // 创建 基础包
                mkBasePackage(modulePath, parentPath);
                // 生成 pom.xml
                writePom(objectMap, StrUtil.format(POM_FORMAT, moduleName), modulePath);
            }
        }

        // 服务根 pom
        writer(objectMap, StrUtil.format(POM_FORMAT, ROOT), Paths.get(outputDir, service, POM_NAME).toString());

        // server java + yml
        if (ProjectTypeEnum.CLOUD.eq(type.getCode())) {
            String module = service + StrUtil.DASHED + SERVER_SERVICE_SUFFIX;
            String modulePath = Paths.get(outputDir, service, module).toString();
            String javaPath = Paths.get(modulePath, SRC_MAIN_JAVA).toString();
            String resourcePath = Paths.get(modulePath, SRC_MAIN_RESOURCE).toString();
            String javaParentPath = Paths.get(javaPath, parentPath).toString();

            // java
            writer(objectMap, StrUtil.format(JAVA_FORMAT, RUN_APPLICATION_SUFFIX), Paths.get(javaParentPath, serviceNameUpper + RUN_APPLICATION_SUFFIX).toString());

            // Dockerfile 与 pom.xml 同级：docker-compose 的 context 指向 server 模块目录
            writer(objectMap, StrUtil.format(DOCKER_FORMAT, DOCKERFILE_NAME), Paths.get(modulePath, DOCKERFILE_NAME).toString());

            // resources
//            writer(objectMap, StrUtil.format(RESOURCE_YML_FORMAT, BOOTSTRAP_SUFFIX), Paths.get(resourcePath, BOOTSTRAP_SUFFIX).toString());
//            writer(objectMap, StrUtil.format(RESOURCE_YML_FORMAT, BOOTSTRAP_DEV_SUFFIX), Paths.get(resourcePath, BOOTSTRAP_DEV_SUFFIX).toString());
            writer(objectMap, StrUtil.format(RESOURCE_YML_FORMAT, APPLICATION_SUFFIX), Paths.get(resourcePath, APPLICATION_SUFFIX).toString());
//            writer(objectMap, StrUtil.format(RESOURCE_XML_FORMAT, LOGBACK_SPRING_SUFFIX), Paths.get(resourcePath, LOGBACK_SPRING_SUFFIX).toString());
//            writer(objectMap, StrUtil.format(RESOURCE_XML_FORMAT, LOGBACK_SPRING_DEV_SUFFIX), Paths.get(resourcePath, LOGBACK_SPRING_DEV_SUFFIX).toString());
            String gateway = vo.getProjectPrefix() + StrPool.DASH + GATEWAY_SERVER_SUFFIX;
            writer(objectMap, StrUtil.format(RESOURCE_YML_FORMAT, GATEWAY_SERVER_SUFFIX), Paths.get(resourcePath, gateway).toString());
            // 服务自身的 Nacos dataId 模板：端口和接口文档分组与其它服务一样放在 Nacos，不写死在 application.yml
            String serviceDataId = vo.getApplicationName() + StrPool.DOT + "yml";
            writer(objectMap, StrUtil.format(RESOURCE_YML_FORMAT, SERVICE_SERVER_YML_SUFFIX),
                    Paths.get(resourcePath, serviceDataId).toString());
        } else {
            // 增量追加 server pom文件
            String dependencyStr = StrUtil.format(
                    """
                                    <dependency>
                                        <groupId>{}</groupId>
                                        <artifactId>{}-{}-controller</artifactId>
                                        <version>\\${revision}</version>
                                    </dependency>
                            """,
                    vo.getGroupId(), projectPrefix, vo.getServiceName());
            Map<String, String> map = MapUtil.of("server.pom.xml", dependencyStr);
            // 项目 thinglinks-boot-server/pom.xml 的存放位置
            String zipOutputFile = Paths.get(outputDir, StrUtil.format("{}-support/{}-boot-server/pom.xml", projectPrefix, projectPrefix)).toString();
            FileInsertUtil.of(zipOutputFile, map).writeFile();
            log.info("成功覆盖文件={}, 需要执行mvn clean package后,重新启动项目才生效", zipOutputFile);

            // 增量追加 application.yml 文件
            String swaggerStr = StrUtil.format(
                    """
                                - group: '{}'
                                  displayName: '{}'
                                  paths-to-match: '/**'
                                  packages-to-scan:
                                    - {}
                            """, serviceName, vo.getDescription(), vo.getParent() + StrPool.DOT + vo.getModuleName());
            Map<String, String> applicationMap = MapUtil.newHashMap();
            applicationMap.put("springdoc.groupconfigs", swaggerStr);

            String applicationOutFile = Paths.get(outputDir, StrUtil.format("{}-support/{}-boot-server/{}/config/dev/doc.yml", projectPrefix, projectPrefix, SRC_MAIN_RESOURCE)).toString();
            FileInsertUtil.of(applicationOutFile, "    ", applicationMap).writeFile();
            log.info("成功覆盖文件={}", applicationOutFile);

        }

        // 增量追加 根pom文件
        String moduleStr = StrUtil.format("<module>{}-{}</module>", projectPrefix, serviceName);
        Map<String, String> map = MapUtil.of("root.pom.xml", moduleStr);
        // 项目根pom.xml的存放位置
        String zipOutputFile = Paths.get(outputDir, "pom.xml").toString();
        FileInsertUtil.of(zipOutputFile, map).writeFile();
        log.info("成功覆盖文件={}", zipOutputFile);
    }

    private static Map<String, Object> buildObjectMap(ProjectGeneratorVO vo, DatabaseProperties databaseProperties,
                                                      String serviceName, String serviceNameUpper) {
        Map<String, Object> objectMap = MapUtil.newHashMap();
        objectMap.put("pg", vo);
        objectMap.put("moduleName", vo.getModuleName());
        objectMap.put("serviceName", serviceName);
        objectMap.put("applicationName", vo.getApplicationName());
        objectMap.put("serviceNameUpper", serviceNameUpper);
        objectMap.put("projectPrefix", vo.getProjectPrefix());
        objectMap.put("datetime", LocalDateTime.now().format(DateTimeFormatter.ofPattern(DateUtils.DEFAULT_DATE_TIME_FORMAT)));
        objectMap.put("projectTypeCloud", ProjectTypeEnum.CLOUD);
        objectMap.put("MULTI_TENANT_TYPE_NONE", MultiTenantType.NONE);
        objectMap.put("MULTI_TENANT_TYPE_DATASOURCE", MultiTenantType.DATASOURCE);
        objectMap.put("MULTI_TENANT_TYPE_DATASOURCE_COLUMN", MultiTenantType.DATASOURCE_COLUMN);
        objectMap.put("MULTI_TENANT_TYPE_COLUMN", MultiTenantType.COLUMN);
        objectMap.put("multiTenantType", databaseProperties.getMultiTenantType());
        objectMap.putAll(getImportPackages(vo));
        return objectMap;
    }

    /**
     * 创建 maven 目录文件夹
     *
     * @param modulePath
     */
    private static void mkMaven(String modulePath) {
        for (String maven : MAVEN_PATH) {
            String mavenPath = Paths.get(modulePath, maven).toString();
            mkdir(mavenPath);
        }
    }

    private static void mkBasePackage(String modulePath, String parent) {
        String basePackage = Paths.get(modulePath, SRC_MAIN_JAVA, parent).toString();
        mkdir(basePackage);
    }

    private static void mkdir(String path) {
        File file = new File(path);
        if (!file.exists()) {
            file.mkdirs();
        }
    }


    /**
     * 生成pom
     *
     * @param templatePath
     */
    private static void writePom(Map<String, Object> objectMap, String templatePath, String outputFile) {
        writer(objectMap, templatePath, Paths.get(outputFile, POM_NAME).toString());
    }

    @SneakyThrows
    private static void writer(Map<String, Object> objectMap, String templatePath, String outputFile) {
        File file = new File(outputFile);
        if (!file.getParentFile().exists()) {
            file.getParentFile().mkdirs();
        }
        Template template = TemplateUtils.getTemplate(templatePath);
        try (FileOutputStream fileOutputStream = new FileOutputStream(file)) {
            template.process(objectMap, new OutputStreamWriter(fileOutputStream, GenCodeConstant.UTF8));
            log.info("成功生成={}", outputFile);
        }
    }

    @SneakyThrows
    public static DownloadVO download(ProjectGeneratorVO vo, DatabaseProperties databaseProperties) {
        ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
        ZipOutputStream zip = new ZipOutputStream(outputStream);

        String serviceName = vo.getServiceName();
        String serviceNameUpper = StrUtil.upperFirst(NamingCase.toCamelCase(serviceName, '-'));

        vo.setApplicationName(StrUtil.format("{}-{}-server", vo.getProjectPrefix(), serviceName));
        Map<String, Object> objectMap = buildObjectMap(vo, databaseProperties, serviceName, serviceNameUpper);

        ProjectTypeEnum type = vo.getType();
        String outputDir = "";
        String projectPrefix = vo.getProjectPrefix();
        String parent = vo.getParent();
        String parentPath = StrUtil.replace(parent, StrPool.DOT, File.separator);

        // 服务 thinglinks-base
        String service = projectPrefix + StrUtil.DASHED + serviceName;

        List<String> moduleList = TYPE_MODULE_MAP.get(type);
        for (String moduleName : moduleList) {
            // thinglinks-base-entity
            String module = service + StrUtil.DASHED + moduleName;
            String modulePath = Paths.get(outputDir, service, module).toString();

            // 创建 maven 结构
            for (String maven : MAVEN_PATH) {
                String mavenPath = Paths.get(modulePath, maven).toString();
                writeDir(zip, mavenPath);
            }

            // 创建 基础包
            String basePackage = Paths.get(modulePath, SRC_MAIN_JAVA, StrUtil.replace(parent, StrUtil.DOT, File.separator)).toString();
            writeDir(zip, basePackage);

            // 生成 pom.xml
            writeZip(objectMap, zip, StrUtil.format(POM_FORMAT, moduleName), Paths.get(outputDir, modulePath, POM_NAME).toString());
        }

        // facade层
        if (ProjectTypeEnum.CLOUD.eq(type.getCode())) {
            String facadeModule = service + StrUtil.DASHED + FACADE_SERVICE_SUFFIX;
            String facadeModulePath = Paths.get(outputDir, service, facadeModule).toString();
            writeDir(zip, facadeModulePath);
            // 生成 pom.xml
            writeZip(objectMap, zip, StrUtil.format(POM_FORMAT, FACADE_SERVICE_SUFFIX), Paths.get(facadeModulePath, POM_NAME).toString());
            for (String moduleName : FACADE_MODULE) {
                // thinglinks-base-entity
                String module = service + StrUtil.DASHED + moduleName;
                String modulePath = Paths.get(outputDir, service, facadeModule, module).toString();

                // 创建 maven 结构
                for (String maven : MAVEN_PATH) {
                    String mavenPath = Paths.get(modulePath, maven).toString();
                    writeDir(zip, mavenPath);
                }

                // 创建 基础包
                String basePackage = Paths.get(modulePath, SRC_MAIN_JAVA, StrUtil.replace(parent, StrUtil.DOT, File.separator)).toString();
                writeDir(zip, basePackage);

                // 生成 pom.xml
                writeZip(objectMap, zip, StrUtil.format(POM_FORMAT, moduleName), Paths.get(modulePath, POM_NAME).toString());
            }
        }

        // 服务根 pom
        writeZip(objectMap, zip, StrUtil.format(POM_FORMAT, ROOT), Paths.get(outputDir, service, POM_NAME).toString());

        StringBuffer tips = new StringBuffer();
        tips.append("0. 请自行将下载并解压后的文件夹复制到项目中 \n");
        // server java + yml
        if (ProjectTypeEnum.CLOUD.eq(type.getCode())) {
            String module = service + StrUtil.DASHED + SERVER_SERVICE_SUFFIX;
            String modulePath = Paths.get(outputDir, service, module).toString();
            String javaPath = Paths.get(modulePath, SRC_MAIN_JAVA).toString();
            String resourcePath = Paths.get(modulePath, SRC_MAIN_RESOURCE).toString();
            String javaParentPath = Paths.get(javaPath, parentPath).toString();

            // java
            writeZip(objectMap, zip, StrUtil.format(JAVA_FORMAT, RUN_APPLICATION_SUFFIX), Paths.get(javaParentPath, serviceNameUpper + RUN_APPLICATION_SUFFIX).toString());

            // Dockerfile 与 pom.xml 同级：docker-compose 的 context 指向 server 模块目录
            writeZip(objectMap, zip, StrUtil.format(DOCKER_FORMAT, DOCKERFILE_NAME), Paths.get(modulePath, DOCKERFILE_NAME).toString());

            // resources
//            writeZip(objectMap, zip, StrUtil.format(RESOURCE_YML_FORMAT, BOOTSTRAP_SUFFIX), Paths.get(resourcePath, BOOTSTRAP_SUFFIX).toString());
//            writeZip(objectMap, zip, StrUtil.format(RESOURCE_YML_FORMAT, BOOTSTRAP_DEV_SUFFIX), Paths.get(resourcePath, BOOTSTRAP_DEV_SUFFIX).toString());
            writeZip(objectMap, zip, StrUtil.format(RESOURCE_YML_FORMAT, APPLICATION_SUFFIX), Paths.get(resourcePath, APPLICATION_SUFFIX).toString());
//            writeZip(objectMap, zip, StrUtil.format(RESOURCE_XML_FORMAT, LOGBACK_SPRING_SUFFIX), Paths.get(resourcePath, LOGBACK_SPRING_SUFFIX).toString());
//            writeZip(objectMap, zip, StrUtil.format(RESOURCE_XML_FORMAT, LOGBACK_SPRING_DEV_SUFFIX), Paths.get(resourcePath, LOGBACK_SPRING_DEV_SUFFIX).toString());
            String gateway = vo.getProjectPrefix() + StrPool.DASH + GATEWAY_SERVER_SUFFIX;
            writeZip(objectMap, zip, StrUtil.format(RESOURCE_YML_FORMAT, GATEWAY_SERVER_SUFFIX), Paths.get(resourcePath, gateway).toString());
            // 服务自身的 Nacos dataId 模板：端口和接口文档分组与其它服务一样放在 Nacos，不写死在 application.yml
            String serviceDataId = vo.getApplicationName() + StrPool.DOT + "yml";
            writeZip(objectMap, zip, StrUtil.format(RESOURCE_YML_FORMAT, SERVICE_SERVER_YML_SUFFIX),
                    Paths.get(resourcePath, serviceDataId).toString());
        } else {
            // 增量追加 server pom文件

            String dependencyStr = StrUtil.format(
                    """
                                    <dependency>
                                        <groupId>{}</groupId>
                                        <artifactId>{}-{}-controller</artifactId>
                                        <version>\\${revision}</version>
                                    </dependency>
                            """, vo.getGroupId(), projectPrefix, vo.getServiceName());

            tips.append("1. 请在 thinglinks-boot-server/pom.xml 中加入以下代码：\n");
            tips.append(dependencyStr);

            // 增量追加 application.yml 文件
            String swaggerStr = StrUtil.format(
                    """
                                - group: '{}'
                                  displayName: '{}'
                                  paths-to-match: '/**'
                                  packages-to-scan:
                                    - {}
                            """, serviceName, vo.getDescription(), vo.getParent() + StrPool.DOT + vo.getModuleName());
            tips.append("\n 2. 请在 doc.yml 中加入以下代码：\n");
            tips.append(swaggerStr);

        }

        // 增量追加 根pom文件
        String moduleStr = StrUtil.format("<module>{}-{}</module>", projectPrefix, serviceName);
        tips.append("\n 3. 请在 pom.xml 中加入以下代码：\n");
        tips.append(moduleStr);

        tips.append("\n 4. 若不知道如何执行上面步骤，请本地启动后直接生成，程序可以直接覆盖文件。无需任何手动操作\n");

        try (StringWriter sw = new StringWriter()) {
            sw.append(tips);
            zip.putNextEntry(new ZipEntry("友情提示.md"));
            IOUtils.write(sw.toString(), zip, StrPool.UTF8);
        } catch (IOException e) {
            log.info("代码生成异常, 出错原因可能是的表结构没有按照规范编写，导致模板解析出错！", e);
        } finally {
            try {
                zip.flush();
                zip.closeEntry();
            } catch (IOException ee) {
                log.error("ee=", ee);
            }
        }

        IoUtil.close(zip);
        String fileName = service + ".zip";
        return DownloadVO.builder()
                .fileName(fileName)
                .data(outputStream.toByteArray())
                .build();
    }

    @SneakyThrows
    private static void writeReplaceFile(ZipOutputStream zip, String content, String outputFile) {
        zip.putNextEntry(new ZipEntry(outputFile));
        IOUtils.write(content, zip, StrPool.UTF8);
        zip.flush();
        zip.closeEntry();
    }

    @SneakyThrows
    private static void writeDir(ZipOutputStream zip, String outputFile) {
        outputFile += "/";
        zip.putNextEntry(new ZipEntry(outputFile));
        zip.flush();
        zip.closeEntry();
    }

    private static void writeZip(Map<String, Object> objectMap, ZipOutputStream zip, String templatePath, String outputFile) {
        try (StringWriter sw = new StringWriter()) {
            Template tpl = TemplateUtils.getTemplate(templatePath);
            tpl.process(objectMap, sw);
            zip.putNextEntry(new ZipEntry(outputFile));
            IOUtils.write(sw.toString(), zip, StrPool.UTF8);
        } catch (TemplateException | IOException e) {
            log.info("代码生成异常, 出错原因可能是的表结构没有按照规范编写，导致模板解析出错！", e);
        } finally {
            try {
                zip.flush();
                zip.closeEntry();
            } catch (IOException ee) {
                log.error("ee=", ee);
            }
        }
    }
}
