package com.mqttsnet.thinglinks.system.api;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.model.vo.result.ResourceApiVO;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;

import java.util.List;

/**
 * 资源API
 *
 * @author mqttsnet
 */
@HttpExchange("/inner/defResource")
public interface DefResourceApi {

    /**
     * 查询系统中配置的 URI 与权限码关系
     */
    @GetExchange("/findAllApi")
    R<List<ResourceApiVO>> findAllApi();
}
