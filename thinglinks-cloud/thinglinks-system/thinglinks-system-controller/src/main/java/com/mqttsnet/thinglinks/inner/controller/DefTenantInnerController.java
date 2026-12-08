package com.mqttsnet.thinglinks.inner.controller;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.system.converter.DefTenantMcpConverter;
import com.mqttsnet.basic.interfaces.echo.EchoService;
import com.mqttsnet.thinglinks.system.service.tenant.DefTenantService;
import com.mqttsnet.thinglinks.system.vo.result.tenant.DefTenantMcpResultVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import static com.mqttsnet.thinglinks.common.constant.SwaggerConstants.DATA_TYPE_LONG;

/**
 * <p>
 * 内部控制器
 * 企业
 * </p>
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
@Slf4j
@RestController
@RequestMapping("/inner/defTenant")
@RequiredArgsConstructor
@Tag(name = "inner-企业")
public class DefTenantInnerController {

    private final EchoService echoService;
    private final DefTenantService defTenantService;

    @Parameter(name = "tenantId", description = "租户ID", schema = @Schema(type = DATA_TYPE_LONG), in = ParameterIn.QUERY)
    @Operation(summary = "查询租户自身信息", description = "白名单裁剪并对联系方式脱敏")
    @GetMapping("/self")
    public R<DefTenantMcpResultVO> findSelf(@RequestParam Long tenantId) {
        DefTenantMcpResultVO result = DefTenantMcpConverter.toSelf(defTenantService.getByIdCache(tenantId));
        // 字典字段回显在数据 owner 一侧完成：echo 机制底层走 /echo/**，
        // 不该由调用方（ai 服务）触发——那会绕过「工具只调 inner」的约定
        echoService.action(result);
        return R.success(result);
    }
}
