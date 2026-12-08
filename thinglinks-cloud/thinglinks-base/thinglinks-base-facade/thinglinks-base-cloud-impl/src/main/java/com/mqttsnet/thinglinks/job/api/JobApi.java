package com.mqttsnet.thinglinks.job.api;

import com.mqttsnet.thinglinks.job.dto.JobApiResponse;
import com.mqttsnet.thinglinks.job.dto.JobInfoDetailDTO;
import com.mqttsnet.thinglinks.job.dto.XxlJobInfoVO;
import com.mqttsnet.thinglinks.job.facade.JobFacade;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.annotation.PostExchange;

/**
 * @author mqttsnet
 * @date 2021/1/4 11:52 下午
 */
@HttpExchange("/thinglinks-job-admin/api/jobinfo")
public interface JobApi {
    /**
     * Update job details.
     *
     * @param xxlJobInfo Updated job details.
     * @return Operation result.
     */
    @PostExchange("/update")
    JobApiResponse<String> updateJob(@RequestBody XxlJobInfoVO xxlJobInfo,
                                     @RequestHeader(JobFacade.HEADER_NAME) String accessToken);

    /**
     * Remove a job.
     *
     * @param id Job ID.
     * @return Operation result.
     */
    @PostExchange("/remove")
    JobApiResponse<String> removeJob(@RequestParam("id") Integer id,
                                     @RequestHeader(JobFacade.HEADER_NAME) String accessToken);

    /**
     * Pause a job.
     *
     * @param id Job ID.
     * @return Operation result.
     */
    @PostExchange("/stop")
    JobApiResponse<String> pauseJob(@RequestParam("id") Integer id,
                                    @RequestHeader(JobFacade.HEADER_NAME) String accessToken);

    /**
     * Start a job.
     *
     * @param id Job ID.
     * @return Operation result.
     */
    @PostExchange("/start")
    JobApiResponse<String> startJob(@RequestParam("id") Integer id,
                                    @RequestHeader(JobFacade.HEADER_NAME) String accessToken);

    /**
     * Save job details.
     *
     * @param xxlJobInfo Job details.
     * @return Operation result. job id
     */
    @PostExchange("/save")
    JobApiResponse<String> saveTimingTask(@RequestBody XxlJobInfoVO xxlJobInfo,
                                          @RequestHeader(JobFacade.HEADER_NAME) String accessToken);

    /**
     * Load a job by its ID.
     *
     * @param id Job ID.
     * @return Job information.
     */
    @GetExchange("/loadById")
    JobApiResponse<JobInfoDetailDTO> loadById(@RequestParam("id") Integer id,
                                              @RequestHeader(JobFacade.HEADER_NAME) String accessToken);

}
