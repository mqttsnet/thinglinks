package com.mqttsnet.thinglinks.converter;

import com.mqttsnet.thinglinks.productversion.vo.result.ProductVersionDistributionMcpResultVO;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * Description:
 * 产品版本分布 MCP 出参转换器。
 *
 * <p>白名单裁剪集中在这里，Service 只取数。
 * <b>加字段前想清楚：这里的每个字段都会原样发给大模型，并进入对话记录与第三方客户端。</b>
 *
 * <p>{@code productSnapshotJson} 与 {@code canaryConfigJson} 一定不能带出来：
 * 前者是整份物模型快照（一条就能占满上下文），后者是灰度名单。
 * 要看物模型走 {@code get_thing_model}。
 *
 * <p>两件事在这里刻意做成显式的：
 * <ol>
 * <li><b>未绑定版本的设备单独计数</b>。底层统计把 {@code bound_product_version_no} 为 null
 * 的设备归到空字符串键上，混进版本清单会变成一个「版本号为空」的诡异条目。
 * 「未绑定」与「绑在旧版本上」要处理的事完全不同。</li>
 * <li><b>版本表里查不到的版本标 {@code versionExists=false}</b>，而不是丢掉。
 * 有设备绑在已被清理的版本上是需要单独处理的异常，静默过滤掉会让设备总数对不上。</li>
 * </ol>
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026/8/17
 */
public class ProductVersionDistributionMcpConverter {

    private ProductVersionDistributionMcpConverter() {
    }

    /** 版本元信息：状态、发布方式、发布时间。取自 product_version，缺失即版本已被清理 */
    public record VersionMeta(Integer versionStatus, Integer publishStrategy, LocalDateTime publishTime) {
    }

    /**
     * @param productIdentification 产品标识
     * @param productName           产品名称
     * @param versionCounts         版本号到设备数的映射；空字符串键代表未绑定版本的设备
     * @param versionMetas          版本号到版本元信息的映射，缺失表示版本表里已经没有这个版本
     */
    public static ProductVersionDistributionMcpResultVO toMcp(String productIdentification, String productName,
                                                              Map<String, Long> versionCounts,
                                                              Map<String, VersionMeta> versionMetas) {
        Map<String, Long> counts = versionCounts == null ? Map.of() : versionCounts;
        Map<String, VersionMeta> metas = versionMetas == null ? Map.of() : versionMetas;

        long total = counts.values().stream().filter(java.util.Objects::nonNull).mapToLong(Long::longValue).sum();
        // 空字符串键是「没绑版本」，不是一个叫做空串的版本
        long unbound = counts.getOrDefault("", 0L);

        List<ProductVersionDistributionMcpResultVO.VersionBucket> versions = counts.entrySet().stream()
                .filter(entry -> !entry.getKey().isEmpty())
                .map(entry -> {
                    VersionMeta meta = metas.get(entry.getKey());
                    return ProductVersionDistributionMcpResultVO.VersionBucket.builder()
                            .versionNo(entry.getKey())
                            .deviceCount(entry.getValue() == null ? 0L : entry.getValue())
                            .versionStatus(meta == null ? null : meta.versionStatus())
                            .versionStatusDesc(meta == null ? null : code(meta.versionStatus()))
                            .publishStrategy(meta == null ? null : meta.publishStrategy())
                            .publishStrategyDesc(meta == null ? null : code(meta.publishStrategy()))
                            .publishTime(meta == null ? null : meta.publishTime())
                            .versionExists(meta != null)
                            .build();
                })
                // 设备数从多到少：先看哪个版本占大头，再看长尾里有没有该升的
                .sorted(Comparator.comparing(ProductVersionDistributionMcpResultVO.VersionBucket::getDeviceCount,
                        Comparator.nullsLast(Comparator.reverseOrder())))
                .toList();

        return ProductVersionDistributionMcpResultVO.builder()
                .productIdentification(productIdentification)
                .productName(productName)
                .totalDevices(total)
                .unboundDeviceCount(unbound)
                .versions(versions)
                .build();
    }

    /** {@code *Desc} 字段回显前装编码字符串，由 {@code @Echo} 就地替换成字典名称 */
    private static String code(Integer value) {
        return value == null ? null : String.valueOf(value);
    }
}
