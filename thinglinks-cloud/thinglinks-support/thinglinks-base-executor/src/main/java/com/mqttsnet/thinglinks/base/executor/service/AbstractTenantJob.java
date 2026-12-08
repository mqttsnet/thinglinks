package com.mqttsnet.thinglinks.base.executor.service;

import cn.hutool.core.util.IdUtil;
import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.context.ContextConstants;
import com.mqttsnet.thinglinks.system.entity.tenant.DefTenant;
import com.mqttsnet.thinglinks.system.service.tenant.DefTenantService;
import com.xxl.job.core.context.XxlJobHelper;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;
import java.util.function.BiConsumer;

/**
 * @author mqttsnet
 * @date 2021/1/4 11:35 下午
 */
public abstract class AbstractTenantJob {
    @Autowired
    private DefTenantService defTenantService;

    protected void loadTenant(BiConsumer<DefTenant, String> consumer) {
        String traceId = IdUtil.fastSimpleUUID();
        MDC.put(ContextConstants.TRACE_ID_HEADER, StrUtil.isEmpty(traceId) ? StrUtil.EMPTY : traceId);

        // 走 findNormalTenant 而非自己拼 wrapper：每次任务触发都全表查一次 def_tenant，
        // 高频任务下这是打在默认库上的固定开销，统一入口才能吃到列表缓存
        List<DefTenant> list = defTenantService.findNormalTenant();

        list.forEach(tenant -> {
            MDC.put(ContextConstants.TENANT_ID_KEY, tenant.getCode());
            consumer.accept(tenant, XxlJobHelper.getJobParam());
        });
    }

}
