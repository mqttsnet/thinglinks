package com.mqttsnet.thinglinks.video.controller.sip;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.base.controller.SuperController;
import com.mqttsnet.basic.base.request.PageParams;
import com.mqttsnet.basic.database.mybatis.conditions.query.QueryWrap;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.interfaces.echo.EchoService;
import com.mqttsnet.thinglinks.video.config.gb28181.SipConfig;
import com.mqttsnet.thinglinks.video.entity.device.VideoSipConfig;
import com.mqttsnet.thinglinks.video.gb28181.SipLayer;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.service.device.VideoSipConfigService;
import com.mqttsnet.thinglinks.video.service.sip.VideoSipConfigWriteOrchestrator;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import com.mqttsnet.thinglinks.video.vo.query.device.VideoSipConfigPageQuery;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoSipConfigResultVO;
import com.mqttsnet.thinglinks.video.vo.save.device.VideoSipConfigSaveVO;
import com.mqttsnet.thinglinks.video.vo.update.device.VideoSipConfigUpdateVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.validation.annotation.Validated;
import com.mqttsnet.thinglinks.video.cache.SipServerInfoCacheVO;
import com.mqttsnet.thinglinks.video.manager.sip.SipServerInfoManager;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * Description:
 * 租户 SIP 服务配置控制器。
 * <p>
 * 独立一级菜单，管理员专用。提供 SIP 接入配置 CRUD、缓存刷新、节点状态查询。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-04-10
 */
@Slf4j
@RequiredArgsConstructor
@Validated
@RestController
@RequestMapping("/sipConfig")
@Tag(name = "SIP服务配置")
public class VideoSipConfigController extends SuperController<VideoSipConfigService, Long, VideoSipConfig,
        VideoSipConfigSaveVO, VideoSipConfigUpdateVO, VideoSipConfigPageQuery, VideoSipConfigResultVO> {

    private final EchoService echoService;
    private final SipConfig sipConfig;
    private final SipLayer sipLayer;
    private final VideoDeviceService videoDeviceService;
    /** DEFAULTS central claim + tenant-DB saga; Redis is projection only. */
    private final VideoSipConfigWriteOrchestrator writeOrchestrator;

    /** 集群节点视图数据源：各实例心跳注册的物理节点信息 */
    private final SipServerInfoManager sipServerInfoManager;

    @Override
    public EchoService getEchoService() {
        return echoService;
    }

    /**
     * 不启用数据权限：SIP 接入配置是租户级数据，租户隔离已由数据源完成
     * （请求路由到 thinglinks_base_&#123;tenantId&#125;），不再按组织/部门做二级过滤。
     */
    @Override
    public QueryWrap<VideoSipConfig> handlerWrapper(VideoSipConfig model, PageParams<VideoSipConfigPageQuery> params) {
        return super.handlerWrapper(model, params);
    }

    /**
     * 新增前校验编号格式，并挡掉与已接入设备国标编号相同的取值。
     * <p>跨租户唯一性由 {@code writeOrchestrator} 在默认库的 claim 表上保证，不在这里做。
     */
    @Override
    public R<VideoSipConfig> handlerSave(VideoSipConfigSaveVO saveVO) {
        validateSipId(saveVO.getSipId());
        // R.success is deliberately non-default: SaveController must not perform a second write.
        return R.success(writeOrchestrator.create(saveVO));
    }

    /**
     * 更新前校验 + 更新后刷缓存。
     */
    @Override
    public R<VideoSipConfig> handlerUpdate(VideoSipConfigUpdateVO updateVO) {
        validateSipId(updateVO.getSipId());
        return R.success(writeOrchestrator.update(updateVO));
    }

    /**
     * 校验"SIP 服务器编号"：格式合法 + 不与本租户已接入设备的国标编号冲突。
     * <p>第二条是关键：摄像头默认会把"SIP 服务器编号"和"设备编号"都设成同一个值（比如 44010200492000000001），
     * 用户照搬填到平台 SIP 配置里，就会出现"INVITE From URI 用户名 = 设备自己的 deviceId"
     * 的自冲突，设备 200 OK 后立即 BYE，前端无限转圈。这里在保存前就拦掉，比让用户跑一遍 INVITE 再排错友好得多。
     * <p>跨租户唯一性不在这里判——它由默认库的 claim 表加 sipId 粒度的锁保证，
     * 见 {@code VideoSipConfigWriteOrchestrator}。
     */
    private void validateSipId(String sipId) {
        if (sipId == null) {
            return;
        }
        if (!sipId.matches("\\d{20}")) {
            throw BizException.wrap("SIP 服务器编号必须为 20 位数字");
        }
        VideoDeviceResultVO conflictDevice = videoDeviceService.getByDeviceIdentification(sipId);
        if (conflictDevice != null) {
            throw BizException.wrap("SIP 服务器编号 [" + sipId + "] 与本租户已接入的设备编号相同，"
                    + "GB28181 不允许这种配置（出站 INVITE 的 From URI 用户名会与设备 deviceId 重叠，"
                    + "设备会在 200 OK 后立即 BYE 导致拉不到流）。请改用其他不与任何设备国标编号冲突的 20 位数字。");
        }
    }

    /**
     * 删除后刷缓存
     */
    @Override
    public R<Boolean> handlerDelete(List<Long> ids) {
        return R.success(writeOrchestrator.delete(ids));
    }

    /**
     * 设为默认配置
     */
    @PostMapping("/{id}/setDefault")
    @Operation(summary = "设为默认", description = "将指定配置设为当前租户的默认 SIP 配置")
    public R<Boolean> setDefault(@Parameter(description = "配置ID") @PathVariable Long id) {
        superService.setDefault(id);
        return R.success(true);
    }

    /**
     * 手动刷新当前租户 Redis 缓存
     */
    @PostMapping("/refreshCache")
    @Operation(summary = "刷新缓存", description = "将当前租户的 SIP 配置刷新到 Redis")
    public R<Boolean> refreshCache() {
        superService.refreshTenantCache(com.mqttsnet.basic.context.ContextUtil.getTenantId());
        return R.success(true);
    }

    /**
     * 获取 SIP 服务器物理节点信息（全局，只读）
     */
    @GetMapping("/serverInfo")
    @Operation(summary = "服务节点状态",
            description = "获取 SIP 集群当前在线的节点，含每个实例的对外可达地址与端口"
                    + "（publicHost / publicPort，即摄像头要填的值）。"
                    + "这两个值由运维在编排里按实例注入，不在「SIP 接入配置」页面维护")
    public R<Map<String, Object>> serverInfo() {
        // 只返回在线节点：本接口是运行态视图，心跳过期的实例属于历史噪音，不展示。
        // 需要排查"某台什么时候掉的"时看日志，不靠这个接口留存。
        List<SipServerInfoCacheVO> onlineNodes = sipServerInfoManager.listAll().stream()
                .filter(node -> Boolean.TRUE.equals(node.getOnlineStatus()))
                .toList();
        return R.success(Map.of(
                // 容器内监听端口，全集群一致。注意这不是设备要填的端口——
                // 做了宿主机端口映射时，设备填的是各节点的 publicPort，见 nodes。
                "port", sipConfig.getPort(),
                "timeout", sipConfig.getTimeout(),
                "nodes", onlineNodes,
                "nodeCount", onlineNodes.size(),
                // 兼容旧前端：当前处理本次请求的这个实例的网卡。
                // 新前端请改用 nodes，本字段在集群下只代表随机一个实例，不是集群全貌。
                "monitorIps", sipLayer.getMonitorIps()
        ));
    }
}
