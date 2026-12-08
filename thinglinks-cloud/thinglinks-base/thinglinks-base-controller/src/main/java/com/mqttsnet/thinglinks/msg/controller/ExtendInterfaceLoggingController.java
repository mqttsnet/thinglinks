package com.mqttsnet.thinglinks.msg.controller;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.base.controller.SuperController;
import com.mqttsnet.basic.base.request.PageParams;
import com.mqttsnet.basic.boot.utils.WebUtils;
import com.mqttsnet.thinglinks.oauth.support.OperationsAccess;
import com.mqttsnet.basic.interfaces.echo.EchoService;
import com.mqttsnet.thinglinks.msg.entity.ExtendInterfaceLogging;
import com.mqttsnet.thinglinks.msg.service.ExtendInterfaceLoggingService;
import com.mqttsnet.thinglinks.msg.vo.query.ExtendInterfaceLoggingPageQuery;
import com.mqttsnet.thinglinks.msg.vo.result.ExtendInterfaceLoggingResultVO;
import com.mqttsnet.thinglinks.msg.vo.save.ExtendInterfaceLoggingSaveVO;
import com.mqttsnet.thinglinks.msg.vo.update.ExtendInterfaceLoggingUpdateVO;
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
 * 接口执行日志记录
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
@RequestMapping("/extendInterfaceLogging")
@Tag(name = "接口执行日志记录")
public class ExtendInterfaceLoggingController extends SuperController<ExtendInterfaceLoggingService, Long, ExtendInterfaceLogging, ExtendInterfaceLoggingSaveVO,
        ExtendInterfaceLoggingUpdateVO, ExtendInterfaceLoggingPageQuery, ExtendInterfaceLoggingResultVO> {
    private final EchoService echoService;
    private final OperationsAccess operationsAccess;

    @Override
    public EchoService getEchoService() {
        return echoService;
    }

    @Override
    public IPage<ExtendInterfaceLogging> query(PageParams<ExtendInterfaceLoggingPageQuery> params) {
        Long tenantId = params.getModel().getTenantId();
        operationsAccess.selectLogTenant(tenantId, "tenant:ops:interfaces:log:logging");
        return super.query(params);
    }

    /**
     * 运维清理指定企业的日志：企业由 tenantId 参数指定。
     * TenantId 请求头只代表当前登录的企业，网关不允许改成别的企业。
     */
    @Override
    public R<Boolean> handlerDelete(List<Long> ids) {
        String tenant = WebUtils.request().getParameter("tenantId");
        if (tenant != null && !tenant.isBlank()) {
            operationsAccess.selectLogTenant(Long.valueOf(tenant), "tenant:ops:interfaces:log:logging:delete");
        }
        return R.successDef(true);
    }
}
