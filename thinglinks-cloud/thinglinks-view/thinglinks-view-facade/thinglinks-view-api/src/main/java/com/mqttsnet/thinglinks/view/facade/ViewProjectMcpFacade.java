package com.mqttsnet.thinglinks.view.facade;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.project.vo.result.ViewProjectDetailMcpResultVO;
import com.mqttsnet.thinglinks.project.vo.result.ViewProjectMcpResultVO;

import java.util.List;

/**
 * 可视化大屏项目-开放接口
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
public interface ViewProjectMcpFacade {

    /**
     * 北向API-大屏项目清单。
     *
     * @param projectName 项目名称，模糊匹配，可空
     * @param status      状态，可空：1-已发布，-1-未发布
     * @param limit       返回条数上限，可空
     * @return {@link R<List<ViewProjectMcpResultVO>>} 项目清单
     */
    R<List<ViewProjectMcpResultVO>> listProjects(String projectName, Integer status, Integer limit);

    /**
     * 北向API-大屏项目详情，含画布结构摘要（不含画布 JSON 原文）。
     *
     * @param projectIdentification 项目标识
     * @return {@link R<ViewProjectDetailMcpResultVO>} 项目详情；不存在时 data 为 null
     */
    R<ViewProjectDetailMcpResultVO> getProjectDetail(String projectIdentification);
}
