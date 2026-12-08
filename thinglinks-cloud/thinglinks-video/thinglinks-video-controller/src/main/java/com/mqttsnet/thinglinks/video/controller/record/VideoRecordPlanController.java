package com.mqttsnet.thinglinks.video.controller.record;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.base.controller.SuperController;
import com.mqttsnet.basic.base.request.PageParams;
import com.mqttsnet.basic.database.mybatis.conditions.query.QueryWrap;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.interfaces.echo.EchoService;
import com.mqttsnet.thinglinks.datascope.DataScopeHelper;
import com.mqttsnet.thinglinks.video.entity.record.VideoRecordPlan;
import com.mqttsnet.thinglinks.video.protocol.DeviceAccessProtocol;
import com.mqttsnet.thinglinks.video.protocol.DeviceProtocolResolver;
import com.mqttsnet.thinglinks.video.record.common.RecordScheduleRule;
import com.mqttsnet.thinglinks.video.controller.device.VideoDeviceAccessGuard;
import com.mqttsnet.thinglinks.video.service.record.VideoRecordPlanService;
import com.mqttsnet.thinglinks.video.vo.query.record.VideoRecordPlanPageQuery;
import com.mqttsnet.thinglinks.video.vo.result.record.VideoRecordPlanResultVO;
import com.mqttsnet.thinglinks.video.vo.save.record.VideoRecordPlanSaveVO;
import com.mqttsnet.thinglinks.video.vo.update.record.VideoRecordPlanUpdateVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 前端控制器 - 录像计划管理
 * <p>
 * 继承 {@link SuperController} 提供标准 CRUD + 分页，
 * 额外提供激活/停用和查询启用计划。
 *
 * @author mqttsnet
 * @date 2026-04-01
 */
@Slf4j
@RequiredArgsConstructor
@Validated
@RestController
@RequestMapping("/recordPlan")
@Tag(name = "录像计划管理")
public class VideoRecordPlanController extends SuperController<VideoRecordPlanService, Long, VideoRecordPlan,
        VideoRecordPlanSaveVO, VideoRecordPlanUpdateVO, VideoRecordPlanPageQuery, VideoRecordPlanResultVO> {

    /**
     * 计划类型：云端录像。其余取值按设备端录像处理，与调度侧
     * {@code VideoRecordPlanScheduleServiceImpl} 保持同一判据。
     */
    private static final int PLAN_TYPE_CLOUD = 1;

    private final EchoService echoService;

    private final DeviceProtocolResolver deviceProtocolResolver;

    private final VideoDeviceAccessGuard videoDeviceAccessGuard;

    @Override
    public EchoService getEchoService() {
        return echoService;
    }

    @Override
    public QueryWrap<VideoRecordPlan> handlerWrapper(VideoRecordPlan model, PageParams<VideoRecordPlanPageQuery> params) {
        QueryWrap<VideoRecordPlan> queryWrap = super.handlerWrapper(model, params);
        DataScopeHelper.startDataScope("video_record_plan");
        return queryWrap;
    }

    /**
     * 查询当前启用状态的录像计划
     */
    @GetMapping("/active")
    @Operation(summary = "查询启用的录像计划", description = "获取当前启用状态的录像计划")
    public R<List<VideoRecordPlan>> listActive() {
        return R.success(superService.listActivePlans());
    }

    /**
     * 激活（启用）录像计划
     */
    @PostMapping("/{id}/activate")
    @Operation(summary = "激活录像计划", description = "启用录像计划")
    public R<Boolean> activate(
            @Parameter(description = "计划ID", required = true) @PathVariable Long id) {
        VideoRecordPlan plan = superService.getById(id);
        if (plan != null) {
            requireValidScheduleRule(plan.getScheduleRule());
            requireDeviceRecordSupported(
                    plan.getPlanType(), plan.getDeviceIdentification(), plan.getChannelIdentification());
        }
        superService.activatePlan(id);
        return R.success(true);
    }

    /**
     * 停用（禁用）录像计划
     */
    @PostMapping("/{id}/deactivate")
    @Operation(summary = "停用录像计划", description = "停用录像计划")
    public R<Boolean> deactivate(
            @Parameter(description = "计划ID", required = true) @PathVariable Long id) {
        superService.deactivatePlan(id);
        return R.success(true);
    }

    /**
     * 保存前校验调度规则与设备端录像的可行性，其余仍走默认新增。
     */
    @Override
    public R<VideoRecordPlan> handlerSave(VideoRecordPlanSaveVO saveVO) {
        requireValidScheduleRule(saveVO.getScheduleRule());
        requireDeviceRecordSupported(saveVO.getPlanType(),
                saveVO.getDeviceIdentification(), saveVO.getChannelIdentification());
        return R.successDef();
    }

    /**
     * 更新前校验调度规则与设备端录像的可行性，其余仍走默认更新。
     */
    @Override
    public R<VideoRecordPlan> handlerUpdate(VideoRecordPlanUpdateVO updateVO) {
        requireValidScheduleRule(updateVO.getScheduleRule());
        requireDeviceRecordSupported(updateVO.getPlanType(),
                updateVO.getDeviceIdentification(), updateVO.getChannelIdentification());
        return R.successDef();
    }

    /**
     * 设备端录像要求设备的接入协议真能下发录像开关，并且计划绑定了具体通道。
     * <p>放在保存/激活这一步挡，而不是留到调度时跳过：计划列表显示"已启用"却一条命令都不发，
     * 是最难排查的一种失败。云端录像不走这条校验，它靠流媒体节点录，与设备能力无关。
     *
     * @param planType              计划类型
     * @param deviceIdentification  设备国标编号
     * @param channelIdentification 通道国标编号
     */
    private void requireDeviceRecordSupported(Integer planType,
                                              String deviceIdentification,
                                              String channelIdentification) {
        if (planType != null && planType == PLAN_TYPE_CLOUD) {
            return;
        }
        if (StrUtil.isBlank(deviceIdentification) || StrUtil.isBlank(channelIdentification)) {
            throw BizException.wrap("设备端录像计划必须绑定设备与通道");
        }
        // 也要过设备闸门：否则可以给别的组织的摄像头建录像计划，还能顺带探出那台设备存不存在
        DeviceAccessProtocol protocol = deviceProtocolResolver.resolve(
                videoDeviceAccessGuard.requireAccessible(deviceIdentification));
        if (!protocol.supportsDeviceRecordControl()) {
            throw BizException.wrap("设备接入协议不支持设备端录像: " + protocol.getProtocolType().getValue());
        }
    }

    /**
     * 调度规则写错时在保存或启用这一步挡下：调度侧遇到无效规则只会不录，计划列表却显示已启用。
     *
     * @param scheduleRule 调度规则 JSON
     */
    private static void requireValidScheduleRule(String scheduleRule) {
        try {
            RecordScheduleRule.validate(scheduleRule);
        } catch (IllegalArgumentException invalidRule) {
            throw BizException.wrap("调度规则无效: " + invalidRule.getMessage());
        }
    }
}
