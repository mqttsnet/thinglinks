package com.mqttsnet.thinglinks.view.api;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.project.vo.result.ViewProjectDetailMcpResultVO;
import com.mqttsnet.thinglinks.project.vo.result.ViewProjectMcpResultVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;

import java.util.List;

/**
 * 可视化大屏项目-开放接口
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@HttpExchange("/inner/mcp/view")
public interface ViewProjectMcpApi {

    @Operation(summary = "北向API大屏项目清单", description = "按名称/状态筛选可视化大屏项目，带条数上限")
    @GetExchange(url = "/listProjects")
    R<List<ViewProjectMcpResultVO>> listProjects(
            @Parameter(description = "项目名称，模糊匹配（选填）") @RequestParam(value = "projectName", required = false) String projectName,
            @Parameter(description = "状态（选填）") @RequestParam(value = "status", required = false) Integer status,
            @Parameter(description = "返回条数上限（选填）") @RequestParam(value = "limit", required = false) Integer limit);

    @Operation(summary = "北向API大屏项目详情", description = "项目元信息 + 画布结构摘要，不返回画布 JSON 原文")
    @GetExchange(url = "/getProjectDetail")
    R<ViewProjectDetailMcpResultVO> getProjectDetail(
            @Parameter(description = "项目标识", required = true) @RequestParam("projectIdentification") String projectIdentification);
}
