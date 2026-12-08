package com.mqttsnet.thinglinks.job.facade;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.job.dto.JobInfoDetailDTO;
import com.mqttsnet.thinglinks.job.dto.JobReturnT;
import com.mqttsnet.thinglinks.job.dto.XxlJobInfoVO;
import com.mqttsnet.thinglinks.job.dto.XxlJobTriggerStatusEnum;

/**
 * @author zuihou
 * @since 2024年09月21日00:15:26
 */
public interface JobFacade {
    String HEADER_NAME = "XXL-JOB-ACCESS-TOKEN";

    /**
     * 建任务并按需启动，返回任务 id。
     *
     * <p>调度中心（XXL-JOB 3.x）的建任务协议是两段式，与其管理页面一致：
     * {@code /save} 建出来的任务一律是<b>停止</b>态且不计算下次触发时间，必须再调 {@code /start}
     * 才会由调度中心把触发时间算到预读周期之后。这里按 {@code xxlJobInfo.triggerStatus} 补上第二段，
     * 让调用方仍然只需要一次调用。
     *
     * <p>启动失败会把已建的任务删掉：留一个永不触发的任务在调度中心里，比直接失败更难排查。
     *
     * @param xxlJobInfo 任务
     * @return 任务id
     */
    default R<String> addTimingTask(XxlJobInfoVO xxlJobInfo) {
        JobReturnT<String> saved = saveTimingTask(xxlJobInfo);
        if (saved.getCode() != JobReturnT.SUCCESS_CODE) {
            return R.fail(saved.getCode(), saved.getMsg());
        }

        String jobId = saved.getContent();
        if (!XxlJobTriggerStatusEnum.RUNNING.getValue().equals(xxlJobInfo.getTriggerStatus())) {
            // 调用方要的就是停止态，第一段就够了
            return R.success(jobId);
        }

        int taskId;
        try {
            taskId = Integer.parseInt(jobId);
        } catch (NumberFormatException e) {
            return R.fail(JobReturnT.FAIL_CODE, "The scheduler returned a non-numeric job id: " + jobId);
        }

        JobReturnT<String> started = startJob(taskId);
        if (started.getCode() != JobReturnT.SUCCESS_CODE) {
            removeJob(taskId);
            return R.fail(started.getCode(), started.getMsg());
        }
        return R.success(jobId);
    }

    /**
     * Update job details.
     *
     * @param xxlJobInfo Updated job details.
     * @return Operation result.
     */
    JobReturnT<String> updateJob(XxlJobInfoVO xxlJobInfo);

    /**
     * Remove a job.
     *
     * @param id Job ID.
     * @return Operation result.
     */
    JobReturnT<String> removeJob(Integer id);

    /**
     * Pause a job.
     *
     * @param id Job ID.
     * @return Operation result.
     */
    JobReturnT<String> pauseJob(Integer id);

    /**
     * Start a job.
     *
     * @param id Job ID.
     * @return Operation result.
     */
    JobReturnT<String> startJob(Integer id);

    /**
     * Save job details.
     *
     * @param xxlJobInfo Job details.
     * @return Operation result. job id
     */
    JobReturnT<String> saveTimingTask(XxlJobInfoVO xxlJobInfo);


    /**
     * Load a job by its ID.
     *
     * <p>返回的是调度中心实体的形状（{@link JobInfoDetailDTO}），不是请求用的 {@link XxlJobInfoVO}，
     * 其中没有 {@code jobGroupName} / {@code scheduleTime}，不能直接回灌给 {@link #updateJob}。
     *
     * @param id Job ID.
     * @return Job information.
     */
    JobReturnT<JobInfoDetailDTO> loadById(Integer id);

}
