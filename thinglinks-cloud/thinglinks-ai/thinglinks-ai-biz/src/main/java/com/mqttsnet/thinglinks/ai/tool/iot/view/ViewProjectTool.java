package com.mqttsnet.thinglinks.ai.tool.iot.view;

import com.mqttsnet.thinglinks.ai.tool.ToolErrors;
import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.ai.vo.result.ViewProjectDetailResultVO;
import com.mqttsnet.thinglinks.ai.vo.result.ViewProjectsResultVO;
import com.mqttsnet.thinglinks.project.vo.result.ViewProjectDetailMcpResultVO;
import com.mqttsnet.thinglinks.project.vo.result.ViewProjectMcpResultVO;
import com.mqttsnet.thinglinks.view.facade.ViewProjectMcpFacade;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * 可视化大屏项目查询。取数走 {@link ViewProjectMcpFacade}，底层为 {@code /inner/mcp/view}。
 *
 * <p>回答「有哪些大屏」「某个大屏上放了什么」「这个大屏的数据从哪来」。
 *
 * <p><b>画布 JSON 不出现在返回里。</b>裁剪与解析在 view 侧的 Converter 完成，
 * 这里只做上限拦截与返回值组装——与其它工具一样，脱敏和裁剪集中在下游一处，
 * 免得两条部署路径的出参形状漂掉。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ViewProjectTool {

    /** 下游的条数上限，见 ViewProjectMcpInnerController */
    private static final int MAX_LIMIT = 100;

    private final ViewProjectMcpFacade viewProjectMcpFacade;

    /**
     * @param projectName 项目名称关键字，可空
     * @param status      状态，可空：1-已发布，-1-未发布
     * @param limit       返回条数上限，可空
     */
    public ViewProjectsResultVO listProjects(String projectName, Integer status, Integer limit) {
        Long tenantId = ContextUtil.getTenantId();
        ArgumentAssert.notNull(tenantId, "无法获取当前租户");

        R<List<ViewProjectMcpResultVO>> result =
                viewProjectMcpFacade.listProjects(projectName, status, limit);
        if (result.getCode() == R.TIMEOUT_CODE) {
            throw ToolErrors.downstreamUnavailable("可视化服务");
        }
        List<ViewProjectMcpResultVO> source = Optional.ofNullable(result.getData())
                .orElseGet(Collections::emptyList);

        // 总数取自下游分页的 count，与返回条数分开：
        // 「共 47 个，这里给出前 20 个」比「20 个，也许还有更多」有用得多
        List<ViewProjectsResultVO.Project> projects = source.stream()
                .map(ViewProjectTool::toProject)
                .toList();
        long matched = source.stream().findFirst()
                .map(ViewProjectMcpResultVO::getTotal)
                .filter(Objects::nonNull)
                .orElse((long) projects.size());
        boolean truncated = matched > projects.size();

        log.info("[ai-mcp] listViewProjects tenantId={} projectName={} status={} returned={} matched={} truncated={}",
                tenantId, projectName, status, projects.size(), matched, truncated);

        return ViewProjectsResultVO.builder()
                .projectName(projectName)
                .status(status)
                .total(projects.size())
                .matched(matched)
                .truncated(truncated)
                .projects(projects)
                .build();
    }

    /**
     * @param projectIdentification 项目标识
     */
    public ViewProjectDetailResultVO getProject(String projectIdentification) {
        Long tenantId = ContextUtil.getTenantId();
        ArgumentAssert.notNull(tenantId, "无法获取当前租户");
        ArgumentAssert.notEmpty(projectIdentification, "项目标识不能为空");

        R<ViewProjectDetailMcpResultVO> result =
                viewProjectMcpFacade.getProjectDetail(projectIdentification);
        if (result.getCode() == R.TIMEOUT_CODE) {
            throw ToolErrors.downstreamUnavailable("可视化服务");
        }
        ViewProjectDetailMcpResultVO detail = result.getData();
        if (detail == null) {
            throw BizException.wrap(StrUtil.isNotBlank(result.getMsg()) && !result.getIsSuccess()
                    ? result.getMsg()
                    : "未找到大屏项目 " + projectIdentification
                      + "，请确认项目标识是否正确，或该项目不在你的数据范围内；可先用 list_view_projects 拿标识");
        }

        log.info("[ai-mcp] getViewProject tenantId={} projectIdentification={} components={} dataSources={} canvasParsed={}",
                tenantId, projectIdentification, detail.getComponentCount(),
                Optional.ofNullable(detail.getDataSources()).map(List::size).orElse(0), detail.getCanvasParsed());

        return ViewProjectDetailResultVO.builder()
                .projectIdentification(detail.getProjectIdentification())
                .projectName(detail.getProjectName())
                .statusDesc(detail.getStatusDesc())
                .remark(detail.getRemark())
                .createdTime(detail.getCreatedTime())
                .updatedTime(detail.getUpdatedTime())
                .canvasWidth(detail.getCanvasWidth())
                .canvasHeight(detail.getCanvasHeight())
                .canvasTheme(detail.getCanvasTheme())
                .componentCount(detail.getComponentCount())
                .requestOriginUrl(detail.getRequestOriginUrl())
                .canvasParsed(detail.getCanvasParsed())
                .componentGroups(Optional.ofNullable(detail.getComponentGroups())
                        .orElseGet(Collections::emptyList).stream()
                        .map(group -> ViewProjectDetailResultVO.ComponentGroup.builder()
                                .categoryName(group.getCategoryName()).count(group.getCount()).build())
                        .toList())
                .dataSources(Optional.ofNullable(detail.getDataSources())
                        .orElseGet(Collections::emptyList).stream()
                        .map(ViewProjectTool::toDataSource)
                        .toList())
                .dataSourcesTruncated(detail.getDataSourcesTruncated())
                .build();
    }

    private static ViewProjectsResultVO.Project toProject(ViewProjectMcpResultVO source) {
        return ViewProjectsResultVO.Project.builder()
                .projectIdentification(source.getProjectIdentification())
                .projectName(source.getProjectName())
                .statusDesc(source.getStatusDesc())
                .remark(source.getRemark())
                .createdTime(source.getCreatedTime())
                .updatedTime(source.getUpdatedTime())
                .build();
    }

    private static ViewProjectDetailResultVO.DataSource toDataSource(
            ViewProjectDetailMcpResultVO.DataSource source) {
        return ViewProjectDetailResultVO.DataSource.builder()
                .componentTitle(source.getComponentTitle())
                .categoryName(source.getCategoryName())
                .dataSourceType(source.getDataSourceType())
                .requestUrlMissing(source.getRequestUrlMissing())
                .requestUrl(source.getRequestUrl())
                .requestHttpType(source.getRequestHttpType())
                .requestInterval(source.getRequestInterval())
                .requestIntervalUnit(source.getRequestIntervalUnit())
                .intervalFromGlobal(source.getIntervalFromGlobal())
                .sql(source.getSql())
                .build();
    }
}
