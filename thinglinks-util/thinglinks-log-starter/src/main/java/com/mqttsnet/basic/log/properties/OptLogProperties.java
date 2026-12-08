package com.mqttsnet.basic.log.properties;

import com.mqttsnet.basic.constant.Constants;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.boot.context.properties.ConfigurationProperties;

import static com.mqttsnet.basic.log.properties.OptLogProperties.PREFIX;

/**
 * 操作日志配置类
 *
 * @author mqttsnet
 * @date 2023年03月09日15:00:47
 */
@ConfigurationProperties(prefix = PREFIX)
@Data
@NoArgsConstructor
public class OptLogProperties {
    public static final String PREFIX = Constants.PROJECT_PREFIX + ".log";

    /**
     * 是否启用
     */
    private Boolean enabled = true;

    /**
     * 日志存储类型
     */
    private OptLogType type = OptLogType.DB;

    private Ip2RegionProperties ipv4 = new Ip2RegionProperties();
    private Ip2RegionProperties ipv6 = new Ip2RegionProperties();

    @Data
    public static class Ip2RegionProperties {
        private boolean enabled = true;

        /**
         * 指定缓存策略: NoCache / VIndexCache / BufferCache
         */
        private int cachePolicy = 1;

        /**
         * 初始化的查询器数量
         */
        private Integer searchers = 20;

        /**
         * xdb 文件的路径:
         * classpath:ip2region_v4.xdb
         * file:/Users/xxx/ip2region_v4.xdb
         * file:./docs/ip2region_v4.xdb
         */
        private String xdbPath;

        /**
         * 缓存的分片字节数，默认为 50MiB
         */
        private Integer cacheSliceBytes = 50;

        /**
         * ReentrantLock 是否使用公平锁
         */
        private Boolean fairLock;
    }
}
