package com.mqttsnet.thinglinks.link.api.mcp;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.product.vo.param.ProductParamVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;

/**
 * 产品-MCP 接口。对应 {@code ProductMcpInnerController}。
 *
 * @author mqttsnet
 * @date 2026-08-18
 */
@HttpExchange("/inner/mcp/product")
public interface ProductMcpApi {

    @Operation(summary = "MCP产品物模型")
    @GetExchange(url = "/getThingModel")
    R<ProductParamVO> getThingModel(
            @Parameter(description = "产品标识", required = true) @RequestParam("productIdentification") String productIdentification);
}
