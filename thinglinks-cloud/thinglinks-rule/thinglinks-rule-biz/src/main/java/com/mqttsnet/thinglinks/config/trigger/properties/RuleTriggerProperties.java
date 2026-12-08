package com.mqttsnet.thinglinks.config.trigger.properties;

import com.mqttsnet.basic.constant.Constants;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.cloud.context.config.annotation.RefreshScope;
import org.springframework.stereotype.Component;

/**
 * 规则触发索引配置。
 *
 * <p>独立成 Bean 而非在使用方写 {@code @Value}:{@code @Value} 只在注入时解析一次,
 * 宿主 Bean 不是 refresh scope 就永远拿不到 Nacos 的变更。使用方
 * {@code RuleTriggerIndexService} 持有设备事件热路径上的进程内缓存,
 * 不适合自己变成 refresh scope(刷新会连带重建缓存与 {@code @DS} 代理),
 * 因此把可调参数下沉到这里,由使用方每次读取。
 *
 * <p>同前缀下的 {@code enabled} 由 {@code RuleTriggerEventConsumer} 的
 * {@code @KafkaListener(autoStartup)} 占位符直接消费,不经过本 Bean,故刻意不建模
 * (绑定默认 {@code ignoreUnknownFields=true},多出的 key 不会报错)。
 *
 * @author mqttsnet
 */
@Data
@Component
@RefreshScope
@ConfigurationProperties(prefix = RuleTriggerProperties.PREFIX)
public class RuleTriggerProperties {

    public static final String PREFIX = Constants.PROJECT_PREFIX + ".rule.trigger";

    /**
     * 触发索引的进程内缓存 TTL(秒),0 表示关闭本地缓存只走 Redis。
     * <p>线上排查脏索引时可临时置 0,改完 Nacos 即时生效,无需重启。
     */
    private long indexLocalCacheSeconds = 30;
}
