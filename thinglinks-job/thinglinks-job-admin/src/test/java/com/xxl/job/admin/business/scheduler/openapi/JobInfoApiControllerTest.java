package com.xxl.job.admin.business.scheduler.openapi;

import com.xxl.job.admin.business.mapper.XxlJobGroupMapper;
import com.xxl.job.admin.business.mapper.XxlJobInfoMapper;
import com.xxl.job.admin.business.model.XxlJobGroup;
import com.xxl.job.admin.business.model.XxlJobInfo;
import com.xxl.job.admin.business.scheduler.config.XxlJobAdminBootstrap;
import com.xxl.job.admin.business.service.XxlJobService;
import com.xxl.job.admin.framework.util.JobGroupPermissionUtil;
import com.xxl.job.core.constant.Const;
import com.xxl.job.core.openapi.AdminBiz;
import org.springframework.mock.web.MockHttpServletRequest;
import com.xxl.sso.core.model.LoginInfo;
import com.xxl.tool.response.Response;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class JobInfoApiControllerTest {

    private XxlJobService xxlJobService;
    private XxlJobInfoMapper xxlJobInfoMapper;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        this.xxlJobService = mock(XxlJobService.class);
        XxlJobGroupMapper xxlJobGroupMapper = mock(XxlJobGroupMapper.class);
        this.xxlJobInfoMapper = mock(XxlJobInfoMapper.class);

        XxlJobGroup group = new XxlJobGroup();
        group.setId(7);
        group.setAppname("thinglinks-base-server");
        when(xxlJobGroupMapper.findAll()).thenReturn(List.of(group));

        JobInfoApiController controller = new JobInfoApiController();
        ReflectionTestUtils.setField(controller, "xxlJobService", this.xxlJobService);
        ReflectionTestUtils.setField(controller, "xxlJobGroupMapper", xxlJobGroupMapper);
        ReflectionTestUtils.setField(controller, "xxlJobInfoMapper", this.xxlJobInfoMapper);

        XxlJobAdminBootstrap bootstrap = new XxlJobAdminBootstrap();
        ReflectionTestUtils.setField(bootstrap, "accessToken", "test-token");
        ReflectionTestUtils.setField(XxlJobAdminBootstrap.class, "adminConfig", bootstrap);
        this.mockMvc = MockMvcBuilders.standaloneSetup(controller).build();
    }

    @Test
    void updateKeepsJobIdAndConvertsOneTimeScheduleToCron() throws Exception {
        when(this.xxlJobService.update(any(), any())).thenReturn(Response.ofSuccess("42"));

        this.mockMvc.perform(post("/api/jobinfo/update")
                        .header(Const.XXL_JOB_ACCESS_TOKEN, "test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "id": 42,
                                  "jobGroupName": "thinglinks-base-server",
                                  "jobDesc": "delayed message",
                                  "scheduleType": "CRON",
                                  "scheduleTime": "2026-08-12 03:04:05"
                                }
                                """))
                .andExpect(status().isOk());

        ArgumentCaptor<XxlJobInfo> jobCaptor = ArgumentCaptor.forClass(XxlJobInfo.class);
        verify(this.xxlJobService).update(jobCaptor.capture(), any());
        assertThat(jobCaptor.getValue().getId()).isEqualTo(42);
        assertThat(jobCaptor.getValue().getScheduleConf()).isEqualTo("05 04 03 12 08 ? 2026");
    }

    @Test
    void mutatingEndpointOnlyAcceptsPostAndBindsIdAsRequestParameter() throws Exception {
        when(this.xxlJobService.remove(eq(42), any())).thenReturn(Response.ofSuccess());

        this.mockMvc.perform(get("/api/jobinfo/remove")
                        .header(Const.XXL_JOB_ACCESS_TOKEN, "test-token")
                        .param("id", "42"))
                .andExpect(status().isMethodNotAllowed());

        this.mockMvc.perform(post("/api/jobinfo/remove")
                        .header(Const.XXL_JOB_ACCESS_TOKEN, "test-token")
                        .param("id", "42"))
                .andExpect(status().isOk());
        verify(this.xxlJobService).remove(eq(42), any());
    }

    @Test
    void loadEndpointOnlyAcceptsGetAndBindsIdAsRequestParameter() throws Exception {
        XxlJobInfo jobInfo = new XxlJobInfo();
        jobInfo.setId(42);
        when(this.xxlJobInfoMapper.loadById(42)).thenReturn(jobInfo);

        this.mockMvc.perform(post("/api/jobinfo/loadById")
                        .header(Const.XXL_JOB_ACCESS_TOKEN, "test-token")
                        .param("id", "42"))
                .andExpect(status().isMethodNotAllowed());

        this.mockMvc.perform(get("/api/jobinfo/loadById")
                        .header(Const.XXL_JOB_ACCESS_TOKEN, "test-token")
                        .param("id", "42"))
                .andExpect(status().isOk());
        verify(this.xxlJobInfoMapper).loadById(42);
    }

    @Test
    void saveKeepsDirectCronAndMapsGlueUpdateTime() throws Exception {
        when(this.xxlJobService.add(any(), any())).thenReturn(Response.ofSuccess("42"));

        this.mockMvc.perform(post("/api/jobinfo/save")
                        .header(Const.XXL_JOB_ACCESS_TOKEN, "test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "jobGroupName": "thinglinks-base-server",
                                  "jobDesc": "cron job",
                                  "scheduleType": "CRON",
                                  "scheduleConf": "0 0 1 * * ?",
                                  "glueUpdatetime": 0
                                }
                                """))
                .andExpect(status().isOk());

        ArgumentCaptor<XxlJobInfo> jobCaptor = ArgumentCaptor.forClass(XxlJobInfo.class);
        verify(this.xxlJobService).add(jobCaptor.capture(), any());
        assertThat(jobCaptor.getValue().getScheduleConf()).isEqualTo("0 0 1 * * ?");
        assertThat(jobCaptor.getValue().getGlueUpdatetime()).hasTime(0);
    }

    @Test
    void machineIdentityPassesJobGroupPermissionCheck() throws Exception {
        // 官方 remove/stop/start 内部会用这个 LoginInfo 做 jobGroup 权限校验，
        // 机器身份不带 ADMIN 角色时会恒被拒，导致 cloud 删除任务静默失败、留下孤儿任务
        when(this.xxlJobService.remove(eq(42), any())).thenReturn(Response.ofSuccess());

        this.mockMvc.perform(post("/api/jobinfo/remove")
                        .header(Const.XXL_JOB_ACCESS_TOKEN, "test-token")
                        .param("id", "42"))
                .andExpect(status().isOk());

        ArgumentCaptor<LoginInfo> loginCaptor = ArgumentCaptor.forClass(LoginInfo.class);
        verify(this.xxlJobService).remove(eq(42), loginCaptor.capture());
        assertThat(JobGroupPermissionUtil.hasJobGroupPermission(loginCaptor.getValue(), 7))
                .as("机器身份必须能通过 jobGroup 权限校验，否则 remove/stop/start 全部返回 permission_limit")
                .isTrue();
    }

    @Test
    void saveNeverPutsJobIntoRunningState() throws Exception {
        // 运行状态只能由 /start 设置：add() 不计算 triggerNextTime，
        // 在这里置 triggerStatus=1 会落库成 status=1 且 next_time=0
        when(this.xxlJobService.add(any(), any())).thenReturn(Response.ofSuccess("42"));

        this.mockMvc.perform(post("/api/jobinfo/save")
                        .header(Const.XXL_JOB_ACCESS_TOKEN, "test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "jobGroupName": "thinglinks-base-server",
                                  "jobDesc": "cron job",
                                  "scheduleType": "CRON",
                                  "scheduleConf": "0 0 1 * * ?",
                                  "triggerStatus": 1
                                }
                                """))
                .andExpect(status().isOk());

        ArgumentCaptor<XxlJobInfo> jobCaptor = ArgumentCaptor.forClass(XxlJobInfo.class);
        verify(this.xxlJobService).add(jobCaptor.capture(), any());
        assertThat(jobCaptor.getValue().getTriggerStatus())
                .as("请求体里的 triggerStatus 必须被忽略，任务建出来应为停止态")
                .isEqualTo(0);
        assertThat(jobCaptor.getValue().getTriggerNextTime()).isEqualTo(0);
    }

    @Test
    void blankConfiguredTokenRejectsJobChangesAndExecutorRegistration() throws Exception {
        ReflectionTestUtils.setField(XxlJobAdminBootstrap.getInstance(), "accessToken", " ");
        this.mockMvc.perform(post("/api/jobinfo/remove").param("id", "42"))
                .andExpect(status().isOk());
        verify(this.xxlJobService, never()).remove(anyInt(), any());

        AdminBiz admin = mock(AdminBiz.class);
        OpenApiController rpc = new OpenApiController();
        ReflectionTestUtils.setField(rpc, "adminBiz", admin);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/registry");
        rpc.api(request, "registry", null, "{}");
        verify(admin, never()).registry(any());

        ReflectionTestUtils.setField(XxlJobAdminBootstrap.getInstance(), "accessToken", "test-token");
        rpc.api(request, "registry", "test-token", "{}");
        verify(admin).registry(any());
    }

    @Test
    void rejectsMissingOrWrongAccessTokenBeforeCallingService() throws Exception {
        this.mockMvc.perform(post("/api/jobinfo/remove").param("id", "42"))
                .andExpect(status().isOk());
        this.mockMvc.perform(post("/api/jobinfo/remove")
                        .header(Const.XXL_JOB_ACCESS_TOKEN, "wrong-token")
                        .param("id", "42"))
                .andExpect(status().isOk());

        verify(this.xxlJobService, never()).remove(anyInt(), any());
    }
}
