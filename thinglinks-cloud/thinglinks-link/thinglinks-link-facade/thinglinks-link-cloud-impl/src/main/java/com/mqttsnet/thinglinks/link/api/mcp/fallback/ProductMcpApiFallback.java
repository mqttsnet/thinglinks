package com.mqttsnet.thinglinks.link.api.mcp.fallback;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.link.api.mcp.ProductMcpApi;
import com.mqttsnet.thinglinks.product.vo.param.ProductParamVO;

/**
 * 产品 MCP 接口熔断。返回 {@code R.timeout()} 而非空数据：
 * 后者会让模型把链路故障讲成「这个产品没有物模型」。
 *
 * @author mqttsnet
 * @date 2026-08-18
 */
public class ProductMcpApiFallback implements ProductMcpApi {

    @Override
    public R<ProductParamVO> getThingModel(String productIdentification) {
        return R.timeout();
    }
}
