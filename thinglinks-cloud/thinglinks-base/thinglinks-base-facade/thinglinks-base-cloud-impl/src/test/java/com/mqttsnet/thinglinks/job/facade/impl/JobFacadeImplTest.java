package com.mqttsnet.thinglinks.job.facade.impl;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.job.api.JobApi;
import com.mqttsnet.thinglinks.job.dto.JobApiResponse;
import com.mqttsnet.thinglinks.job.dto.JobInfoDetailDTO;
import com.mqttsnet.thinglinks.job.dto.JobReturnT;
import com.mqttsnet.thinglinks.job.dto.XxlJobInfoVO;
import com.mqttsnet.thinglinks.job.dto.XxlJobTriggerStatusEnum;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class JobFacadeImplTest {

    private JobApi jobApi;
    private JobFacadeImpl facade;

    @BeforeEach
    void setUp() {
        this.jobApi = mock(JobApi.class);
        this.facade = new JobFacadeImpl(this.jobApi);
        ReflectionTestUtils.setField(this.facade, "accessToken", "test-token");
    }

    @Test
    void addReturnsActualJobIdFromXxlJobDataField() {
        XxlJobInfoVO request = new XxlJobInfoVO();
        when(this.jobApi.saveTimingTask(request, "test-token"))
                .thenReturn(response(200, null, "42"));

        R<String> result = this.facade.addTimingTask(request);

        assertThat(result.getIsSuccess()).isTrue();
        assertThat(result.getData()).isEqualTo("42");
        // 未要求运行，不该多调一次 /start
        verify(this.jobApi, never()).startJob(anyInt(), anyString());
    }

    @Test
    void addStartsTheJobWhenCallerWantsItRunning() {
        // 调度中心 /save 建出来的任务是停止态，运行态必须由 /start 补上
        XxlJobInfoVO request = new XxlJobInfoVO();
        request.setTriggerStatus(XxlJobTriggerStatusEnum.RUNNING.getValue());
        when(this.jobApi.saveTimingTask(request, "test-token")).thenReturn(response(200, null, "42"));
        when(this.jobApi.startJob(42, "test-token")).thenReturn(response(200, null, null));

        R<String> result = this.facade.addTimingTask(request);

        assertThat(result.getIsSuccess()).isTrue();
        assertThat(result.getData()).isEqualTo("42");
        verify(this.jobApi).startJob(42, "test-token");
    }

    @Test
    void addRollsBackTheJobWhenStartFails() {
        // 建了但没启动起来的任务永远不会触发，留在调度中心里只会更难排查
        XxlJobInfoVO request = new XxlJobInfoVO();
        request.setTriggerStatus(XxlJobTriggerStatusEnum.RUNNING.getValue());
        when(this.jobApi.saveTimingTask(request, "test-token")).thenReturn(response(200, null, "42"));
        when(this.jobApi.startJob(42, "test-token")).thenReturn(response(500, "schedule type invalid", null));
        when(this.jobApi.removeJob(42, "test-token")).thenReturn(response(200, null, null));

        R<String> result = this.facade.addTimingTask(request);

        assertThat(result.getIsSuccess()).isFalse();
        assertThat(result.getMsg()).isEqualTo("schedule type invalid");
        verify(this.jobApi).removeJob(42, "test-token");
    }

    @Test
    void addDoesNotStartWhenSaveFails() {
        XxlJobInfoVO request = new XxlJobInfoVO();
        request.setTriggerStatus(XxlJobTriggerStatusEnum.RUNNING.getValue());
        when(this.jobApi.saveTimingTask(request, "test-token"))
                .thenReturn(response(500, "jobGroup not found by name: x", null));

        R<String> result = this.facade.addTimingTask(request);

        assertThat(result.getIsSuccess()).isFalse();
        assertThat(result.getMsg()).isEqualTo("jobGroup not found by name: x");
        verify(this.jobApi, never()).startJob(anyInt(), anyString());
        verify(this.jobApi, never()).removeJob(anyInt(), anyString());
    }

    @Test
    void legacyFacadeMapsDataFieldToContentWithoutLosingErrors() {
        JobInfoDetailDTO jobInfo = new JobInfoDetailDTO();
        jobInfo.setId(42);
        when(this.jobApi.loadById(42, "test-token"))
                .thenReturn(response(200, null, jobInfo));
        when(this.jobApi.removeJob(99, "test-token"))
                .thenReturn(response(500, "job not found", null));

        JobReturnT<JobInfoDetailDTO> loaded = this.facade.loadById(42);
        JobReturnT<String> failed = this.facade.removeJob(99);

        assertThat(loaded.getContent()).isSameAs(jobInfo);
        assertThat(failed.getCode()).isEqualTo(500);
        assertThat(failed.getMsg()).isEqualTo("job not found");
        assertThat(failed.getContent()).isNull();
    }

    @Test
    void resolvesAccessTokenFromLegacyNacosPropertyDuringRollingUpgrade() {
        new ApplicationContextRunner()
                .withPropertyValues("thinglinks.feign.job.accessToken=legacy-token")
                .withBean(JobApi.class, () -> mock(JobApi.class))
                .withBean(JobFacadeImpl.class)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(ReflectionTestUtils.getField(context.getBean(JobFacadeImpl.class), "accessToken"))
                            .isEqualTo("legacy-token");
                });
    }

    @Test
    void prefersHttpServiceAccessTokenWhenBothPropertiesExist() {
        new ApplicationContextRunner()
                .withPropertyValues(
                        "thinglinks.http-service.job.access-token=current-token",
                        "thinglinks.feign.job.accessToken=legacy-token")
                .withBean(JobApi.class, () -> mock(JobApi.class))
                .withBean(JobFacadeImpl.class)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(ReflectionTestUtils.getField(context.getBean(JobFacadeImpl.class), "accessToken"))
                            .isEqualTo("current-token");
                });
    }

    private static <T> JobApiResponse<T> response(int code, String message, T data) {
        JobApiResponse<T> response = new JobApiResponse<>();
        response.setCode(code);
        response.setMsg(message);
        response.setData(data);
        return response;
    }
}
