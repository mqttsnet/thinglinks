package com.mqttsnet.basic.database.plugins;

import cn.hutool.core.util.ArrayUtil;
import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.annotation.database.TenantLine;
import com.mqttsnet.basic.utils.StrPool;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.core.annotation.AnnotationUtils;
import org.springframework.core.env.Environment;
import org.springframework.core.env.EnvironmentCapable;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.core.io.support.ResourcePatternResolver;
import org.springframework.core.type.classreading.MetadataReader;
import org.springframework.core.type.classreading.MetadataReaderFactory;
import org.springframework.core.type.classreading.SimpleMetadataReaderFactory;
import org.springframework.util.ClassUtils;

import java.lang.reflect.Method;

/**
 * @author mqttsnet
 * @version v1.0
 * @date 2022/8/24 9:19 PM
 * Comte [2022/8/24 9:19 PM ] [mqttsnet] [初始创建]
 */
@RequiredArgsConstructor
@Slf4j
public class TenantLineAnnotationRegister implements EnvironmentCapable, BeanPostProcessor {
    private static final String DEFAULT_RESOURCE_PATTERN = "**/*.class";
    private Environment environment;
    private ResourcePatternResolver resourcePatternResolver;
    @Value("${thinglinks.scan.basePackage}")
    private String packages;

    protected String resolveBasePackage(String basePackage) {
        return ClassUtils.convertClassNameToResourcePath(getEnvironment().resolveRequiredPlaceholders(basePackage));
    }

    @Override
    public final Environment getEnvironment() {
        if (this.environment == null) {
            this.environment = new StandardEnvironment();
        }
        return this.environment;
    }

    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) throws BeansException {
        MapperScan mapperScan = AnnotationUtils.findAnnotation(bean.getClass(), MapperScan.class);
        if (mapperScan == null) {
            return bean;
        }
        String[] basePackages = mapperScan.basePackages();
        if (ArrayUtil.isEmpty(basePackages)) {
            return bean;
        }

        int skipped = 0;
        try {
            ResourcePatternResolver resolver = getResourcePatternResolver();
            MetadataReaderFactory metadata = new SimpleMetadataReaderFactory();
            for (String basePackage : basePackages) {
                if (!StrUtil.contains(basePackage, packages) || !StrUtil.startWith(basePackage, packages)) {
                    continue;
                }
                String packageSearchPath = ResourcePatternResolver.CLASSPATH_ALL_URL_PREFIX + resolveBasePackage(basePackage) + '/' + DEFAULT_RESOURCE_PATTERN;
                Resource[] resources = resolver.getResources(packageSearchPath);
                for (Resource resource : resources) {
                    MetadataReader metadataReader = metadata.getMetadataReader(resource);
                    if (!register(metadataReader.getClassMetadata().getClassName())) {
                        skipped++;
                    }
                }
            }
        } catch (Exception e) {
            log.error("======================注意：扫描【{}】报错", basePackages, e);
        }
        if (skipped > 0) {
            // 汇总一行:本服务未引入某些可选依赖时属正常,数量异常放大则说明依赖缺失,开 debug 看是哪些类
            log.info("[tenant-line] 扫描跳过 {} 个无法加载的类(未引入对应可选依赖时属正常)", skipped);
        }

        return bean;
    }

    /**
     * 读取单个类上的 {@link TenantLine} 并登记。
     *
     * <p>加载失败只跳过该类，不中断整轮扫描：扫描范围覆盖整个 com.mqttsnet，其中不乏依赖
     * 可选组件的类（如只有 ws 宿主服务才带 spring-websocket 的握手拦截器）。这类 class
     * 在缺少该依赖的服务里无法链接，抛出的是 {@link LinkageError} 而非 Exception，
     * 漏接会直接掀翻应用上下文；而中断整轮扫描又会让后面的 {@link TenantLine} 漏登记，
     * 表现为多租户改写莫名失效，比启动失败更难查。
     *
     * <p>无法加载的类本就不可能是本项目的 mapper/service，跳过不影响改写结果。
     *
     * @return 该类已完成解析返回 true；加载失败被跳过返回 false
     */
    private boolean register(String className) {
        Class<?> clazz;
        try {
            clazz = Class.forName(className);
        } catch (ClassNotFoundException | LinkageError e) {
            log.debug("[tenant-line] 跳过无法加载的类 {}：{}", className, e.toString());
            return false;
        }

        try {
            TenantLine tenantLineClazz = clazz.getAnnotation(TenantLine.class);
            if (tenantLineClazz == null) {
                return true;
            }
            TenantLineHelper.CACHE.put(className, tenantLineClazz.value());
            Method[] declaredMethods = clazz.getDeclaredMethods();
            for (Method method : declaredMethods) {
                TenantLine tenantLineField = method.getAnnotation(TenantLine.class);
                if (tenantLineField != null) {
                    TenantLineHelper.CACHE.put(className + StrPool.DOT + method.getName(), tenantLineField.value());
                }
            }
            return true;
        } catch (LinkageError e) {
            // 方法签名里的类型同样可能缺失，此时该类的注解无从读起，跳过
            log.debug("[tenant-line] 跳过解析失败的类 {}：{}", className, e.toString());
            return false;
        }
    }


    private ResourcePatternResolver getResourcePatternResolver() {
        if (this.resourcePatternResolver == null) {
            this.resourcePatternResolver = new PathMatchingResourcePatternResolver();
        }
        return this.resourcePatternResolver;
    }
}
