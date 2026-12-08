package com.mqttsnet.thinglinks.system.api;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.system.entity.tenant.DefTenant;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.annotation.GetExchange;

import java.util.List;

/**
 * 租户
 *
 * @author mqttsnet
 * @date 2023/07/02
 */
@HttpExchange("/defTenant")
public interface DefTenantApi {


    @GetExchange(value = "/all")
    R<List<DefTenant>> findAllTenant();

}
