package com.mqttsnet.thinglinks.service.execution.trigger;

import java.io.Serial;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.StrUtil;
import com.alibaba.fastjson2.JSON;
import com.mqttsnet.basic.cache.redis2.CacheResult;
import com.mqttsnet.basic.cache.repository.CachePlusOps;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.thinglinks.common.cache.rule.trigger.RuleTriggerCacheKeys;
import com.mqttsnet.thinglinks.product.vo.result.ProductResultVO;
import com.mqttsnet.thinglinks.productproperty.vo.result.ProductPropertyResultVO;
import com.mqttsnet.thinglinks.productservice.vo.result.ProductServiceResultVO;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 设备最新物模型快照 ── 事件消费时维护,供"定时规则里的属性条件"与"跨设备条件"评估取最新值。
 *
 * <p><b>按属性合并</b>:设备分次上报不同属性时,快照保留各属性的最新值,而不是被最后一条报文覆盖。
 *
 * <p><b>乱序防回退</b>:CONCURRENTLY 消费下同设备两条消息可能乱序,写前按 {@code eventUtc}
 * 比较(GET-比较-SET,两次往返;写入竞争窗口极小,最坏丢失一次快照更新,下一条上报即恢复,
 * 对"最新值"语义可接受,不为此上 Lua)。
 *
 * @author mqttsnet
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DeviceLatestSnapshotService {

    private final CachePlusOps cachePlusOps;

    /**
     * 快照载体(eventUtc + THING_MODEL 原始 JSON)。
     */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class LatestSnapshot implements Serializable {
        @Serial
        private static final long serialVersionUID = 1L;
        private Long eventUtc;
        private String payload;
    }

    /**
     * 覆盖写最新快照(eventUtc 更新才写,防乱序回退)。
     */
    public void updateLatest(String productIdentification, String deviceIdentification,
                             Long eventUtc, String payload) {
        if (StrUtil.hasBlank(productIdentification, deviceIdentification) || StrUtil.isBlank(payload)) {
            return;
        }
        long effectiveUtc = eventUtc == null ? System.currentTimeMillis() : eventUtc;
        CacheKey key = RuleTriggerCacheKeys.latestSnapshot(productIdentification, deviceIdentification);
        try {
            CacheResult<LatestSnapshot> existing = cachePlusOps.get(key);
            LatestSnapshot current = existing == null ? null : existing.getValue();
            if (current != null && current.getEventUtc() != null && current.getEventUtc() > effectiveUtc) {
                return;
            }
            String merged = merge(current == null ? null : current.getPayload(), payload,
                    productIdentification, deviceIdentification);
            cachePlusOps.set(key, new LatestSnapshot(effectiveUtc, merged));
        } catch (Exception e) {
            log.warn("[LatestSnapshot] update failed product={} device={} err={}",
                    productIdentification, deviceIdentification, e.getMessage());
        }
    }

    /**
     * 按 {@code (serviceCode, propertyCode)} 粒度合并,而不是整条报文覆盖。
     *
     * <p>设备常常分次上报不同属性(多传感器网关、不同采集周期)。整条覆盖的话,快照里永远只有
     * 最后一条报文带的那几个属性 —— 「温度 &gt; 50 且 湿度 &gt; 80」这种跨报文的条件就永远不成立,
     * 而且不报错。合并之后快照才是「这台设备各属性的最新值」。
     *
     * <p>新值覆盖同名属性,新报文没带的属性保留旧值;新报文出现的新服务整段追加。
     *
     * <p>解析不出来时退回「整条覆盖」——宁可回到旧行为,也不要因为合并失败把快照写成空。
     */
    private String merge(String existingPayload, String incomingPayload,
                         String productIdentification, String deviceIdentification) {
        if (StrUtil.isBlank(existingPayload)) {
            return incomingPayload;
        }
        try {
            ProductResultVO snapshot = JSON.parseObject(existingPayload, ProductResultVO.class);
            ProductResultVO incoming = JSON.parseObject(incomingPayload, ProductResultVO.class);
            if (snapshot == null || incoming == null || CollUtil.isEmpty(incoming.getServices())) {
                return incomingPayload;
            }
            if (CollUtil.isEmpty(snapshot.getServices())) {
                return incomingPayload;
            }
            Map<String, ProductServiceResultVO> byServiceCode = new LinkedHashMap<>();
            snapshot.getServices().stream()
                    .filter(service -> service != null && StrUtil.isNotBlank(service.getServiceCode()))
                    .forEach(service -> byServiceCode.put(service.getServiceCode(), service));

            for (ProductServiceResultVO incomingService : incoming.getServices()) {
                if (incomingService == null || StrUtil.isBlank(incomingService.getServiceCode())) {
                    continue;
                }
                ProductServiceResultVO target = byServiceCode.get(incomingService.getServiceCode());
                if (target == null || CollUtil.isEmpty(target.getProperties())) {
                    byServiceCode.put(incomingService.getServiceCode(), incomingService);
                    continue;
                }
                target.setProperties(mergeProperties(target.getProperties(), incomingService.getProperties()));
            }
            // 以新报文为骨架:产品名、版本这些非属性字段跟着最新一条走
            incoming.setServices(new ArrayList<>(byServiceCode.values()));
            return JSON.toJSONString(incoming);
        } catch (Exception e) {
            log.warn("[LatestSnapshot] merge failed, fall back to overwrite. product={} device={} err={}",
                    productIdentification, deviceIdentification, e.getMessage());
            return incomingPayload;
        }
    }

    private List<ProductPropertyResultVO> mergeProperties(List<ProductPropertyResultVO> existing,
                                                          List<ProductPropertyResultVO> incoming) {
        Map<String, ProductPropertyResultVO> byCode = new LinkedHashMap<>();
        existing.stream()
                .filter(property -> property != null && StrUtil.isNotBlank(property.getPropertyCode()))
                .forEach(property -> byCode.put(property.getPropertyCode(), property));
        Optional.ofNullable(incoming).orElse(List.of()).stream()
                .filter(property -> property != null && StrUtil.isNotBlank(property.getPropertyCode()))
                .forEach(property -> byCode.put(property.getPropertyCode(), property));
        return new ArrayList<>(byCode.values());
    }

    /**
     * 读最新快照报文 JSON;无快照返回 empty(调用方自行回退)。
     */
    public Optional<String> getLatestPayload(String productIdentification, String deviceIdentification) {
        if (StrUtil.hasBlank(productIdentification, deviceIdentification)) {
            return Optional.empty();
        }
        try {
            CacheResult<LatestSnapshot> result = cachePlusOps.get(
                    RuleTriggerCacheKeys.latestSnapshot(productIdentification, deviceIdentification));
            LatestSnapshot snapshot = result == null ? null : result.getValue();
            return snapshot == null || StrUtil.isBlank(snapshot.getPayload())
                    ? Optional.empty() : Optional.of(snapshot.getPayload());
        } catch (Exception e) {
            log.warn("[LatestSnapshot] read failed product={} device={} err={}",
                    productIdentification, deviceIdentification, e.getMessage());
            return Optional.empty();
        }
    }
}
