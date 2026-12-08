package com.mqttsnet.thinglinks.link.facade.impl;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.link.api.mcp.ProductMcpApi;
import com.mqttsnet.thinglinks.link.facade.ProductMcpFacade;
import com.mqttsnet.thinglinks.product.vo.param.ProductParamVO;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

/**
 * 产品-MCP 远程实现。
 *
 * @author mqttsnet
 * @date 2026-08-18
 */
@Service
public class ProductMcpFacadeImpl implements ProductMcpFacade {

    @Autowired
    @Lazy
    private ProductMcpApi productMcpApi;

    @Override
    public R<ProductParamVO> getThingModel(String productIdentification) {
        return productMcpApi.getThingModel(productIdentification);
    }
}
