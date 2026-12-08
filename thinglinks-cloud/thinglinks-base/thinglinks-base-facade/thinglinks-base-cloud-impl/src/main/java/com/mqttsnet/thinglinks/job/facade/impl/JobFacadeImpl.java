package com.mqttsnet.thinglinks.job.facade.impl;

import com.mqttsnet.basic.constant.Constants;
import com.mqttsnet.thinglinks.job.api.JobApi;
import com.mqttsnet.thinglinks.job.dto.JobApiResponse;
import com.mqttsnet.thinglinks.job.dto.JobInfoDetailDTO;
import com.mqttsnet.thinglinks.job.dto.JobReturnT;
import com.mqttsnet.thinglinks.job.dto.XxlJobInfoVO;
import com.mqttsnet.thinglinks.job.facade.JobFacade;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * @author tangyh
 * @since 2024/9/21 00:15
 */
@Service
@RequiredArgsConstructor
public class JobFacadeImpl implements JobFacade {
    @Value("${" + Constants.PROJECT_PREFIX + ".http-service.job.access-token:${"
            + Constants.PROJECT_PREFIX + ".feign.job.accessToken:}}")
    private String accessToken;

    private final JobApi jobApi;

    // addTimingTask 不在这里实现：建任务 + 按需启动的两段式协议由 JobFacade 的默认方法统一承担，
    // cloud 与 boot 两套实现共用同一份编排

    @Override
    public JobReturnT<String> updateJob(XxlJobInfoVO xxlJobInfo) {
        return toJobReturn(jobApi.updateJob(xxlJobInfo, accessToken));
    }

    @Override
    public JobReturnT<String> removeJob(Integer id) {
        return toJobReturn(jobApi.removeJob(id, accessToken));
    }

    @Override
    public JobReturnT<String> pauseJob(Integer id) {
        return toJobReturn(jobApi.pauseJob(id, accessToken));
    }

    @Override
    public JobReturnT<String> startJob(Integer id) {
        return toJobReturn(jobApi.startJob(id, accessToken));
    }

    @Override
    public JobReturnT<String> saveTimingTask(XxlJobInfoVO xxlJobInfo) {
        return toJobReturn(jobApi.saveTimingTask(xxlJobInfo, accessToken));
    }

    @Override
    public JobReturnT<JobInfoDetailDTO> loadById(Integer id) {
        return toJobReturn(jobApi.loadById(id, accessToken));
    }

    private <T> JobReturnT<T> toJobReturn(JobApiResponse<T> response) {
        JobReturnT<T> result = new JobReturnT<>(response.getCode(), response.getMsg());
        result.setContent(response.getData());
        return result;
    }
}
