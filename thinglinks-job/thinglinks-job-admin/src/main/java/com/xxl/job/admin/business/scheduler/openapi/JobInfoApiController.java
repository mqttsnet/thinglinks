package com.xxl.job.admin.business.scheduler.openapi;

import com.xxl.job.admin.business.mapper.XxlJobGroupMapper;
import com.xxl.job.admin.business.mapper.XxlJobInfoMapper;
import com.xxl.job.admin.business.model.XxlJobGroup;
import com.xxl.job.admin.business.model.XxlJobInfo;
import com.xxl.job.admin.business.scheduler.config.XxlJobAdminBootstrap;
import com.xxl.job.admin.business.scheduler.openapi.model.XxlJobInfoVO;
import com.xxl.job.admin.business.service.XxlJobService;
import com.xxl.job.admin.framework.constant.Consts;
import com.xxl.job.core.constant.Const;
import com.xxl.sso.core.annotation.XxlSso;
import com.xxl.sso.core.model.LoginInfo;
import com.xxl.tool.core.StringTool;
import com.xxl.tool.response.Response;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Date;
import java.util.List;

/**
 * 供 ThingLinks 各服务以机器身份维护调度任务的接口（非 xxl-job 官方能力）。
 *
 * <p>官方 {@link OpenApiController} 只处理执行器侧的 callback / registry，不提供任务的增删改；
 * 而 cloud 侧（base 模块的 JobFacade）需要在业务流程中创建与修改定时任务，故保留此兼容层。
 *
 * <p>鉴权与官方 {@link OpenApiController} 完全一致：校验请求头
 * {@link Const#XXL_JOB_ACCESS_TOKEN} 是否等于调度中心配置的 accessToken，并以
 * {@code @XxlSso(login = false)} 跳过 xxl-sso 的登录态检查。
 *
 * <p>本类不修改官方任何类：入参 VO 到实体的转换、执行器名到 jobGroup 的解析都在此完成，
 * 落库仍走官方 {@link XxlJobService}，因此调度中心的操作日志能追溯到下方的机器身份。
 *
 * <p><b>调用协议与官方页面一致，创建任务是两段式：</b>
 * <ol>
 * <li>{@code POST /save} 建任务，返回新任务 id。此时任务处于<b>停止</b>状态，不会被调度。</li>
 * <li>需要运行时再 {@code POST /start?id=}，由官方 start() 把下次触发时间算到
 * now + PRE_READ_MS 之后，避开调度线程的预读周期。</li>
 * </ol>
 * 不要试图在 /save 里直接把任务置为运行态，原因见 {@link #convert}。
 *
 * @author mqttsnet
 */
@Controller
@RequestMapping("/api/jobinfo")
public class JobInfoApiController {

    /**
     * 机器调用方的身份标识：官方 XxlJobService 需要 LoginInfo 记录操作者，
     * 此处以固定标识区分于真实登录用户，便于在调度中心审计中辨认来源。
     */
    private static final String MACHINE_USER_ID = "0";
    private static final String MACHINE_USER_NAME = "openapi";
    private static final DateTimeFormatter SCHEDULE_TIME_FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter CRON_FORMATTER =
            DateTimeFormatter.ofPattern("ss mm HH dd MM '?' yyyy");

    @Resource
    private XxlJobService xxlJobService;

    @Resource
    private XxlJobGroupMapper xxlJobGroupMapper;

    @Resource
    private XxlJobInfoMapper xxlJobInfoMapper;

    @PostMapping("/save")
    @ResponseBody
    @XxlSso(login = false)
    public Response<String> save(@RequestHeader(value = Const.XXL_JOB_ACCESS_TOKEN, required = false) String accessToken,
                                @RequestBody XxlJobInfoVO xxlJobInfoVO) {
        Response<String> denied = validAccessToken(accessToken);
        if (denied != null) {
            return denied;
        }
        XxlJobInfo jobInfo;
        try {
            jobInfo = convert(xxlJobInfoVO);
        } catch (IllegalArgumentException e) {
            return Response.ofFail(e.getMessage());
        }
        return xxlJobService.add(jobInfo, machineLoginInfo());
    }

    @PostMapping("/update")
    @ResponseBody
    @XxlSso(login = false)
    public Response<String> update(@RequestHeader(value = Const.XXL_JOB_ACCESS_TOKEN, required = false) String accessToken,
                                  @RequestBody XxlJobInfoVO xxlJobInfoVO) {
        Response<String> denied = validAccessToken(accessToken);
        if (denied != null) {
            return denied;
        }
        XxlJobInfo jobInfo;
        try {
            jobInfo = convert(xxlJobInfoVO);
        } catch (IllegalArgumentException e) {
            return Response.ofFail(e.getMessage());
        }
        return xxlJobService.update(jobInfo, machineLoginInfo());
    }

    @PostMapping("/remove")
    @ResponseBody
    @XxlSso(login = false)
    public Response<String> remove(@RequestHeader(value = Const.XXL_JOB_ACCESS_TOKEN, required = false) String accessToken,
                                   @RequestParam("id") int id) {
        Response<String> denied = validAccessToken(accessToken);
        if (denied != null) {
            return denied;
        }
        return xxlJobService.remove(id, machineLoginInfo());
    }

    @PostMapping("/stop")
    @ResponseBody
    @XxlSso(login = false)
    public Response<String> stop(@RequestHeader(value = Const.XXL_JOB_ACCESS_TOKEN, required = false) String accessToken,
                                 @RequestParam("id") int id) {
        Response<String> denied = validAccessToken(accessToken);
        if (denied != null) {
            return denied;
        }
        return xxlJobService.stop(id, machineLoginInfo());
    }

