package com.mqttsnet.thinglinks.inner.controller;

import com.mqttsnet.basic.exception.BaseUncheckedException;
import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.base.R;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.mqttsnet.basic.database.mybatis.conditions.Wraps;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.datascope.DataScopeHelper;
import com.mqttsnet.thinglinks.converter.ViewProjectMcpConverter;
import com.mqttsnet.thinglinks.project.entity.Project;
import com.mqttsnet.thinglinks.project.service.ProjectService;
import com.mqttsnet.thinglinks.project.vo.result.ViewProjectDetailMcpResultVO;
import com.mqttsnet.thinglinks.project.vo.result.ViewProjectMcpResultVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 可视化大屏项目内部接口（inner）
 * HTTP Interface 服务间 RPC(Nacos 直连、不过网关)：无需 Token；网关拒绝外部访问。
 *
 * <p><b>只读。</b>大屏的增删改由控制台负责，这里不开放——本服务是只读诊断入口。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@Slf4j
@RestController
@RequestMapping("/inner/mcp/view")
@RequiredArgsConstructor
@Tag(name = "inner-可视化大屏项目")
public class ViewProjectMcpInnerController {

    /** 清单条数的缺省值与硬上限 */
    private static final int DEFAULT_LIMIT = 20;
    private static final int MAX_LIMIT = 100;

    private final ProjectService projectService;

    /**
     * 北向API-大屏项目清单。
     *
     * <p>走分页而不是全量 list：大屏项目数量本身不大，但 {@code content} 字段单条就有十万字符，
     * 一次全捞是实打实的大查询。清单出参由 Converter 裁掉 content。
     *
     * @param projectName 项目名称，模糊匹配（选填）
     * @param status      状态（选填）：1-已发布，-1-未发布
     * @param limit       返回条数上限（选填）
     * @return 大屏项目清单
     */
    @Operation(summary = "北向API大屏项目清单", description = "北向API-按名称/状态筛选可视化大屏项目，带条数上限")
    @GetMapping("/listProjects")
    public R<List<ViewProjectMcpResultVO>> listProjects(
            @Parameter(description = "项目名称，模糊匹配（选填）") @RequestParam(value = "projectName", required = false) String projectName,
            @Parameter(description = "状态（选填）：1-已发布，-1-未发布") @RequestParam(value = "status", required = false) Integer status,
            @Parameter(description = "返回条数上限（选填）") @RequestParam(value = "limit", required = false) Integer limit) {
        try {
            log.info("listProjects projectName:{}, status:{}, limit:{}", projectName, status, limit);
            int safeLimit = limit == null || limit <= 0 ? DEFAULT_LIMIT : Math.min(limit, MAX_LIMIT);
            // 开启数据权限，与 ProjectController 一致：MCP 请求的 path 恒为 /ai/mcp，
            // 拦截器按页面路径查不到配置，必须显式声明表名
            DataScopeHelper.startDataScope("view_project");

            // 分页本就会打一次 count，直接用它的 total——比「多取一条判断截断」更准：
            // 调用方拿到的是「共 47 个，返回前 20 个」而不是「20 个，也许还有更多」
            IPage<Project> page = projectService.page(new Page<>(1, safeLimit),
                    Wraps.<Project>lbQ()
                            .like(Project::getProjectName, projectName)
                            .eq(Project::getStatus, status)
                            .orderByDesc(Project::getUpdatedTime));

            List<ViewProjectMcpResultVO> projects = page.getRecords().stream()
                    .map(item -> ViewProjectMcpConverter.toMcp(item, page.getTotal()))
                    .toList();
            return R.success(projects);
        } catch (BaseUncheckedException e) {
            log.warn("查询大屏项目清单失败，原因:{}", e.getMessage());
            return R.fail(e.getMessage());
        } catch (Exception e) {
            log.error("查询大屏项目清单失败", e);
            return R.fail("查询大屏项目清单失败: " + e.getMessage());
        }
    }

    /**
     * 北向API-大屏项目详情，含画布结构摘要。
     *
     * <p>画布 JSON 原文不出参，由 Converter 解析成组件构成与数据源清单。
     *
     * @param projectIdentification 项目标识
     * @return 项目详情
     */
    @Operation(summary = "北向API大屏项目详情", description = "北向API-项目元信息 + 画布结构摘要，不返回画布 JSON 原文")
    @GetMapping("/getProjectDetail")
    public R<ViewProjectDetailMcpResultVO> getProjectDetail(
            @Parameter(description = "项目标识", required = true) @RequestParam("projectIdentification") String projectIdentification) {
        try {
            log.info("getProjectDetail projectIdentification:{}", projectIdentification);
            ArgumentAssert.notEmpty(projectIdentification, "项目标识不能为空");
            DataScopeHelper.startDataScope("view_project");

            // 必须走 getByProjectIdentification 而不是通用 page()：Project.content 上标了
            // @TableField(select = false)，通用查询根本不会把它查出来，
            // 表现是画布解析恒为 false——不报错，只是看起来「这个大屏是空的」
            Project project = projectService.getByProjectIdentification(projectIdentification);
            if (project == null) {
                return R.success(null);
            }
            return R.success(ViewProjectMcpConverter.toDetailMcp(project));
        } catch (BaseUncheckedException e) {
            log.warn("查询大屏项目详情失败,projectIdentification:{}，原因:{}", projectIdentification, e.getMessage());
            return R.fail(e.getMessage());
        } catch (Exception e) {
            log.error("查询大屏项目详情失败,projectIdentification:{}", projectIdentification, e);
            return R.fail("查询大屏项目详情失败: " + e.getMessage());
        }
    }
}
