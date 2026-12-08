package com.mqttsnet.thinglinks.job.api.fallback;

import com.mqttsnet.thinglinks.job.api.JobApi;
import com.mqttsnet.thinglinks.job.dto.JobApiResponse;
import com.mqttsnet.thinglinks.job.dto.JobInfoDetailDTO;
import com.mqttsnet.thinglinks.job.dto.JobReturnT;
import com.mqttsnet.thinglinks.job.dto.XxlJobInfoVO;
import lombok.extern.slf4j.Slf4j;

/**
 * JobApi 降级实现。
 *
 * <p>实例由熔断器反射创建，不是 Spring Bean，因此不能声明任何依赖。
 *
 * <p>调度任务的增删改一旦降级，任务实际上并没有生效。这里统一返回
 * {@link JobReturnT#FAIL_CODE}，让 {@code JobApiResponse#isSuccess()} 为 false，
 * 调用方必须按失败处理，不能把降级结果当成"已排程"。
 *
 * @author mqttsnet
 */
@Slf4j
public class JobApiFallback implements JobApi {

    private static final String MESSAGE = "调度中心不可用，任务未生效";

    @Override
    public JobApiResponse<String> updateJob(XxlJobInfoVO xxlJobInfo, String accessToken) {
        return fail("updateJob");
    }

    @Override
    public JobApiResponse<String> removeJob(Integer id, String accessToken) {
        return fail("removeJob");
    }

    @Override
    public JobApiResponse<String> pauseJob(Integer id, String accessToken) {
        return fail("pauseJob");
    }

    @Override
    public JobApiResponse<String> startJob(Integer id, String accessToken) {
        return fail("startJob");
    }

    @Override
    public JobApiResponse<String> saveTimingTask(XxlJobInfoVO xxlJobInfo, String accessToken) {
        return fail("saveTimingTask");
    }

    @Override
    public JobApiResponse<JobInfoDetailDTO> loadById(Integer id, String accessToken) {
        return fail("loadById");
    }

    private static <T> JobApiResponse<T> fail(String method) {
        log.warn("[JobApi.{}] 降级：{}", method, MESSAGE);
        JobApiResponse<T> response = new JobApiResponse<>();
        response.setCode(JobReturnT.FAIL_CODE);
        response.setMsg(MESSAGE);
        return response;
    }
}
