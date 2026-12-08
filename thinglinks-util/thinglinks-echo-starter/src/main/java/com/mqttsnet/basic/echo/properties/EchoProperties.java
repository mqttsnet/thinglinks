package com.mqttsnet.basic.echo.properties;

import com.mqttsnet.basic.constant.Constants;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

/**
 * 配置类
 *
 * @author mqttsnet
 * @date 2023年01月19日09:11:19
 */
@Data
@ConfigurationProperties(EchoProperties.PREFIX)
public class EchoProperties {
    public static final String PREFIX = Constants.PROJECT_PREFIX + ".echo";

    /**
     * 启动程序时，将此包下标记了@Echo注解的实体类缓存到内存，提高回显性能
     */
    private List<String> basePackages;
    private Boolean enabled = true;
    /**
     * 是否启用 @EchoResult
     */
    private Boolean aopEnabled = true;

    /**
     * 字典类型 和 code 的分隔符
     */
    private String dictSeparator = "###";
    /**
     * 多个字典code 之间的的分隔符
     */
    private String dictItemSeparator = ",";

    /**
     * 递归最大深度
     */
    private Integer maxDepth = 3;

    /**
     * 本地缓存配置信息
     * 生产慎用
     */
    private GuavaCache guavaCache = new GuavaCache();


    @Data
    public static class GuavaCache {
        /**
         * 是否启用本地缓存
         * <p>
         * 注意：本地缓存开启后，会存在短暂的数据不一致情况(由guavaCacheRefreshWriteTime决定)， 所以对数据正确性有要求的项目建议禁用，然后在@Echo.method 方法上执行添加redis等缓存！
         * <p>
         * 默认开启。回显是逐个 api 串行远程调用、每笔约 400ms，一个设备详情就有字典/机构/用户三笔，
         * 单次请求为此多花 1.1 秒；而字典、机构、用户名这类数据本就极少变动，不缓存是纯粹的浪费。
         * 缓存按租户隔离（见 {@code CacheLoadKeys#equals}），刷新走后台线程不阻塞请求。
         */
        private Boolean enabled = true;
        /**
         * guava缓存的 最大数
         */
        private Integer maximumSize = 1000;
        /**
         * guava更新缓存的下一次时间,分钟
         */
        private Integer refreshWriteTime = 2;
        /**
         * guava自动刷新缓存的线程数量
         */
        private Integer refreshThreadPoolSize = 10;
    }
}
