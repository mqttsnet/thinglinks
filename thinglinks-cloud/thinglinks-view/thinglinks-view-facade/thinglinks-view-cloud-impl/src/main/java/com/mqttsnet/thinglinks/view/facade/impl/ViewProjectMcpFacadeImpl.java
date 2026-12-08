package com.mqttsnet.thinglinks.view.facade.impl;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.project.vo.result.ViewProjectDetailMcpResultVO;
import com.mqttsnet.thinglinks.project.vo.result.ViewProjectMcpResultVO;
import com.mqttsnet.thinglinks.view.api.ViewProjectMcpApi;
import com.mqttsnet.thinglinks.view.facade.ViewProjectMcpFacade;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 可视化大屏项目-远程实现
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@Service
public class ViewProjectMcpFacadeImpl implements ViewProjectMcpFacade {

    @Autowired
    @Lazy
    private ViewProjectMcpApi viewProjectOpenInnerApi;

    @Override
    public R<List<ViewProjectMcpResultVO>> listProjects(String projectName, Integer status, Integer limit) {
        return viewProjectOpenInnerApi.listProjects(projectName, status, limit);
    }

    @Override
    public R<ViewProjectDetailMcpResultVO> getProjectDetail(String projectIdentification) {
        return viewProjectOpenInnerApi.getProjectDetail(projectIdentification);
    }
}
