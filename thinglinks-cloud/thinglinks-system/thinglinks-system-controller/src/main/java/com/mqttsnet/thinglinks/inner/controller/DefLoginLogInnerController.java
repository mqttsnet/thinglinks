package com.mqttsnet.thinglinks.inner.controller;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.interfaces.echo.EchoService;
import com.mqttsnet.thinglinks.system.converter.DefLoginLogMcpConverter;
import com.mqttsnet.thinglinks.system.service.system.DefLoginLogService;
import com.mqttsnet.thinglinks.system.vo.result.system.DefLoginLogHistoryMcpResultVO;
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
 * 登录日志
 * </p>
 * 时间窗以天数传入而不是 {@code LocalDateTime}：跨 HTTP Interface 边界的时间序列化
 * 依赖两端格式约定，传整数天数没有这个问题，窗口起点在服务端算。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
@Slf4j
@RestController
@RequestMapping("/inner/defLoginLog")
@RequiredArgsConstructor
@Tag(name = "inner-登录日志")
public class DefLoginLogInnerController {

    private final EchoService echoService;
    private final DefLoginLogService defLoginLogService;

    @Parameter(name = "tenantId", description = "租户ID", schema = @Schema(type = DATA_TYPE_LONG), in = ParameterIn.QUERY)
    @Parameter(name = "userId", description = "用户ID", schema = @Schema(type = DATA_TYPE_LONG), in = ParameterIn.QUERY)
    @Parameter(name = "days", description = "回溯天数，缺省 30，上限 180", in = ParameterIn.QUERY)
    @Parameter(name = "limit", description = "返回条数上限，缺省 20，上限 100", in = ParameterIn.QUERY)
    @Operation(summary = "查询本人登录记录", description = "按时间倒序，白名单裁剪，返回窗口内真实总数与截断标记")
    @GetMapping("/selfHistory")
    public R<DefLoginLogHistoryMcpResultVO> findSelfHistory(@RequestParam Long tenantId,
                                                         @RequestParam Long userId,
                                                         @RequestParam(required = false) Integer days,
                                                         @RequestParam(required = false) Integer limit) {
        // 时间窗与条数的缺省值和上限都在 Service 里收口，这里不重复一份
        DefLoginLogService.SelfHistory history = defLoginLogService.findSelfHistory(tenantId, userId, days, limit);
        // 白名单裁剪集中在 Converter，Service 只取数不掺出参形态
        DefLoginLogHistoryMcpResultVO result = DefLoginLogMcpConverter.toHistory(history.page(), history.since());
        // @Echo 标在单条记录上，故传 records 而不是 result
        echoService.action(result.getRecords());
        return R.success(result);
    }
}
