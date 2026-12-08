package com.mqttsnet.thinglinks.video.facade;

import com.mqttsnet.basic.base.R;

/**
 * Video 服务调度任务相关API
 * <p>
 * 由 thinglinks-iot-executor (XXL-Job) 调用，通过 boot-impl 本地执行。
 * </p>
 *
 * @author mqttsnet
 * @date 2026-04-05
 */
public interface VideoJobHandlerFacade {


    /**
     * ZLM 流媒体服务器心跳检测 & 指标采集
     *
     * @param tenantId 租户ID
     * @return 操作结果
     */
    R<?> zlmMediaServerHeartbeat(Long tenantId);

    /**
     * ABL 流媒体服务器心跳检测 & 指标采集
     *
     * @param tenantId 租户ID
     * @return 操作结果
     */
    R<?> ablMediaServerHeartbeat(Long tenantId);

    /**
     * 执行录像计划调度
     * <p>扫描启用的计划，按 scheduleRule 判断是否需要触发录像开始/停止</p>
     *
     * @param tenantId 租户ID
     * @return 操作结果
     */
    R<?> executeRecordPlanSchedule(Long tenantId);

    /**
     * 清理过期录像文件
     * <p>根据录像计划的 retentionDays 删除超期文件</p>
     *
     * @param tenantId 租户ID
     * @return 操作结果
     */
    R<?> cleanExpiredRecordFiles(Long tenantId);

    /**
     * 补传上传失败的录像文件
     * <p>录像的权威副本在对象存储上；上传失败的那些记录 fileId 为空，文件还压在流媒体节点本地，
     * 换个租户或换台机器都取不到。本任务重新下载并上传，成功后顺带删掉节点上的本地副本。
     * 建议调度频率：300s</p>
     *
     * @param tenantId 租户ID
     * @return 操作结果
     */
    R<?> retryRecordFileUpload(Long tenantId);

    /**
     * 刷新流媒体服务器缓存
     *
     * @param tenantId 租户ID
     * @return 操作结果
     */
    R<?> refreshMediaServerCache(Long tenantId);

    /**
     * 刷新租户 SIP 配置缓存到 Redis
     * <p>由 XXL-Job 遍历所有租户后逐个调用</p>
     *
     * @param tenantId 租户ID
     * @return 操作结果
     */
    R<?> refreshSipTenantConfigCache(Long tenantId);

    /**
     * 设备心跳超时检测
     * <p>从 Redis 缓存扫描在线设备，检测心跳超时并标记离线。建议调度频率：30s</p>
     *
     * @param tenantId 租户ID
     * @return 操作结果
     */
    R<?> deviceKeepaliveTimeoutCheck(Long tenantId);

    /**
     * 出站 RTP durable 会话恢复与资源池孤儿对账
     * <p>
     * 先通过 video-server 远程入口恢复 WAIT_ACK / STARTING / SENDING / terminal 会话，
     * 再对账当前租户的入站 SSRC、出站 SSRC 与发送端口；两步独立执行并聚合失败。
     * 入站分支保留 media 锁，出站分支使用单 SSRC/端口资源锁。
     * </p>
     * <p>建议实际周期 60s。出站 165s 保护窗在本轮成功且无排队时形成约 225s 名义回收时间；
     * 连续失败、远程超时或排队时不存在有限硬上界。</p>
     *
     * @param tenantId 租户ID
     * @return 操作结果
     */
    R<?> ssrcPoolReconcile(Long tenantId);

    /**
     * 刷新在线 GB28181 设备的 Catalog/Alarm/MobilePosition 订阅。
     * <p>建议调度频率：300s</p>
     *
     * @param tenantId 租户ID
     * @return 操作结果
     */
    R<?> refreshDeviceSubscription(Long tenantId);

}