    @PostMapping("/start")
    @ResponseBody
    @XxlSso(login = false)
    public Response<String> start(@RequestHeader(value = Const.XXL_JOB_ACCESS_TOKEN, required = false) String accessToken,
                                  @RequestParam("id") int id) {
        Response<String> denied = validAccessToken(accessToken);
        if (denied != null) {
            return denied;
        }
        return xxlJobService.start(id, machineLoginInfo());
    }

    @GetMapping("/loadById")
    @ResponseBody
    @XxlSso(login = false)
    public Response<XxlJobInfo> loadById(@RequestHeader(value = Const.XXL_JOB_ACCESS_TOKEN, required = false) String accessToken,
                                         @RequestParam("id") int id) {
        if (isAccessTokenInvalid(accessToken)) {
            return Response.ofFail("The access token is wrong.");
        }
        XxlJobInfo jobInfo = xxlJobInfoMapper.loadById(id);
        return jobInfo != null ? Response.ofSuccess(jobInfo) : Response.ofFail("job not found: " + id);
    }

    /**
     * 校验访问令牌，未通过时返回失败响应，通过则返回 {@code null}。
     */
    private Response<String> validAccessToken(String accessToken) {
        return isAccessTokenInvalid(accessToken) ? Response.ofFail("The access token is wrong.") : null;
    }

    private boolean isAccessTokenInvalid(String accessToken) {
        String configured = XxlJobAdminBootstrap.getInstance().getAccessToken();
        return StringTool.isBlank(configured) || !configured.equals(accessToken);
    }

    private LoginInfo machineLoginInfo() {
        LoginInfo loginInfo = new LoginInfo();
        loginInfo.setUserId(MACHINE_USER_ID);
        loginInfo.setUserName(MACHINE_USER_NAME);
        // 官方 remove/stop/start 都会走 JobGroupPermissionUtil.hasJobGroupPermission：
        // 先查 roleList 是否含 ADMIN，再退到 extraInfo["jobGroups"]。机器身份两者皆空会被判无权限，
        // 这三个接口就会恒返回 system_permission_limit，因此必须显式带上 ADMIN 角色。
        loginInfo.setRoleList(List.of(Consts.ADMIN_ROLE));
        return loginInfo;
    }

    /**
     * 入参 VO 转官方实体：VO 以执行器名（jobGroupName）指定执行器，此处解析为 jobGroup 主键。
     */
    private XxlJobInfo convert(XxlJobInfoVO vo) {
        XxlJobInfo jobInfo = new XxlJobInfo();
        if (vo.getId() != null) {
            jobInfo.setId(vo.getId());
        }
        jobInfo.setJobGroup(resolveJobGroup(vo.getJobGroupName()));
        jobInfo.setJobDesc(vo.getJobDesc());
        jobInfo.setAuthor(vo.getAuthor());
        jobInfo.setAlarmEmail(vo.getAlarmEmail());
        jobInfo.setScheduleType(vo.getScheduleType());
        jobInfo.setScheduleConf(vo.getScheduleConf());
        if (StringTool.isNotBlank(vo.getScheduleTime())) {
            jobInfo.setScheduleConf(toCron(vo.getScheduleTime()));
        }
        jobInfo.setMisfireStrategy(vo.getMisfireStrategy());
        jobInfo.setExecutorRouteStrategy(vo.getExecutorRouteStrategy());
        jobInfo.setExecutorHandler(vo.getExecutorHandler());
        jobInfo.setExecutorParam(vo.getExecutorParam());
        jobInfo.setExecutorBlockStrategy(vo.getExecutorBlockStrategy());
        if (vo.getExecutorTimeout() != null) {
            jobInfo.setExecutorTimeout(vo.getExecutorTimeout());
        }
        if (vo.getExecutorFailRetryCount() != null) {
            jobInfo.setExecutorFailRetryCount(vo.getExecutorFailRetryCount());
        }
        jobInfo.setGlueType(vo.getGlueType());
        jobInfo.setGlueSource(vo.getGlueSource());
        jobInfo.setGlueRemark(vo.getGlueRemark());
        jobInfo.setGlueUpdatetime(vo.getGlueUpdatetime() != null ? vo.getGlueUpdatetime() : new Date());
        jobInfo.setChildJobId(vo.getChildJobId());
        // 刻意不映射 triggerStatus：官方 add() 建出来的任务一律是停止的，且不计算 triggerNextTime，
        // 要运行必须再调 /start —— start() 才会把下次触发时间算到 now+PRE_READ_MS 之后。
        // 若在此直接写 triggerStatus=1，落库会是 status=1 且 next_time=0，调度线程只能走 misfire 分支补救；
        // 调用方一旦用 FIRE_ONCE_NOW 策略，任务落库瞬间就会被误触发一次。
        return jobInfo;
    }

    private String toCron(String scheduleTime) {
        try {
            return LocalDateTime.parse(scheduleTime, SCHEDULE_TIME_FORMATTER).format(CRON_FORMATTER);
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException(
                    "scheduleTime must use format yyyy-MM-dd HH:mm:ss: " + scheduleTime, e);
        }
    }

    /**
     * 按执行器名（AppName 或 Title）解析出 jobGroup 主键。
     */
    private int resolveJobGroup(String jobGroupName) {
        if (StringTool.isBlank(jobGroupName)) {
            throw new IllegalArgumentException("jobGroupName is required.");
        }
        List<XxlJobGroup> groupList = xxlJobGroupMapper.findAll();
        if (groupList != null) {
            for (XxlJobGroup group : groupList) {
                if (jobGroupName.equals(group.getAppname()) || jobGroupName.equals(group.getTitle())) {
                    return group.getId();
                }
            }
        }
        throw new IllegalArgumentException("jobGroup not found by name: " + jobGroupName);
    }

}
