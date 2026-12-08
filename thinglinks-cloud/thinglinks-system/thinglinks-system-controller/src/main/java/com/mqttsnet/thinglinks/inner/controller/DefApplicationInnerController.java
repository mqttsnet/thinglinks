package com.mqttsnet.thinglinks.inner.controller;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.system.converter.DefApplicationMcpConverter;
import com.mqttsnet.basic.interfaces.echo.EchoService;
import com.mqttsnet.thinglinks.system.service.application.DefApplicationService;
import com.mqttsnet.thinglinks.system.vo.result.application.DefApplicationMcpResultVO;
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

import java.util.List;

import static com.mqttsnet.thinglinks.common.constant.SwaggerConstants.DATA_TYPE_LONG;

/**
 * <p>
 * 内部控制器
 * 应用
 * </p>
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
@Slf4j
@RestController
@RequestMapping("/inner/defApplication")
@RequiredArgsConstructor
@Tag(name = "inner-应用")
public class DefApplicationInnerController {

    private final EchoService echoService;
    private final DefApplicationService defApplicationService;

    @Parameter(name = "tenantId", description = "租户ID", schema = @Schema(type = DATA_TYPE_LONG), in = ParameterIn.QUERY)
    @Operation(summary = "查询租户已开通的应用", description = "白名单裁剪，不含 appKey 与 appSecret")
    @GetMapping("/listSelf")
    public R<List<DefApplicationMcpResultVO>> listSelf(@RequestParam Long tenantId) {
        List<DefApplicationMcpResultVO> result = DefApplicationMcpConverter.toSelfList(
                defApplicationService.findMyApplication(tenantId, null));
        // 字典回显在数据 owner 一侧完成，echo 底层走 /echo/**，不该由调用方触发
        echoService.action(result);
        return R.success(result);
    }
}
