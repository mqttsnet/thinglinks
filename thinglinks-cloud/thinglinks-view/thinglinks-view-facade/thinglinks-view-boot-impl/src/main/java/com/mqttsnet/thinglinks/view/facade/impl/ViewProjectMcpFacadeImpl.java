package com.mqttsnet.thinglinks.view.facade.impl;

import com.mqttsnet.basic.exception.BaseUncheckedException;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.database.mybatis.conditions.Wraps;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.converter.ViewProjectMcpConverter;
import com.mqttsnet.thinglinks.project.entity.Project;
import com.mqttsnet.thinglinks.project.service.ProjectService;
import com.mqttsnet.thinglinks.project.vo.result.ViewProjectDetailMcpResultVO;
import com.mqttsnet.thinglinks.project.vo.result.ViewProjectMcpResultVO;
import com.mqttsnet.thinglinks.view.facade.ViewProjectMcpFacade;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 可视化大屏项目-本地实现。
 *
 * <p>与 {@code ViewProjectMcpInnerController} 逐行对应：两条部署路径的行为不能漂。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ViewProjectMcpFacadeImpl implements ViewProjectMcpFacade {

    /** 与 ViewProjectMcpInnerController 保持一致 */
    private static final int DEFAULT_LIMIT = 20;
    private static final int MAX_LIMIT = 100;

    private final ProjectService projectService;

    @Override
    public R<List<ViewProjectMcpResultVO>> listProjects(String projectName, Integer status, Integer limit) {
        try {
            int safeLimit = limit == null || limit <= 0 ? DEFAULT_LIMIT : Math.min(limit, MAX_LIMIT);
            IPage<Project> page = projectService.page(new Page<>(1, safeLimit),
                    Wraps.<Project>lbQ()
                            .like(Project::getProjectName, projectName)
                            .eq(Project::getStatus, status)
                            .orderByDesc(Project::getUpdatedTime));
            return R.success(page.getRecords().stream().map(item -> ViewProjectMcpConverter.toMcp(item, page.getTotal())).toList());
        } catch (BaseUncheckedException e) {
            log.warn("查询大屏项目清单失败，原因:{}", e.getMessage());
            return R.fail(e.getMessage());
        } catch (Exception e) {
            log.error("查询大屏项目清单失败", e);
            return R.fail("查询大屏项目清单失败: " + e.getMessage());
        }
    }

    @Override
    public R<ViewProjectDetailMcpResultVO> getProjectDetail(String projectIdentification) {
        try {
            ArgumentAssert.notEmpty(projectIdentification, "项目标识不能为空");
            // 见 ViewProjectMcpInnerController：content 标了 select=false，通用查询取不到
            Project project = projectService.getByProjectIdentification(projectIdentification);
            return R.success(project == null ? null : ViewProjectMcpConverter.toDetailMcp(project));
        } catch (BaseUncheckedException e) {
            log.warn("查询大屏项目详情失败,projectIdentification:{}，原因:{}", projectIdentification, e.getMessage());
            return R.fail(e.getMessage());
        } catch (Exception e) {
            log.error("查询大屏项目详情失败,projectIdentification:{}", projectIdentification, e);
            return R.fail("查询大屏项目详情失败: " + e.getMessage());
        }
    }
}
