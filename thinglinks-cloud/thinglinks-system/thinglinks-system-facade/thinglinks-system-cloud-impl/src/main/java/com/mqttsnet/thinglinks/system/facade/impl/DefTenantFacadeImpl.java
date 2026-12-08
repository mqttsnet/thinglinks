package com.mqttsnet.thinglinks.system.facade.impl;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.system.api.DefTenantApi;
import com.mqttsnet.thinglinks.system.api.DefTenantInnerApi;
import com.mqttsnet.thinglinks.system.entity.tenant.DefTenant;
import com.mqttsnet.thinglinks.system.facade.DefTenantFacade;
import com.mqttsnet.thinglinks.system.vo.result.tenant.DefTenantMcpResultVO;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 *
 * @author tangyh
 * @since 2024/12/19 22:21
 */
@Service
@RequiredArgsConstructor
public class DefTenantFacadeImpl implements DefTenantFacade {
    @Autowired
    @Lazy  // 一定要延迟加载，否则thinglinks-gateway-server无法启动
    private DefTenantApi defTenantApi;

    @Autowired
    @Lazy
    private DefTenantInnerApi defTenantInnerApi;

    @Override
    public R<List<DefTenant>> findAllTenant() {
        return defTenantApi.findAllTenant();
    }

    @Override
    public R<DefTenantMcpResultVO> findSelf(Long tenantId) {
        return defTenantInnerApi.findSelf(tenantId);
    }
}
