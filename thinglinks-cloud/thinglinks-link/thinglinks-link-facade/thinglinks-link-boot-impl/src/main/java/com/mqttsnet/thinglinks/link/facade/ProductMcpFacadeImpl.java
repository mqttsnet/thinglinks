package com.mqttsnet.thinglinks.link.facade;

import com.mqttsnet.basic.exception.BaseUncheckedException;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.product.service.ProductService;
import com.mqttsnet.thinglinks.product.vo.param.ProductParamVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 产品-MCP 本地实现。与 {@code ProductMcpInnerController} 对应；
 * 不调 DataScopeHelper 的理由同 {@code DeviceMcpFacadeImpl}。
 *
 * @author mqttsnet
 * @date 2026-08-18
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ProductMcpFacadeImpl implements ProductMcpFacade {

    private final ProductService productService;

    @Override
    public R<ProductParamVO> getThingModel(String productIdentification) {
        try {
            log.info("[mcp] getThingModel productIdentification:{}", productIdentification);
            ArgumentAssert.notBlank(productIdentification, "产品标识不能为空");
            return R.success(productService.selectFullProductByProductIdentification(productIdentification));
        } catch (BaseUncheckedException e) {
            log.warn("[mcp] 查询产品物模型失败,productIdentification:{},原因:{}", productIdentification, e.getMessage());
            return R.fail(e.getMessage());
        } catch (Exception e) {
            log.error("[mcp] 查询产品物模型失败,productIdentification:{}", productIdentification, e);
            return R.fail("查询产品物模型失败: " + e.getMessage());
        }
    }
}
