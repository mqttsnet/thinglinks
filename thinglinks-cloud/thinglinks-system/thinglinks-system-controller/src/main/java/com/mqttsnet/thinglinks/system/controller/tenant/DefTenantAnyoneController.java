package com.mqttsnet.thinglinks.system.controller.tenant;

import com.mqttsnet.basic.annotation.log.WebLog;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.base.controller.PageController;
import com.mqttsnet.basic.base.controller.SuperSimpleController;
import com.mqttsnet.basic.base.entity.SuperEntity;
import com.mqttsnet.basic.database.mybatis.conditions.Wraps;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.basic.utils.BeanPlusUtil;
import com.mqttsnet.basic.base.request.PageParams;
import com.mqttsnet.basic.database.mybatis.conditions.query.QueryWrap;
import com.mqttsnet.basic.interfaces.echo.EchoService;
import com.mqttsnet.thinglinks.system.entity.tenant.DefTenant;
import com.mqttsnet.thinglinks.system.service.tenant.DefTenantService;
import com.mqttsnet.thinglinks.system.vo.query.tenant.DefTenantPageQuery;
import com.mqttsnet.thinglinks.system.vo.result.tenant.DefTenantResultVO;
import com.mqttsnet.thinglinks.system.vo.save.tenant.DefTenantSaveVO;
import com.mqttsnet.thinglinks.system.vo.update.tenant.DefTenantUpdateVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.validation.annotation.Validated;
import jakarta.validation.constraints.NotEmpty;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;


/**
 * <p>
 * 前端控制器
 * 企业
 * </p>
 *
 * @author mqttsnet
 * @date 2021-09-13
 */
@Slf4j
@Validated
@RequiredArgsConstructor
@RestController
@RequestMapping("/anyone/defTenant")
@Tag(name = "我的企业")
public class DefTenantAnyoneController extends SuperSimpleController<DefTenantService, Long, DefTenant>
        implements PageController<Long, DefTenant, DefTenantPageQuery, DefTenantResultVO> {

    private final EchoService echoService;

    @Override
    public EchoService getEchoService() {
        return echoService;
    }

    @Override
    public Class<DefTenantResultVO> getResultVOClass() {
        return DefTenantResultVO.class;
    }

    @Override
    public QueryWrap<DefTenant> handlerWrapper(DefTenant model, PageParams<DefTenantPageQuery> params) {
        return superService.ownedApplications(PageController.super.handlerWrapper(model, params));
    }

    @GetMapping("/{id:[0-9]+}")
    public R<DefTenantResultVO> get(@PathVariable Long id) {
        return getDetail(id);
    }

    @GetMapping("/detail")
    public R<DefTenantResultVO> getDetail(@RequestParam Long id) {
        var query = new QueryWrap<>(DefTenant.class);
        query.lambda().eq(DefTenant::getId, id);
        var found = listOwned(query);
        ArgumentAssert.notEmpty(found, "企业申请不存在或无权查看");
        return success(found.getFirst());
    }

    @PostMapping("/query")
    public R<List<DefTenantResultVO>> query(@RequestBody DefTenantPageQuery model) {
        return success(listOwned(Wraps.q(BeanPlusUtil.toBean(model, DefTenant.class))));
    }

    @PostMapping({"/queryIds", "/findByIds"})
    public R<List<DefTenantResultVO>> queryIds(@RequestBody @NotEmpty List<Long> ids) {
        var query = new QueryWrap<>(DefTenant.class);
        query.lambda().in(DefTenant::getId, ids);
        return success(listOwned(query));
    }

    private List<DefTenantResultVO> listOwned(QueryWrap<DefTenant> query) {
        var rows = superService.list(superService.ownedApplications(query));
        var result = BeanPlusUtil.toBeanList(rows, DefTenantResultVO.class);
        echoService.action(result);
        return result;
    }

    @PostMapping
    @WebLog(value = "申请企业", request = false)
    public R<DefTenant> save(@RequestBody @Validated DefTenantSaveVO application) {
        return success(superService.register(application));
    }

    @PutMapping
    @WebLog(value = "编辑企业申请", request = false)
    public R<DefTenant> update(@RequestBody @Validated(SuperEntity.Update.class) DefTenantUpdateVO application) {
        return success(superService.updateApplication(application));
    }

    @DeleteMapping
    @WebLog("删除企业申请")
    public R<Boolean> delete(@RequestBody @NotEmpty List<Long> ids) {
        return success(superService.deleteApplications(ids));
    }

    @Operation(summary = "撤回或重新发起我的企业申请")
    @PostMapping("/updateStatus")
    @WebLog("变更企业申请状态")
    public R<Boolean> updateStatus(@RequestParam @NotNull Long id, @RequestParam @NotNull String status) {
        return success(superService.changeApplicationStatus(id, status));
    }
}
