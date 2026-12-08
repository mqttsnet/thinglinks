package com.mqttsnet.thinglinks.sop.controller.admin;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import com.mqttsnet.basic.annotation.log.WebLog;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.base.controller.SuperController;
import com.mqttsnet.basic.interfaces.echo.EchoService;
import com.mqttsnet.basic.utils.BeanPlusUtil;
import com.mqttsnet.thinglinks.sop.entity.SopDocApp;
import com.mqttsnet.thinglinks.sop.service.SopDocAppService;
import com.mqttsnet.thinglinks.sop.vo.query.SopDocAppPageQuery;
import com.mqttsnet.thinglinks.sop.vo.result.SopDocAppResultVO;
import com.mqttsnet.thinglinks.sop.vo.save.SopDocAppSaveVO;
import com.mqttsnet.thinglinks.sop.vo.update.SopDocAppTokenVO;
import com.mqttsnet.thinglinks.sop.vo.update.SopDocAppUpdateVO;

/**
 * <p>
 * 前端控制器
 * 文档应用
 * </p>
 *
 * @author zuihou
 * @since 2025-05-07 10:52:47
 *
 */
@Slf4j
@RequiredArgsConstructor
@Validated
@RestController
@RequestMapping("/sopDocApp")
@Tag(name = "文档应用")
public class SopDocAppController extends SuperController<SopDocAppService, Long, SopDocApp, SopDocAppSaveVO, SopDocAppUpdateVO, SopDocAppPageQuery, SopDocAppResultVO> {
    private final EchoService echoService;

    @Override
    public EchoService getEchoService() {
        return echoService;
    }

    @Operation(summary = "修改应用token", description = "换 token 会清空该应用下的原有文档,并按新 token 重新回填应用名称、同步文档")
    @PostMapping("/changeToken")
    @WebLog("'修改应用token:' + #param?.id")
    public R<SopDocAppResultVO> changeToken(@Validated @RequestBody SopDocAppTokenVO param) {
        SopDocApp docApp = superService.changeToken(param.getId(), param.getToken());
        return success(BeanPlusUtil.toBean(docApp, SopDocAppResultVO.class));
    }

}


