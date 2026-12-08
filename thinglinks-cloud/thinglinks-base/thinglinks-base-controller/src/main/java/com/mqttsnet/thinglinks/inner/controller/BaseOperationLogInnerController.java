package com.mqttsnet.thinglinks.inner.controller;

import com.mqttsnet.thinglinks.datascope.DataScopeHelper;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.interfaces.echo.EchoService;
import com.mqttsnet.thinglinks.base.converter.BaseOperationLogMcpConverter;
import com.mqttsnet.thinglinks.base.service.system.BaseOperationLogService;
import com.mqttsnet.thinglinks.base.vo.result.system.BaseOperationLogAuditMcpResultVO;
import com.mqttsnet.thinglinks.base.vo.result.system.BaseOperationLogHistoryMcpResultVO;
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

/**
 * <p>
 * 内部控制器
 * 操作日志
 * </p>
 * 时间窗以天数传入而不是 {@code LocalDateTime}：跨 HTTP Interface 边界传整数不依赖时间格式约定。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
@Slf4j
@RestController
@RequestMapping("/inner/baseOperationLog")
@RequiredArgsConstructor
@Tag(name = "inner-操作日志")
public class BaseOperationLogInnerController {

    private final EchoService echoService;
    private final BaseOperationLogService baseOperationLogService;

    @Parameter(name = "userId", description = "用户ID", schema = @Schema(type = "long"), in = ParameterIn.QUERY)
    @Parameter(name = "days", description = "回溯天数，缺省 30，上限 180", in = ParameterIn.QUERY)
    @Parameter(name = "limit", description = "返回条数上限，缺省 20，上限 100", in = ParameterIn.QUERY)
    @Operation(summary = "查询本人操作记录", description = "按时间倒序，白名单裁剪，返回窗口内真实总数与截断标记")
    @GetMapping("/selfHistory")
    public R<BaseOperationLogHistoryMcpResultVO> findSelfHistory(@RequestParam Long userId,
                                                              @RequestParam(required = false) Integer days,
                                                              @RequestParam(required = false) Integer limit) {
        // 时间窗与条数的缺省值和上限都在 Service 里收口，这里不重复一份
        BaseOperationLogService.SelfHistory history = baseOperationLogService.findSelfHistory(userId, days, limit);
        // 白名单裁剪集中在 Converter，Service 只取数不掺出参形态
        BaseOperationLogHistoryMcpResultVO result =
                BaseOperationLogMcpConverter.toHistory(history.page(), history.since());
        // @Echo 标在单条记录上，故传 records 而不是 result
        echoService.action(result.getRecords());
        return R.success(result);
    }

    /**
     * 内部接口-企业范围的操作审计
     *
     * <p>回答「这个配置是谁改的」。与 {@code /self} 的唯一区别是不限定操作人。
     *
     * <p><b>只有操作元信息，没有请求参数与返回值</b>：base_operation_log_ext 里的
     * params / result / exDetail 装的是完整报文，可能带口令与他人数据，整条链路都不取。
     */
    @Operation(summary = "企业范围操作审计", description = "回答「这个配置是谁改的」，只有操作元信息")
    @GetMapping("/audit")
    public R<BaseOperationLogAuditMcpResultVO> findAuditHistory(
            @RequestParam(value = "operator", required = false) String operator,
            @RequestParam(value = "description", required = false) String description,
            @RequestParam(value = "type", required = false) String type,
            @RequestParam(value = "days", required = false) Integer days,
            @RequestParam(value = "limit", required = false) Integer limit) {
        log.info("findAuditHistory operator:{}, description:{}, type:{}, days:{}, limit:{}",
                operator, description, type, days, limit);
        // 数据权限在 Service 里开：按人筛要先查一次员工表，而 DataScopeHelper 是一次性的，
        // 在这里开会被那次查询吃掉，落到操作日志上时已经没有了
        // 与 selfHistory 不同：这里查的是全企业谁改过什么，是别人的数据，要按数据范围收窄
        DataScopeHelper.startDataScope("base_operation_log");
        BaseOperationLogService.AuditHistory history =
                baseOperationLogService.findAuditHistory(operator, description, type, days, limit);
        // 白名单裁剪集中在 Converter，Service 只取数不掺出参形态
        return R.success(BaseOperationLogMcpConverter.toAudit(history.page(), history.since(),
                history.operatorNames(), history.operatorMatched(), operator, description, type));
    }
}
