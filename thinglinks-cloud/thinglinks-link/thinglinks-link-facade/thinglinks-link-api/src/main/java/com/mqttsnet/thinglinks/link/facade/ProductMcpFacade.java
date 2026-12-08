package com.mqttsnet.thinglinks.link.facade;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.product.vo.param.ProductParamVO;

/**
 * 产品-MCP 接口。与 {@link ProductOpenInnerFacade} 的分工见 {@code ProductMcpInnerController}。
 *
 * @author mqttsnet
 * @date 2026-08-18
 */
public interface ProductMcpFacade {

    /**
     * 产品物模型：服务、属性与命令。
     *
     * @param productIdentification 产品标识
     * @return 物模型；产品不存在或不在数据范围内时 data 为 null
     */
    R<ProductParamVO> getThingModel(String productIdentification);
}
