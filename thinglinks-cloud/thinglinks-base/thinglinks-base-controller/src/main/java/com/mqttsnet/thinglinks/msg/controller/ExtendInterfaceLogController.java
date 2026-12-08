package com.mqttsnet.thinglinks.msg.controller;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.base.controller.SuperController;
import com.mqttsnet.basic.base.request.PageParams;
import com.mqttsnet.basic.boot.utils.WebUtils;
import com.mqttsnet.thinglinks.oauth.support.OperationsAccess;
import com.mqttsnet.basic.database.mybatis.conditions.query.QueryWrap;
import com.mqttsnet.basic.interfaces.echo.EchoService;
import com.mqttsnet.thinglinks.msg.entity.ExtendInterfaceLog;
import com.mqttsnet.thinglinks.msg.service.ExtendInterfaceLogService;
import com.mqttsnet.thinglinks.msg.vo.query.ExtendInterfaceLogPageQuery;
import com.mqttsnet.thinglinks.msg.vo.result.ExtendInterfaceLogResultVO;
import com.mqttsnet.thinglinks.msg.vo.save.ExtendInterfaceLogSaveVO;
import com.mqttsnet.thinglinks.msg.vo.update.ExtendInterfaceLogUpdateVO;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * <p>
 * 前端控制器
 * 接口执行日志
 * </p>
 *
 * @author mqttsnet
 * @date 2022-07-09 23:58:59
 * @create [2022-07-09 23:58:59] [mqttsnet] 
 */
@Slf4j
@RequiredArgsConstructor
@Validated
@RestController
@RequestMapping("/extendInterfaceLog")
@Tag(name = "接口执行日志")
public class ExtendInterfaceLogController extends SuperController<ExtendInterfaceLogService, Long, ExtendInterfaceLog, ExtendInterfaceLogSaveVO,
        ExtendInterfaceLogUpdateVO, ExtendInterfaceLogPageQuery, ExtendInterfaceLogResultVO> {
    private final EchoService echoService;
    private final OperationsAccess operationsAccess;

    @Override
    public EchoService getEchoService() {
        return echoService;
    }

    @Override
    public QueryWrap<ExtendInterfaceLog> handlerWrapper(ExtendInterfaceLog model, PageParams<ExtendInterfaceLogPageQuery> params) {
        QueryWrap<ExtendInterfaceLog> queryWrap = super.handlerWrapper(model, params);
        Long tenantId = params.getModel().getTenantId();
        operationsAccess.selectLogTenant(tenantId, "tenant:ops:interface:log");
        return queryWrap;
    }

    /**
     * 运维清理指定企业的日志：企业由 tenantId 参数指定。
     * TenantId 请求头只代表当前登录的企业，网关不允许改成别的企业。
     */
    @Override
    public R<Boolean> handlerDelete(List<Long> ids) {
        String tenant = WebUtils.request().getParameter("tenantId");
        if (tenant != null && !tenant.isBlank()) {
            operationsAccess.selectLogTenant(Long.valueOf(tenant), "tenant:ops:interfaces:log:delete");
        }
        return R.successDef(true);
    }
}
