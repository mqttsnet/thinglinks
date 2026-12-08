package com.mqttsnet.thinglinks.job.dto;

import java.io.Serializable;
import java.util.Date;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 调度中心 {@code GET /api/jobinfo/loadById} 的响应体。
 *
 * <p>字段对齐调度中心的 XxlJobInfo 实体，与请求用的 {@link XxlJobInfoVO} 是两个不同的形状，
 * 不要混用：
 * <ul>
 * <li>响应里执行器是 {@code jobGroup}（主键），没有 {@code jobGroupName}；</li>
 * <li>响应里只有 {@code scheduleConf}（cron），没有 {@code scheduleTime}。</li>
 * </ul>
 * 因此"读出来改一改再提交"这条路走不通——{@code /update} 要求传 {@code jobGroupName}。
 * 需要更新任务时，请用调用方自己已知的执行器名（如 {@code JobConstant.DEF_IOT_JOB_GROUP_NAME}）
 * 重新构造 {@link XxlJobInfoVO}。
 *
 * @author mqttsnet
 */
@Data
@Schema(description = "调度任务详情")
public class JobInfoDetailDTO implements Serializable {
    private static final long serialVersionUID = 1L;

    @Schema(description = "任务主键")
    private Integer id;

    @Schema(description = "执行器主键，注意不是执行器名")
    private Integer jobGroup;

    @Schema(description = "任务描述")
    private String jobDesc;

    @Schema(description = "创建时间")
    private Date addTime;

    @Schema(description = "更新时间")
    private Date updateTime;

    @Schema(description = "负责人")
    private String author;

    @Schema(description = "报警邮件")
    private String alarmEmail;

    @Schema(description = "调度类型")
    private String scheduleType;

    @Schema(description = "调度配置，含义取决于调度类型")
    private String scheduleConf;

    @Schema(description = "调度过期策略")
    private String misfireStrategy;

    @Schema(description = "执行器路由策略")
    private String executorRouteStrategy;

    @Schema(description = "任务 Handler 名称")
    private String executorHandler;

    @Schema(description = "任务参数")
    private String executorParam;

    @Schema(description = "阻塞处理策略")
    private String executorBlockStrategy;

    @Schema(description = "任务执行超时时间，单位秒")
    private Integer executorTimeout;

    @Schema(description = "失败重试次数")
    private Integer executorFailRetryCount;

    @Schema(description = "GLUE 类型")
    private String glueType;

    @Schema(description = "GLUE 源代码")
    private String glueSource;

    @Schema(description = "GLUE 备注")
    private String glueRemark;

    @Schema(description = "GLUE 更新时间")
    private Date glueUpdatetime;

    @Schema(description = "子任务 ID，多个逗号分隔")
    private String childJobId;

    @Schema(description = "调度状态 0-停止 1-运行")
    private Integer triggerStatus;

    @Schema(description = "上次调度时间")
    private Long triggerLastTime;

    @Schema(description = "下次调度时间")
    private Long triggerNextTime;
}
