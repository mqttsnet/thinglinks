package com.mqttsnet.thinglinks.system.facade;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.system.entity.tenant.DefTenant;
import com.mqttsnet.thinglinks.system.vo.result.tenant.DefTenantMcpResultVO;

import java.util.List;

/**
 *
 * @author tangyh
 * @since 2024/12/19 22:21
 */
public interface DefTenantFacade {
    R<List<DefTenant>> findAllTenant();

    /**
     * 查询租户自身信息，已按白名单裁剪并对联系方式脱敏
     */
    R<DefTenantMcpResultVO> findSelf(Long tenantId);
}
