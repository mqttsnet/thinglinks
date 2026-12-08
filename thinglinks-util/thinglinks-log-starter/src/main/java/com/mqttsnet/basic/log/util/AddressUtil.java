package com.mqttsnet.basic.log.util;

import cn.hutool.core.io.resource.ResourceUtil;
import cn.hutool.core.util.StrUtil;
import lombok.extern.slf4j.Slf4j;
import org.lionsoul.ip2region.service.Ip2Region;
import org.lionsoul.ip2region.xdb.LongByteArray;
import org.lionsoul.ip2region.xdb.Searcher;
import org.lionsoul.ip2region.xdb.Version;

import java.io.InputStream;

/**
 * 根据ip查询地址
 *
 * @author mqttsnet
 * @date 2019/10/30
 */
@Slf4j
public final class AddressUtil {

    private static final String DEFAULT_IPV4_XDB = "classpath:ip2region/ip2region.xdb";

    private static volatile Ip2Region ip2Region;
    private static final Searcher SEARCHER = initSearcher();

    private AddressUtil() {
    }

    public static void setIp2Region(Ip2Region ip2Region) {
        AddressUtil.ip2Region = ip2Region;
    }

    private static Searcher initSearcher() {
        try {
            try (InputStream resourceAsStream = ResourceUtil.getStreamSafe(DEFAULT_IPV4_XDB)) {
                if (resourceAsStream == null) {
                    log.debug("ip2region xdb resource not found: {}", DEFAULT_IPV4_XDB);
                    return null;
                }

                LongByteArray content = Searcher.loadContentFromInputStream(resourceAsStream);
                Searcher searcher = Searcher.newWithBuffer(Version.IPv4, content);
                log.info("bean [{}]", searcher);
                return searcher;
            }
        } catch (Exception e) {
            log.error("init ip region error", e);
            return null;
        }
    }

    /**
     * 解析IP
     *
     * @param ip ip
     * @return 地区
     */
    public static String getRegion(String ip) {
        try {
            if (StrUtil.isEmpty(ip)) {
                return StrUtil.EMPTY;
            }

            Ip2Region region = ip2Region;
            if (region == null && SEARCHER == null) {
                log.error("DbSearcher is null");
                return StrUtil.EMPTY;
            }

            long startTime = System.currentTimeMillis();

            String result = region != null ? region.search(ip) : SEARCHER.search(ip);
            long endTime = System.currentTimeMillis();
            log.debug("region use time[{}] result[{}]", endTime - startTime, result);
            return result;

        } catch (Exception e) {
            log.error("根据ip查询地区失败:", e);
        }
        return StrUtil.EMPTY;
    }


}
