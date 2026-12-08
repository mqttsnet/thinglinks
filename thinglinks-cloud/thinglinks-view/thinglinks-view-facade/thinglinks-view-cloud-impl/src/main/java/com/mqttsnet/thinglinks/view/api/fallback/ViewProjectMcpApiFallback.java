package com.mqttsnet.thinglinks.view.api.fallback;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.project.vo.result.ViewProjectDetailMcpResultVO;
import com.mqttsnet.thinglinks.project.vo.result.ViewProjectMcpResultVO;
import com.mqttsnet.thinglinks.view.api.ViewProjectMcpApi;

import java.util.List;

/**
 * 可视化大屏项目开放API熔断
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
public class ViewProjectMcpApiFallback implements ViewProjectMcpApi {

    @Override
    public R<List<ViewProjectMcpResultVO>> listProjects(String projectName, Integer status, Integer limit) {
        return R.timeout();
    }

    @Override
    public R<ViewProjectDetailMcpResultVO> getProjectDetail(String projectIdentification) {
        return R.timeout();
    }
}
