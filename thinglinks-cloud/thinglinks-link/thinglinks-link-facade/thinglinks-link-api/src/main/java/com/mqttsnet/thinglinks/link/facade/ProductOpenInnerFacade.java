package com.mqttsnet.thinglinks.link.facade;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.product.vo.param.ProductParamVO;
import com.mqttsnet.thinglinks.product.vo.result.ProductResultVO;
import com.mqttsnet.thinglinks.productversion.vo.result.ProductVersionDistributionMcpResultVO;

/**
 * 产品-开放接口API
 *
 * @author mqttsnet
 * @date 2025-06-22
 */
public interface ProductOpenInnerFacade {

    /**
     * 北向API-根据产品标识查询产品详情
     *
     * @param productIdentification 产品标识
     * @return {@link R<ProductResultVO>} 产品详情信息
     */
    R<ProductResultVO> getProductDetailByNorthbound(String productIdentification);

    /**
     * 北向API-根据产品标识查询产品物模型（包含服务、属性、命令）
     *
     * @param productIdentification 产品标识
     * @return {@link R<ProductParamVO>} 产品物模型完整信息
     */
    R<ProductParamVO> getProductThingModelByNorthbound(String productIdentification);

    /**
     * 北向API-产品版本分布：各产品版本上各绑了多少台设备，并带该版本的发布状态。
     *
     * <p>回答「发布之后还有多少台没切过来」。未绑定版本的设备单独计数，
     * 版本表里已经查不到的版本标 {@code versionExists=false} 而不是丢掉——
     * 静默过滤会让设备数对不上。
     *
     * @param productIdentification 产品标识
     * @return {@link R<ProductVersionDistributionMcpResultVO>} 版本分布
     */
    R<ProductVersionDistributionMcpResultVO> getProductVersionDistributionByNorthbound(String productIdentification);
}
