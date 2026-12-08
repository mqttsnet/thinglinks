package com.mqttsnet.thinglinks.base.controller.system;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.base.request.PageParams;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.database.mybatis.conditions.Wraps;
import com.mqttsnet.basic.interfaces.echo.EchoService;
import com.mqttsnet.basic.utils.BeanPlusUtil;
import com.mqttsnet.thinglinks.system.entity.system.DefLoginLog;
import com.mqttsnet.thinglinks.system.service.system.DefLoginLogService;
import com.mqttsnet.thinglinks.system.vo.query.system.DefLoginLogPageQuery;
import com.mqttsnet.thinglinks.system.vo.result.system.DefLoginLogResultVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 当前用户自己的登录日志，供首页动态和个人中心使用。
 * <p>
 * 路径在 /anyone 下，网关只校验登录、不校验接口权限，所以这里只开放这一个查询，并固定按当前租户和当前用户过滤，
 * 忽略前端传入的用户条件。查看全部、删除、清空登录日志在 {@link BaseLoginLogController}，受接口权限控制。
 *
 * @author mqttsnet
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/anyone/baseLoginLog")
@Tag(name = "我的登录日志")
public class MyLoginLogController {

    private final DefLoginLogService defLoginLogService;
    private final EchoService echoService;

    @Operation(summary = "分页查询当前用户的登录日志")
    @PostMapping("/anyOnePage")
    public R<IPage<DefLoginLogResultVO>> anyOnePage(@RequestBody PageParams<DefLoginLogPageQuery> params) {
        IPage<DefLoginLog> page = params.buildPage(DefLoginLog.class);
        defLoginLogService.page(page, Wraps.<DefLoginLog>lbQ()
                .eq(DefLoginLog::getTenantId, ContextUtil.getTenantId())
                .eq(DefLoginLog::getUserId, ContextUtil.getUserId()));
        IPage<DefLoginLogResultVO> result = BeanPlusUtil.toBeanPage(page, DefLoginLogResultVO.class);
        echoService.action(result);
        return R.success(result);
    }
}
