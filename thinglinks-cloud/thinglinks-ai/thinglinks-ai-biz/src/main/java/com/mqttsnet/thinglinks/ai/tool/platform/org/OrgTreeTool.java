package com.mqttsnet.thinglinks.ai.tool.platform.org;

import com.mqttsnet.thinglinks.ai.tool.ToolErrors;
import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.ai.vo.result.OrgTreeResultVO;
import com.mqttsnet.thinglinks.base.facade.BaseEmployeeFacade;
import com.mqttsnet.thinglinks.base.vo.result.user.BaseOrgMcpResultVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * 组织架构。取数走 {@link BaseEmployeeFacade#listOrgsByNorthbound}，底层为 {@code /inner/baseEmployee}。
 *
 * <p><b>「按组织选人」的入口</b>：拿到 orgId 后接 {@code list_employees}。
 * 与设备侧 {@code list_device_groups} → {@code list_devices} 完全对应的一对。
 *
 * <p>组织名<b>可以搜</b>（{@code base_org.name} 未加密，本就声明了 {@code condition = LIKE}）——
 * 这一点与设备名、分组名、用户名都不同，那三个都是加密列搜不了。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OrgTreeTool {

    private static final int DEFAULT_LIMIT = 50;
    private static final int MAX_LIMIT = 200;

    private final BaseEmployeeFacade baseEmployeeFacade;

    /**
     * @param type  组织类型（10-单位 20-部门），可空
     * @param name  组织名称关键字，可空
     * @param state 是否启用，可空
     * @param limit 返回条数上限，可空
     */
    public OrgTreeResultVO listOrgs(String type, String name, Boolean state, Integer limit) {
        Long tenantId = ContextUtil.getTenantId();
        ArgumentAssert.notNull(tenantId, "无法获取当前租户");

        int normalizedLimit = limit == null || limit <= 0 ? DEFAULT_LIMIT : Math.min(limit, MAX_LIMIT);

        R<List<BaseOrgMcpResultVO>> result =
                baseEmployeeFacade.listOrgsByNorthbound(type, name, state, normalizedLimit);
        if (result.getCode() == R.TIMEOUT_CODE) {
            throw ToolErrors.downstreamUnavailable("组织服务");
        }
        if (!result.getIsSuccess()) {
            throw BizException.wrap(StrUtil.blankToDefault(result.getMsg(), "查询组织架构失败，请稍后重试"));
        }
        List<BaseOrgMcpResultVO> source = Optional.ofNullable(result.getData()).orElseGet(Collections::emptyList);
        // 下游多取一条用于判断截断，这里据此设标记并裁回上限
        boolean truncated = source.size() > normalizedLimit;
        List<BaseOrgMcpResultVO> kept = truncated ? source.subList(0, normalizedLimit) : source;

        List<OrgTreeResultVO.Org> orgs = kept.stream()
                .filter(Objects::nonNull)
                .map(OrgTreeTool::toOrg)
                .toList();

        log.info("[ai-mcp] listOrgs tenantId={} type={} name={} orgs={} truncated={}",
                tenantId, type, name, orgs.size(), truncated);

        return OrgTreeResultVO.builder()
                .type(type)
                .name(name)
                .total(orgs.size())
                .truncated(truncated)
                .orgs(orgs)
                .build();
    }

    private static OrgTreeResultVO.Org toOrg(BaseOrgMcpResultVO org) {
        return OrgTreeResultVO.Org.builder()
                .orgId(org.getOrgId())
                .name(org.getName())
                .shortName(org.getShortName())
                .typeDesc(org.getTypeDesc())
                .parentId(org.getParentId())
                .treeGrade(org.getTreeGrade())
                .state(org.getState())
                .employeeCount(org.getEmployeeCount())
                .build();
    }
}
