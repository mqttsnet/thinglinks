package com.mqttsnet.thinglinks.mqs.uplink.handler.support;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import cn.hutool.core.collection.CollUtil;
import com.alibaba.fastjson2.JSON;
import com.mqttsnet.thinglinks.cache.vo.product.ProductModelCacheVO;
import com.mqttsnet.thinglinks.converter.ProductModelProtocolConverter;
import com.mqttsnet.thinglinks.protocol.enumeration.ProductModelQueryStatusEnum;
import com.mqttsnet.thinglinks.protocol.vo.param.ProductModelQueryParam;
import com.mqttsnet.thinglinks.protocol.vo.result.ProductModelQueryResultVO;
import com.mqttsnet.thinglinks.protocol.vo.result.ProductModelResultVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 物模型查询响应装配器 ── 投影出网结构、按 serviceCodes 过滤、按体积切片。
 *
 * <p>切片单位是"服务"而不是字节:每一片都是结构完整的 JSON,设备收一片就能合并一片,
 * 不需要在设备侧维护拼接缓冲区。绝大多数产品一次就拉完,分片对它们是透明的。
 *
 * @author mqttsnet
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ProductModelQueryAssembler {

    private final ModelQueryProperties modelQueryProperties;

    /**
     * 装配响应体。
     *
     * @param param                 请求参数(可为 null,视同全缺省)
     * @param productIdentification 已解析并校验通过的产品标识
     * @param versionNo             已解析的版本序号
     * @param source                该版本的内部物模型
     * @param encrypted             设备是否启用传输加密(启用则按密文膨胀折算预算)
     * @return 响应体;serviceOffset 越界返 {@link ProductModelQueryStatusEnum#INVALID_PARAM}
     */
    public ProductModelQueryResultVO assemble(ProductModelQueryParam param,
                                              String productIdentification,
                                              String versionNo,
                                              ProductModelCacheVO source,
                                              boolean encrypted) {
        ProductModelResultVO model = ProductModelProtocolConverter.toProtocolModel(source);
        List<ProductModelResultVO.ServiceItem> filtered =
            filterServices(model.getServices(), param == null ? null : param.getServiceCodes());
        int serviceTotal = filtered.size();

        int offset = Optional.ofNullable(param).map(ProductModelQueryParam::getServiceOffset).orElse(0);
        if (offset < 0 || (serviceTotal > 0 && offset >= serviceTotal)) {
            log.warn("[model-query] serviceOffset out of range productIdentification={} versionNo={} offset={} total={}",
                productIdentification, versionNo, offset, serviceTotal);
            return ProductModelQueryResultVO.failure(
                ProductModelQueryStatusEnum.INVALID_PARAM, productIdentification, versionNo);
        }

        List<ProductModelResultVO.ServiceItem> slice =
            sliceByBudget(filtered, offset, model, productIdentification, versionNo, encrypted);
        model.setServices(slice);

        return ProductModelQueryResultVO.builder()
            .statusCode(ProductModelQueryStatusEnum.SUCCESS.getValue())
            .statusDesc(ProductModelQueryStatusEnum.SUCCESS.getDesc())
            .productIdentification(productIdentification)
            .versionNo(versionNo)
            .serviceTotal(serviceTotal)
            .serviceOffset(offset)
            .hasMore(offset + slice.size() < serviceTotal)
            .model(model)
            .build();
    }

    /**
     * 按 serviceCodes 过滤。空集合视同不过滤 ── 与"过滤后一个都不剩"是两种语义,
     * 后者应如实返回空服务列表,让设备知道自己要的服务在这个版本上不存在。
     */
    private List<ProductModelResultVO.ServiceItem> filterServices(List<ProductModelResultVO.ServiceItem> services,
                                                                  List<String> serviceCodes) {
        List<ProductModelResultVO.ServiceItem> all =
            Optional.ofNullable(services).orElseGet(Collections::emptyList);
        if (CollUtil.isEmpty(serviceCodes)) {
            return all;
        }
        Set<String> wanted = new LinkedHashSet<>(serviceCodes);
        return all.stream().filter(svc -> wanted.contains(svc.getServiceCode())).toList();
    }

    /**
     * 从 offset 起按字节预算取服务。预算 = 上限 - 去掉服务列表后的模型骨架开销。
     *
     * <p>单个服务自身就超预算时仍然返回它:否则本片取不到任何服务、hasMore 恒为 true,
     * 设备会陷入死循环。这种情况打 error 日志给出可执行的处置(拆服务或调高上限),
     * 因为平台已经没有比"服务"更细的切分粒度了。
     */
    private List<ProductModelResultVO.ServiceItem> sliceByBudget(List<ProductModelResultVO.ServiceItem> services,
                                                                 int offset,
                                                                 ProductModelResultVO model,
                                                                 String productIdentification,
                                                                 String versionNo,
                                                                 boolean encrypted) {
        int budget = effectiveBudget(encrypted) - skeletonBytes(model);
        List<ProductModelResultVO.ServiceItem> slice = new ArrayList<>();
        int used = 0;
        for (int i = offset; i < services.size(); i++) {
            ProductModelResultVO.ServiceItem service = services.get(i);
            int size = jsonBytes(service);
            if (!slice.isEmpty() && used + size > budget) {
                break;
            }
            if (slice.isEmpty() && size > budget) {
                log.error("[model-query] single service exceeds payload budget, sending anyway "
                        + "productIdentification={} versionNo={} serviceCode={} serviceBytes={} budget={} "
                        + "── broker 可能丢弃该报文,请拆分该服务或调高 thinglinks.mqs.model-query.payload-max-bytes",
                    productIdentification, versionNo, service.getServiceCode(), size, budget);
            }
            slice.add(service);
            used += size;
        }
        return slice;
    }

    /**
     * 有效预算 ── 设备开加密时按密文膨胀折算,避免明文卡在线内、密文超出 broker 上限。
     */
    private int effectiveBudget(boolean encrypted) {
        int max = modelQueryProperties.getPayloadMaxBytes();
        if (!encrypted) {
            return max;
        }
        int percent = Math.max(100, modelQueryProperties.getCipherInflationPercent());
        return (int) ((long) max * 100 / percent);
    }

    /**
     * 模型骨架(不含服务)的序列化开销,让预算把产品级字段也算进去。
     */
    private int skeletonBytes(ProductModelResultVO model) {
        List<ProductModelResultVO.ServiceItem> services = model.getServices();
        model.setServices(Collections.emptyList());
        int bytes = jsonBytes(model);
        model.setServices(services);
        return bytes;
    }

    private int jsonBytes(Object value) {
        return JSON.toJSONString(value).getBytes(StandardCharsets.UTF_8).length;
    }
}
