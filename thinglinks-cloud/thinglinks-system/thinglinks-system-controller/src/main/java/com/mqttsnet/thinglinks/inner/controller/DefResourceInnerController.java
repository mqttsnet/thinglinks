package com.mqttsnet.thinglinks.inner.controller;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.model.vo.result.ResourceApiVO;
import com.mqttsnet.thinglinks.system.service.application.DefResourceService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 资源API内部接口（inner）
 * HTTP Interface 服务间 RPC(Nacos 直连、不过网关)：透传 TenantId、无需 Token；网关拒绝外部访问。
 *
 * <p>网关据此构建 URI→权限码 映射，不再直连业务库。
 *
 * @author mqttsnet
 */
@Slf4j
@RestController
@RequestMapping("/inner/defResource")
@RequiredArgsConstructor
@Tag(name = "inner-资源API")
public class DefResourceInnerController {

    private final DefResourceService defResourceService;

    /**
     * 查询系统中配置的 URI 与权限码关系。
     *
     * <p>返回原始列表而非组装好的映射：单体与微服务两种形态对 URI 的处理不同
     * （前者要去掉服务前缀），组装留给各自的实现。
     */
    @Operation(summary = "查询所有资源API", description = "网关构建 URI→权限码 映射用")
    @GetMapping("/findAllApi")
    public R<List<ResourceApiVO>> findAllApi() {
        return R.success(defResourceService.findAllApi());
    }
}
