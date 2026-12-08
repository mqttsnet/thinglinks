package com.mqttsnet.basic.log;

import cn.hutool.core.io.FileUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.core.util.URLUtil;
import com.mqttsnet.basic.log.properties.OptLogProperties;
import com.mqttsnet.basic.log.util.AddressUtil;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.lionsoul.ip2region.service.Config;
import org.lionsoul.ip2region.service.ConfigBuilder;
import org.lionsoul.ip2region.service.Ip2Region;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.core.type.AnnotatedTypeMetadata;
import org.springframework.util.StringUtils;

import java.io.InputStream;
import java.nio.file.Paths;

/**
 * ip2region 查询服务自动配置。
 *
 * @author mqttsnet
 */
@Configuration
@AllArgsConstructor
@ConditionalOnWebApplication
@EnableConfigurationProperties(OptLogProperties.class)
@Conditional(Ip2RegionAutoConfiguration.Ip2RegionConfiguredCondition.class)
@Slf4j
public class Ip2RegionAutoConfiguration {
    private final ResourceLoader resourceLoader;

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    public Ip2Region ip2Region(OptLogProperties optLogProperties) throws Exception {
        Config v4Config = buildConfig(optLogProperties.getIpv4(), true);
        Config v6Config = buildConfig(optLogProperties.getIpv6(), false);
        if (v4Config == null && v6Config == null) {
            throw new IllegalStateException("ip2region is enabled but no xdb path is configured");
        }

        Ip2Region ip2Region = Ip2Region.create(v4Config, v6Config);
        AddressUtil.setIp2Region(ip2Region);
        return ip2Region;
    }

    private Config buildConfig(OptLogProperties.Ip2RegionProperties properties, boolean ipv4) throws Exception {
        if (properties == null || !properties.isEnabled() || StrUtil.isBlank(properties.getXdbPath())) {
            return null;
        }

        ConfigBuilder builder = Config.custom();
        switch (properties.getCachePolicy()) {
            case 1:
                builder.setCachePolicy(Config.VIndexCache);
                break;
            case 2:
                builder.setCachePolicy(Config.BufferCache);
                break;
            default:
                builder.setCachePolicy(Config.NoCache);
        }

        if (properties.getSearchers() != null) {
            builder.setSearchers(properties.getSearchers());
        }
        if (properties.getCacheSliceBytes() != null) {
            builder.setCacheSliceBytes(properties.getCacheSliceBytes());
        }
        if (properties.getFairLock() != null) {
            builder.setFairLock(properties.getFairLock());
        }

        String path = properties.getXdbPath();
        if (StrUtil.startWith(path, URLUtil.CLASSPATH_URL_PREFIX)) {
            Resource resource = resourceLoader.getResource(path);
            if (!resource.exists() || !resource.isReadable()) {
                throw new IllegalArgumentException("ip2region xdb resource is not readable: " + path);
            }
            try (InputStream inputStream = resource.getInputStream()) {
                builder.setXdbInputStream(inputStream);
                builder.setCachePolicy(Config.BufferCache);
                return ipv4 ? builder.asV4() : builder.asV6();
            }
        }

        if (StrUtil.startWith(path, URLUtil.FILE_URL_PREFIX)) {
            String filePath = StrUtil.subAfter(path, URLUtil.FILE_URL_PREFIX, false);
            if (FileUtil.isAbsolutePath(filePath)) {
                builder.setXdbPath(filePath);
            } else {
                String xdbPath = Paths.get(System.getProperty("user.dir"), filePath).toString();
                log.info("ip2region xdb path: {}", xdbPath);
                builder.setXdbPath(xdbPath);
            }
            return ipv4 ? builder.asV4() : builder.asV6();
        }

        throw new IllegalArgumentException("ip2region xdb path must start with classpath: or file: " + path);
    }

    static class Ip2RegionConfiguredCondition implements Condition {
        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            Environment environment = context.getEnvironment();
            return isEnabledAndHasPath(environment, "ipv4") || isEnabledAndHasPath(environment, "ipv6");
        }

        private static boolean isEnabledAndHasPath(Environment environment, String version) {
            String prefix = OptLogProperties.PREFIX + "." + version;
            Boolean enabled = environment.getProperty(prefix + ".enabled", Boolean.class, true);
            String path = environment.getProperty(prefix + ".xdb-path");
            if (!StringUtils.hasText(path)) {
                path = environment.getProperty(prefix + ".xdbPath");
            }
            return Boolean.TRUE.equals(enabled) && StringUtils.hasText(path);
        }
    }
}
