package com.mqttsnet.thinglinks.inner.controller;

import com.mqttsnet.basic.exception.BaseUncheckedException;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.datascope.DataScopeHelper;
import com.mqttsnet.thinglinks.product.service.ProductService;
import com.mqttsnet.thinglinks.product.vo.param.ProductParamVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 产品-MCP 内部接口
 * HTTP Interface 服务间 RPC(Nacos 直连、不过网关)：无需 Token；网关拒绝外部访问。
 *
 * <p><b>与 {@code /inner/productOpen} 的分工</b>：那组带 {@code ByNorthbound} 后缀的是<b>北向</b>语义、
 * openapi 对外开放；本组只服务 AI 服务的 MCP 工具。分开是为了让 MCP 这边的裁剪与数据权限收窄
 * 不波及对外接口。
 *
 * <p>业务逻辑不重复实现，一律复用 service 层；本类只做数据权限与出参裁剪。
 *
 * @author mqttsnet
 * @date 2026-08-18
 */
@Slf4j
@RestController
@RequestMapping("/inner/mcp/product")
@RequiredArgsConstructor
@Tag(name = "inner-产品MCP接口")
public class ProductMcpInnerController {

    private final ProductService productService;

    /**
     * 产品物模型：服务、属性（含数据类型/单位/量程/枚举）与命令。
     *
     * <p>参数走查询串而非路径变量：产品标识是雪花 ID，放路径上遇到前导零之类的形态
     * 会被路由规则吃掉，而查询串没有这个问题。
     *
     * @param productIdentification 产品标识
     * @return 物模型；产品不存在或不在数据范围内时 data 为 null
     */
    @Operation(summary = "MCP产品物模型", description = "服务、属性与命令的完整定义")
    @GetMapping("/getThingModel")
    public R<ProductParamVO> getThingModel(
            @Parameter(description = "产品标识", required = true) @RequestParam("productIdentification") String productIdentification) {
        try {
            log.info("[mcp] getThingModel productIdentification:{}", productIdentification);
            ArgumentAssert.notBlank(productIdentification, "产品标识不能为空");
            DataScopeHelper.startDataScope("product");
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
