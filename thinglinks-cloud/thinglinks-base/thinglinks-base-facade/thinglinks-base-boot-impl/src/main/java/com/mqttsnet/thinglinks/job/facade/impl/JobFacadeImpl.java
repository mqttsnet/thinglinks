package com.mqttsnet.thinglinks.job.facade.impl;

import cn.hutool.http.HttpRequest;
import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.TypeReference;
import com.mqttsnet.basic.constant.Constants;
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
 * @since 2024/9/21 00:09
 */
@Service
@RequiredArgsConstructor
public class JobFacadeImpl implements JobFacade {
    private static final int TIMEOUT_MILLIS = 20_000;

    @Value("${" + Constants.PROJECT_PREFIX + ".http-service.job.base-url:${"
            + Constants.PROJECT_PREFIX + ".feign.job.job-server:http://127.0.0.1:18767}}")
    private String jobServerUrl;
    @Value("${" + Constants.PROJECT_PREFIX + ".http-service.job.access-token:${"
            + Constants.PROJECT_PREFIX + ".feign.job.accessToken:}}")
    private String accessToken;

    // addTimingTask 不在这里实现：建任务 + 按需启动的两段式协议由 JobFacade 的默认方法统一承担，
    // cloud 与 boot 两套实现共用同一份编排

    @Override
    public JobReturnT<String> updateJob(XxlJobInfoVO xxlJobInfo) {
        return toJobReturn(postJson("/thinglinks-job-admin/api/jobinfo/update", xxlJobInfo,
                new TypeReference<JobApiResponse<String>>() {
                }));
    }

    @Override
    public JobReturnT<String> removeJob(Integer id) {
        return toJobReturn(postId("/thinglinks-job-admin/api/jobinfo/remove", id));
    }

    @Override
    public JobReturnT<String> pauseJob(Integer id) {
        return toJobReturn(postId("/thinglinks-job-admin/api/jobinfo/stop", id));
    }

    @Override
    public JobReturnT<String> startJob(Integer id) {
        return toJobReturn(postId("/thinglinks-job-admin/api/jobinfo/start", id));
    }

    @Override
    public JobReturnT<String> saveTimingTask(XxlJobInfoVO xxlJobInfo) {
        return toJobReturn(postJson("/thinglinks-job-admin/api/jobinfo/save", xxlJobInfo,
                new TypeReference<JobApiResponse<String>>() {
                }));
    }

    @Override
    public JobReturnT<JobInfoDetailDTO> loadById(Integer id) {
        String responseBody = authorized(HttpRequest.get(endpoint("/thinglinks-job-admin/api/jobinfo/loadById")
                + "?id=" + id)).execute().body();
        JobApiResponse<JobInfoDetailDTO> response = JSON.parseObject(responseBody,
                new TypeReference<JobApiResponse<JobInfoDetailDTO>>() {
                });
        return toJobReturn(response);
    }

    private JobApiResponse<String> postId(String path, Integer id) {
        String responseBody = authorized(HttpRequest.post(endpoint(path)))
                .form("id", String.valueOf(id))
                .execute().body();
        return JSON.parseObject(responseBody, new TypeReference<JobApiResponse<String>>() {
        });
    }

    private <T> JobApiResponse<T> postJson(String path, Object body,
                                           TypeReference<JobApiResponse<T>> responseType) {
        String responseBody = authorized(HttpRequest.post(endpoint(path)))
                .body(JSON.toJSONString(body))
                .execute().body();
        return JSON.parseObject(responseBody, responseType);
    }

    private HttpRequest authorized(HttpRequest request) {
        return request.header(JobFacade.HEADER_NAME, accessToken).timeout(TIMEOUT_MILLIS);
    }

    private String endpoint(String path) {
        return jobServerUrl.endsWith("/")
                ? jobServerUrl.substring(0, jobServerUrl.length() - 1) + path
                : jobServerUrl + path;
    }

    private <T> JobReturnT<T> toJobReturn(JobApiResponse<T> response) {
        JobReturnT<T> result = new JobReturnT<>(response.getCode(), response.getMsg());
        result.setContent(response.getData());
        return result;
    }
}
